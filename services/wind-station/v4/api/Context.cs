using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> GetContext(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        long balance = 0;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenPay();
            await using NpgsqlCommand cmd = new("SELECT balance FROM users WHERE id = $1", conn);
            cmd.Parameters.AddWithValue(user.Id);
            object? scalar = await cmd.ExecuteScalarAsync();
            balance = scalar is null or DBNull ? 0 : Convert.ToInt64(scalar);
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new ContextOut(user.Username, user.Context, user.IsAdmin, balance));
    }

    private async Task<IResult> SetContext(HttpContext ctx)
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
        string context = body.Value.Str("context");
        if (context.Length < 1 || context.Length > 4096)
        {
            return Httpx.Err(422, "context from 1 to 4096 characters");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new("UPDATE users SET context = $1 WHERE id = $2", conn);
            cmd.Parameters.AddWithValue(context);
            cmd.Parameters.AddWithValue(user.Id);
            await cmd.ExecuteNonQueryAsync();
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new OkOut(true));
    }
}
