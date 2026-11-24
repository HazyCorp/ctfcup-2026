using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> AdminObservations(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        if (!user.IsAdmin)
        {
            return Httpx.Err(403, "admin required");
        }
        List<ObsOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                """
                SELECT o.id, o.city, o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation, o.created, u.username
                FROM observations o JOIN users u ON u.id = o.user_id
                ORDER BY o.id DESC LIMIT 200
                """, conn);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            while (await reader.ReadAsync())
            {
                ObsOut row = ReadObs(reader);
                items.Add(row with { Username = reader.GetString(8) });
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(items);
    }

    private async Task<IResult> AdminLogins(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        if (!user.IsAdmin)
        {
            return Httpx.Err(403, "admin required");
        }
        int limit = 50;
        string rawLimit = ctx.Request.Query["limit"].ToString();
        if (int.TryParse(rawLimit, out int parsed) && parsed >= 1 && parsed <= 200)
        {
            limit = parsed;
        }
        long filterUser = 0;
        bool hasFilter = false;
        string rawUser = ctx.Request.Query["user_id"].ToString();
        if (!string.IsNullOrEmpty(rawUser))
        {
            if (!long.TryParse(rawUser, out filterUser))
            {
                return Httpx.Err(400, "bad user_id");
            }
            hasFilter = true;
        }
        List<LoginOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenLogs();
            string sql = hasFilter
                ? "SELECT id, user_id, username, success, ip, user_agent, created FROM login_log WHERE user_id = $1 ORDER BY id DESC LIMIT $2"
                : "SELECT id, user_id, username, success, ip, user_agent, created FROM login_log ORDER BY id DESC LIMIT $1";
            await using NpgsqlCommand cmd = new(sql, conn);
            if (hasFilter)
            {
                cmd.Parameters.AddWithValue(filterUser);
                cmd.Parameters.AddWithValue(limit);
            }
            else
            {
                cmd.Parameters.AddWithValue(limit);
            }
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            while (await reader.ReadAsync())
            {
                long? userId = reader.IsDBNull(1) ? null : reader.GetInt64(1);
                items.Add(new LoginOut(
                    reader.GetInt64(0),
                    userId,
                    reader.GetString(2),
                    reader.GetBoolean(3),
                    reader.GetString(4),
                    reader.GetString(5),
                    reader.GetDouble(6)));
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(items);
    }
}
