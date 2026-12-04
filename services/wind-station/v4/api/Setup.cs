using Npgsql;

namespace WindStation;

public static class Setup
{
    private static readonly string[] Ddl =
    [
        """
        CREATE TABLE IF NOT EXISTS users (
            id bigserial PRIMARY KEY,
            username text NOT NULL UNIQUE,
            pass_hash text NOT NULL,
            salt text NOT NULL,
            context text NOT NULL DEFAULT '',
            is_admin boolean NOT NULL DEFAULT false,
            created double precision NOT NULL DEFAULT 0,
            balance bigint NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS observations (
            id bigserial PRIMARY KEY,
            user_id bigint NOT NULL,
            city text NOT NULL DEFAULT '',
            temperature double precision NOT NULL DEFAULT 0,
            wind_speed double precision NOT NULL DEFAULT 0,
            pressure double precision NOT NULL DEFAULT 0,
            humidity double precision NOT NULL DEFAULT 0,
            precipitation double precision NOT NULL DEFAULT 0,
            created double precision NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS uploads (
            id text PRIMARY KEY,
            user_id bigint NOT NULL,
            name text NOT NULL DEFAULT '',
            content_type text NOT NULL DEFAULT 'application/octet-stream',
            created double precision NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS tickets (
            id bigserial PRIMARY KEY,
            user_id bigint NOT NULL,
            text text NOT NULL,
            created double precision NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS ticket_replies (
            id bigserial PRIMARY KEY,
            ticket_id bigint NOT NULL,
            text text NOT NULL,
            created double precision NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS transactions (
            id bigserial PRIMARY KEY,
            user_id bigint NOT NULL,
            kind text NOT NULL DEFAULT '',
            amount bigint NOT NULL DEFAULT 0,
            note text NOT NULL DEFAULT '',
            created double precision NOT NULL DEFAULT 0
        )
        """,
        """
        CREATE TABLE IF NOT EXISTS login_log (
            id bigserial PRIMARY KEY,
            user_id bigint,
            username text NOT NULL DEFAULT '',
            success boolean NOT NULL DEFAULT true,
            ip text NOT NULL DEFAULT '',
            user_agent text NOT NULL DEFAULT '',
            created double precision NOT NULL DEFAULT 0
        )
        """,
    ];

    private static readonly string[] Constraints =
    [
        """
        DO $$ BEGIN
            ALTER TABLE observations ADD CONSTRAINT observations_user_id_fkey
                FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
        EXCEPTION WHEN duplicate_object THEN NULL; END $$
        """,
        """
        DO $$ BEGIN
            ALTER TABLE uploads ADD CONSTRAINT uploads_user_id_fkey
                FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
        EXCEPTION WHEN duplicate_object THEN NULL; END $$
        """,
        """
        DO $$ BEGIN
            ALTER TABLE transactions ADD CONSTRAINT transactions_user_id_fkey
                FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
        EXCEPTION WHEN duplicate_object THEN NULL; END $$
        """,
        "CREATE INDEX IF NOT EXISTS transactions_user_idx ON transactions (user_id, id DESC)",
        "CREATE INDEX IF NOT EXISTS login_log_user_idx ON login_log (user_id, id DESC)",
    ];

    private static readonly string[] Roles =
    [
        "DO $$ BEGIN CREATE ROLE wind_app LOGIN PASSWORD 'wind_app'; EXCEPTION WHEN duplicate_object THEN NULL; END $$",
        "DO $$ BEGIN CREATE ROLE wind_tickets LOGIN PASSWORD 'wind_tickets'; EXCEPTION WHEN duplicate_object THEN NULL; END $$",
        "DO $$ BEGIN CREATE ROLE wind_pay LOGIN PASSWORD 'wind_pay'; EXCEPTION WHEN duplicate_object THEN NULL; END $$",
        "DO $$ BEGIN CREATE ROLE wind_logs LOGIN PASSWORD 'wind_logs'; EXCEPTION WHEN duplicate_object THEN NULL; END $$",
        "GRANT SELECT, INSERT, UPDATE, DELETE ON users, observations, uploads TO wind_app",
        "GRANT USAGE, SELECT ON SEQUENCE users_id_seq, observations_id_seq TO wind_app",
        "GRANT SELECT, INSERT ON tickets, ticket_replies TO wind_tickets",
        "GRANT USAGE, SELECT ON SEQUENCE tickets_id_seq, ticket_replies_id_seq TO wind_tickets",
        "GRANT SELECT (id), SELECT (balance), UPDATE (balance) ON users TO wind_pay",
        "GRANT SELECT, INSERT ON transactions TO wind_pay",
        "GRANT USAGE, SELECT ON SEQUENCE transactions_id_seq TO wind_pay",
        "GRANT SELECT, INSERT, DELETE ON login_log TO wind_logs",
        "GRANT USAGE, SELECT ON SEQUENCE login_log_id_seq TO wind_logs",
    ];

    public static async Task Run(Conf conf)
    {
        Exception? last = null;
        for (int i = 0; i < 60; i++)
        {
            try
            {
                await RunOnce(conf);
                return;
            }
            catch (Exception e)
            {
                last = e;
                await Task.Delay(2000);
            }
        }
        throw last ?? new InvalidOperationException("setup failed");
    }

    private static async Task RunOnce(Conf conf)
    {
        await using NpgsqlDataSource source = NpgsqlDataSource.Create(conf.SetupDsn);
        await using NpgsqlConnection conn = await source.OpenConnectionAsync();
        foreach (string stmt in Ddl.Concat(Constraints).Concat(Roles))
        {
            await using NpgsqlCommand cmd = new(stmt, conn);
            await cmd.ExecuteNonQueryAsync();
        }
        if (string.IsNullOrEmpty(conf.AdminUser) || string.IsNullOrEmpty(conf.AdminPassword))
        {
            return;
        }
        await using NpgsqlConnection main = await source.OpenConnectionAsync();
        long foundId = 0;
        bool wasAdmin = false;
        await using (NpgsqlCommand find = new(
            "SELECT id, is_admin FROM users WHERE username = $1", main))
        {
            find.Parameters.AddWithValue(conf.AdminUser);
            await using NpgsqlDataReader reader = await find.ExecuteReaderAsync();
            if (await reader.ReadAsync())
            {
                foundId = reader.GetInt64(0);
                wasAdmin = reader.GetBoolean(1);
            }
        }
        if (foundId == 0)
        {
            string salt = Passwords.NewSalt();
            string hash = Passwords.Hash(conf.AdminPassword, salt);
            string context = Sec.NewContext();
            double created = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            await using NpgsqlCommand insert = new(
                """
                INSERT INTO users (username, pass_hash, salt, context, is_admin, created)
                VALUES ($1, $2, $3, $4, true, $5)
                ON CONFLICT (username) DO UPDATE SET is_admin = true
                """, main);
            insert.Parameters.AddWithValue(conf.AdminUser);
            insert.Parameters.AddWithValue(hash);
            insert.Parameters.AddWithValue(salt);
            insert.Parameters.AddWithValue(context);
            insert.Parameters.AddWithValue(created);
            await insert.ExecuteNonQueryAsync();
        }
        else if (!wasAdmin)
        {
            await using NpgsqlCommand promote = new(
                "UPDATE users SET is_admin = true WHERE id = $1", main);
            promote.Parameters.AddWithValue(foundId);
            await promote.ExecuteNonQueryAsync();
        }
    }
}
