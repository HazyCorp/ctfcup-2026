using Npgsql;

namespace WindStation;

public static class Clean
{
    public static async Task Loop(App app)
    {
        while (true)
        {
            try
            {
                await Once(app);
            }
            catch (Exception)
            {
            }
            await Task.Delay(60000);
        }
    }

    private static async Task Once(App app)
    {
        double bound = DateTimeOffset.UtcNow.ToUnixTimeSeconds() - app.Conf.Ttl;
        await using (NpgsqlConnection conn = await app.Db.OpenMain())
        {
            await using NpgsqlCommand cmd = new(
                "DELETE FROM users WHERE created < $1 AND is_admin = false",
                conn);
            cmd.Parameters.AddWithValue(bound);
            await cmd.ExecuteNonQueryAsync();
        }
        int failTtl = app.Conf.LoginFailTtl;
        if (failTtl > 0)
        {
            double failBound = DateTimeOffset.UtcNow.ToUnixTimeSeconds() - failTtl;
            await using NpgsqlConnection conn = await app.Db.OpenLogs();
            await using NpgsqlCommand cmd = new("DELETE FROM login_log WHERE created < $1", conn);
            cmd.Parameters.AddWithValue(failBound);
            await cmd.ExecuteNonQueryAsync();
        }
    }
}
