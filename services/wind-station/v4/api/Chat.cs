using System.Text;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private static readonly Regex RoomId = new("^[A-Za-z0-9._-]{1,64}$");

    private async Task<IResult> ChatSend(HttpContext ctx)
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
        string room = body.Value.Str("room");
        string text = body.Value.Str("text");
        string attachment = body.Value.Str("attachment");
        if (!RoomId.IsMatch(room) || text.Length < 1 || text.Length > 4096 || attachment.Length > 64)
        {
            return Httpx.Err(422, "bad message");
        }
        int cost = Conf.ChatCost;
        if (cost > 0)
        {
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
            if (balance < cost)
            {
                return Httpx.Err(402, "not enough balance");
            }
        }
        string? id = await Chat.Send(room, user.Username, text, attachment);
        if (id == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        if (cost > 0)
        {
            await Charge(user.Id, cost, room);
        }
        return Httpx.Json(new SendOut(true, id));
    }

    private async Task Charge(long userId, int cost, string room)
    {
        try
        {
            await using NpgsqlConnection conn = await Db.OpenPay();
            await using NpgsqlCommand cmd = new(
                "UPDATE users SET balance = balance - $2 WHERE id = $1 AND balance >= $2",
                conn);
            cmd.Parameters.AddWithValue(userId);
            cmd.Parameters.AddWithValue((long)cost);
            int affected = await cmd.ExecuteNonQueryAsync();
            if (affected == 0)
            {
                return;
            }
            await using NpgsqlCommand tx = new(
                "INSERT INTO transactions (user_id, kind, amount, note, created) VALUES ($1, $2, $3, $4, $5)",
                conn);
            tx.Parameters.AddWithValue(userId);
            tx.Parameters.AddWithValue("chat");
            tx.Parameters.AddWithValue(-(long)cost);
            tx.Parameters.AddWithValue(room);
            tx.Parameters.AddWithValue(Httpx.NowF());
            await tx.ExecuteNonQueryAsync();
        }
        catch (PostgresException)
        {
        }
    }

    private async Task<IResult> ChatList(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string room = ctx.Request.Query["room"].ToString();
        if (!RoomId.IsMatch(room))
        {
            return Httpx.Err(400, "bad room");
        }
        (int roomStatus, RoomDoc? info) = await Chat.GetRoom(room);
        if (info == null)
        {
            return roomStatus == 404
                ? Httpx.Err(404, "room not found")
                : Httpx.Err(503, "chat unavailable");
        }
        if (info.User != user.Username && !user.IsAdmin)
        {
            return Httpx.Err(403, "forbidden");
        }
        List<MsgDoc>? messages = await Chat.ListMessages(room);
        if (messages == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new RoomMsgsOut(room, messages));
    }

    private async Task<IResult> ChatSearch(HttpContext ctx)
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
        string room = body.Value.Str("room");
        if (!body.Value.TryGetProperty("query", out JsonElement queryEl) || !RoomId.IsMatch(room))
        {
            return Httpx.Err(422, "bad search");
        }
        if (queryEl.ValueKind != JsonValueKind.String)
        {
            return Httpx.Err(400, "bad query");
        }
        string query = queryEl.GetString() ?? "";
        if (query.Length < 1 || Encoding.UTF8.GetByteCount(query) > 4096)
        {
            return Httpx.Err(422, "bad search");
        }
        List<MsgDoc>? messages = await Chat.Search(room, user.Username, query);
        if (messages == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new RoomMsgsOut(room, messages));
    }

    private async Task<IResult> AdminRooms(HttpContext ctx)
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
        List<RoomDoc>? rooms = await Chat.ListRooms();
        if (rooms == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new RoomsOut(rooms));
    }

    private async Task<IResult> AdminRoom(HttpContext ctx)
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
        string room = ctx.Request.RouteValues["id"]?.ToString() ?? "";
        if (!RoomId.IsMatch(room))
        {
            return Httpx.Err(400, "bad room");
        }
        (int roomStatus, RoomDoc? info) = await Chat.GetRoom(room);
        if (roomStatus == 404)
        {
            return Httpx.Err(404, "room not found");
        }
        if (info == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        List<MsgDoc>? messages = await Chat.ListMessages(room);
        if (messages == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new RoomMsgsOut(room, messages));
    }
}
