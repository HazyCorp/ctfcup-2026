using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> GetBalance(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenPay();
            await using NpgsqlCommand cmd = new("SELECT balance FROM users WHERE id = $1", conn);
            cmd.Parameters.AddWithValue(user.Id);
            object? scalar = await cmd.ExecuteScalarAsync();
            return Httpx.Json(new BalanceOut(scalar is null or DBNull ? 0 : Convert.ToInt64(scalar)));
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
    }

    private async Task<IResult> TopupBalance(HttpContext ctx)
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
        long amount = body.Value.Long("amount");
        string method = body.Value.Str("method");
        if (method.Length == 0)
        {
            method = "card";
        }
        if (amount < 1 || amount > 1000000000 || method.Length > 32)
        {
            return Httpx.Err(422, "bad amount");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenPay();
            await using NpgsqlCommand cmd = new(
                "UPDATE users SET balance = balance + $2 WHERE id = $1",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            cmd.Parameters.AddWithValue(amount);
            await cmd.ExecuteNonQueryAsync();
            await using NpgsqlCommand read = new("SELECT balance FROM users WHERE id = $1", conn);
            read.Parameters.AddWithValue(user.Id);
            object? scalar = await read.ExecuteScalarAsync();
            long balance = scalar is null or DBNull ? 0 : Convert.ToInt64(scalar);
            await using NpgsqlCommand tx = new(
                "INSERT INTO transactions (user_id, kind, amount, note, created) VALUES ($1, $2, $3, $4, $5)",
                conn);
            tx.Parameters.AddWithValue(user.Id);
            tx.Parameters.AddWithValue("topup");
            tx.Parameters.AddWithValue(amount);
            tx.Parameters.AddWithValue(method);
            tx.Parameters.AddWithValue(Httpx.NowF());
            await tx.ExecuteNonQueryAsync();
            return Httpx.Json(new BalanceOut(balance));
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
    }

    private async Task<IResult> BalanceHistory(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        List<TxOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenPay();
            await using NpgsqlCommand cmd = new(
                "SELECT id, kind, amount, note, created FROM transactions WHERE user_id = $1 ORDER BY id DESC LIMIT 50",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            while (await reader.ReadAsync())
            {
                items.Add(new TxOut(reader.GetInt64(0), reader.GetString(1), reader.GetInt64(2), reader.GetString(3), reader.GetDouble(4)));
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new HistoryOut(items));
    }
}
