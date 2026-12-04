using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> Register(HttpContext ctx)
    {
        JsonElement? body = await Httpx.Body(ctx);
        if (body == null)
        {
            return Httpx.Err(400, "bad json");
        }
        string username = body.Value.Str("username");
        string password = body.Value.Str("password");
        if (username.Length < 3 || username.Length > 64 || password.Length < 6 || password.Length > 128)
        {
            return Httpx.Err(422, "login from 3 characters, password from 6");
        }
        string salt = Passwords.NewSalt();
        string hash = Passwords.Hash(password, salt);
        string context = Sec.NewContext();
        double created = Httpx.NowF();
        long id;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "INSERT INTO users (username, pass_hash, salt, context, is_admin, created, balance) VALUES ($1, $2, $3, $4, false, $5, 0) RETURNING id",
                conn);
            cmd.Parameters.AddWithValue(username);
            cmd.Parameters.AddWithValue(hash);
            cmd.Parameters.AddWithValue(salt);
            cmd.Parameters.AddWithValue(context);
            cmd.Parameters.AddWithValue(created);
            object? scalar = await cmd.ExecuteScalarAsync();
            id = Convert.ToInt64(scalar);
        }
        catch (PostgresException e) when (e.SqlState == "23505")
        {
            return Httpx.Err(409, "username taken");
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        await WriteLogin(ctx, username, true, id);
        string token = Jwt.Issue(Conf.JwtSecret, username, id, Conf.JwtTtl);
        return Httpx.Json(new TokenOut(token, false));
    }

    private async Task<IResult> Login(HttpContext ctx)
    {
        JsonElement? body = await Httpx.Body(ctx);
        if (body == null)
        {
            return Httpx.Err(400, "bad json");
        }
        string username = body.Value.Str("username");
        string password = body.Value.Str("password");
        if (username.Length == 0 || password.Length == 0)
        {
            return await LogFailedLogin(ctx, username);
        }
        string salt = "";
        string hash = "";
        long id = 0;
        bool isAdmin = false;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "SELECT id, pass_hash, salt, is_admin FROM users WHERE username = $1",
                conn);
            cmd.Parameters.AddWithValue(username);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            if (await reader.ReadAsync())
            {
                id = reader.GetInt64(0);
                hash = reader.GetString(1);
                salt = reader.GetString(2);
                isAdmin = reader.GetBoolean(3);
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        if (id == 0)
        {
            salt = "00000000000000000000000000000000";
            hash = "0000000000000000000000000000000000000000000000000000000000000000";
        }
        bool ok = Passwords.Verify(password, salt, hash);
        if (id == 0 || !ok)
        {
            return await LogFailedLogin(ctx, username);
        }
        await WriteLogin(ctx, username, true, id);
        string token = Jwt.Issue(Conf.JwtSecret, username, id, Conf.JwtTtl);
        return Httpx.Json(new TokenOut(token, isAdmin));
    }

    private async Task<IResult> InternalVerify(HttpContext ctx)
    {
        string? header = ctx.Request.Headers["X-Wind-Station-Internal"];
        if (string.IsNullOrEmpty(header) || !Sec.Equal(header, Conf.InternalSecret))
        {
            return Httpx.Err(403, "internal only");
        }
        string token = ctx.Request.Query["token"].ToString();
        if (string.IsNullOrEmpty(token))
        {
            return Httpx.Err(401, "auth required");
        }
        JwtClaims? claims = Jwt.Validate(Conf.JwtSecret, token);
        if (claims == null)
        {
            return Httpx.Err(401, "auth required");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new("SELECT is_admin FROM users WHERE username = $1", conn);
            cmd.Parameters.AddWithValue(claims.Sub);
            object? scalar = await cmd.ExecuteScalarAsync();
            if (scalar == null || scalar is DBNull)
            {
                return Httpx.Err(401, "auth required");
            }
            return Httpx.Json(new VerifyOut(claims.Sub, Convert.ToBoolean(scalar)));
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
    }
}
