using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> ObserverProfile(HttpContext ctx)
    {
        UserRow? caller = await CurrentUser(ctx);
        if (caller == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string wanted = ctx.Request.Query["user"].ToString();
        if (string.IsNullOrEmpty(wanted))
        {
            wanted = caller.Username;
        }
        if (wanted != caller.Username && !caller.IsAdmin)
        {
            return Httpx.Err(403, "forbidden");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            long id = 0;
            string context = "";
            double created = 0;
            await using (NpgsqlCommand cmd = new("SELECT id, context, created FROM users WHERE username = $1", conn))
            {
                cmd.Parameters.AddWithValue(wanted);
                await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                if (!await reader.ReadAsync())
                {
                    return Httpx.Err(404, "observer not found");
                }
                id = reader.GetInt64(0);
                context = reader.GetString(1);
                created = reader.GetDouble(2);
            }
            long total = 0;
            string? city = null;
            await using (NpgsqlCommand cmd = new(
                "SELECT COUNT(*) FROM observations WHERE user_id = $1", conn))
            {
                cmd.Parameters.AddWithValue(id);
                object? scalar = await cmd.ExecuteScalarAsync();
                total = Convert.ToInt64(scalar);
            }
            await using (NpgsqlCommand cmd = new(
                "SELECT city FROM observations WHERE user_id = $1 ORDER BY id DESC LIMIT 1", conn))
            {
                cmd.Parameters.AddWithValue(id);
                object? scalar = await cmd.ExecuteScalarAsync();
                if (scalar is string s && s.Length > 0)
                {
                    city = s;
                }
            }
            return Httpx.Json(new ObserverOut(id, wanted, context, city, total, created));
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
    }

    private async Task<IResult> CreateObservation(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        JsonElement? body = await Httpx.Body(ctx);
        if (body == null)
        {
            return Httpx.Err(400, "bad json");
        }
        string city = body.Value.Str("city");
        double temperature = body.Value.Num("temperature");
        double windSpeed = body.Value.Num("wind_speed");
        double pressure = body.Value.Num("pressure");
        double humidity = body.Value.Num("humidity");
        double precipitation = body.Value.Num("precipitation");
        if (city.Length < 2 || city.Length > 64 ||
            temperature < -90 || temperature > 60 ||
            windSpeed < 0 || windSpeed > 200 ||
            pressure < 600 || pressure > 1100 ||
            humidity < 0 || humidity > 100 ||
            precipitation < 0 || precipitation > 2000)
        {
            return Httpx.Err(422, "check the values");
        }
        double created = Httpx.NowF();
        long id;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "INSERT INTO observations (user_id, city, temperature, wind_speed, pressure, humidity, precipitation, created) VALUES ($1, $2, $3, $4, $5, $6, $7, $8) RETURNING id",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            cmd.Parameters.AddWithValue(city);
            cmd.Parameters.AddWithValue(temperature);
            cmd.Parameters.AddWithValue(windSpeed);
            cmd.Parameters.AddWithValue(pressure);
            cmd.Parameters.AddWithValue(humidity);
            cmd.Parameters.AddWithValue(precipitation);
            cmd.Parameters.AddWithValue(created);
            object? scalar = await cmd.ExecuteScalarAsync();
            id = Convert.ToInt64(scalar);
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new ObsOut(id, city, temperature, windSpeed, pressure, humidity, precipitation, created));
    }

    private async Task<IResult> ListObservations(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        List<ObsOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "SELECT id, city, temperature, wind_speed, pressure, humidity, precipitation, created FROM observations WHERE user_id = $1 ORDER BY id DESC LIMIT 50",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            while (await reader.ReadAsync())
            {
                items.Add(ReadObs(reader));
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(items);
    }

    private async Task<IResult> Feed(HttpContext ctx)
    {
        List<ObsOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                """
                SELECT o.id, o.city, o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation, o.created, u.username
                FROM observations o JOIN users u ON u.id = o.user_id
                ORDER BY o.id DESC LIMIT 50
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

    private static ObsOut ReadObs(NpgsqlDataReader reader)
    {
        return new ObsOut(
            reader.GetInt64(0),
            reader.GetString(1),
            reader.GetDouble(2),
            reader.GetDouble(3),
            reader.GetDouble(4),
            reader.GetDouble(5),
            reader.GetDouble(6),
            reader.GetDouble(7));
    }
}
