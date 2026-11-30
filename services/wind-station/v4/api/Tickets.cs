using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> CreateTicket(HttpContext ctx)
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
        string text = body.Value.Str("text");
        if (text.Length < 3 || text.Length > 4096)
        {
            return Httpx.Err(422, "text from 3 to 4096 characters");
        }
        double created = Httpx.NowF();
        long id;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenTickets();
            await using NpgsqlCommand cmd = new(
                "INSERT INTO tickets (user_id, text, created) VALUES ($1, $2, $3) RETURNING id",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            cmd.Parameters.AddWithValue(text);
            cmd.Parameters.AddWithValue(created);
            object? scalar = await cmd.ExecuteScalarAsync();
            id = Convert.ToInt64(scalar);
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new TicketOut(id, text, created, []));
    }

    private async Task<IResult> ListTickets(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string q = ctx.Request.Query["q"].ToString();
        return await QueryTickets(user.Id, q);
    }

    private async Task<IResult> QueryTickets(long userId, string q)
    {
        List<TicketOut> items = [];
        try
        {
            await using NpgsqlConnection conn = await Db.OpenTickets();
            List<long> ids = [];
            await using (NpgsqlCommand cmd = new(
                "SELECT id, text, created FROM tickets WHERE user_id = $1 AND ($2 = '' OR text ILIKE $3) ORDER BY id DESC LIMIT 50",
                conn))
            {
                cmd.Parameters.AddWithValue(userId);
                cmd.Parameters.AddWithValue(q);
                cmd.Parameters.AddWithValue("%" + q + "%");
                await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                while (await reader.ReadAsync())
                {
                    ids.Add(reader.GetInt64(0));
                    items.Add(new TicketOut(reader.GetInt64(0), reader.GetString(1), reader.GetDouble(2), []));
                }
            }
            if (ids.Count > 0)
            {
                Dictionary<long, List<ReplyOut>> replies = [];
                await using NpgsqlCommand cmd = new(
                    "SELECT id, ticket_id, text, created FROM ticket_replies WHERE ticket_id = ANY($1) ORDER BY id ASC",
                    conn);
                cmd.Parameters.AddWithValue(ids.ToArray());
                await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                while (await reader.ReadAsync())
                {
                    ReplyOut reply = new(reader.GetInt64(0), reader.GetString(2), reader.GetDouble(3));
                    long ticketId = reader.GetInt64(1);
                    if (!replies.TryGetValue(ticketId, out List<ReplyOut>? list))
                    {
                        list = [];
                        replies[ticketId] = list;
                    }
                    list.Add(reply);
                }
                for (int i = 0; i < items.Count; i++)
                {
                    List<ReplyOut> own = replies.TryGetValue(items[i].Id, out List<ReplyOut>? found) ? found : [];
                    items[i] = items[i] with { Replies = own };
                }
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(400, "bad search");
        }
        return Httpx.Json(items);
    }

    private async Task<IResult> PreviewTicket(HttpContext ctx)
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
        string markdown = body.Value.Str("markdown");
        if (markdown.Length > 4096)
        {
            return Httpx.Err(422, "markdown too long");
        }
        string html = Markdown.Render(markdown, user.Context);
        return Httpx.Json(new PreviewOut(html));
    }

    private async Task<IResult> ReplyTicket(HttpContext ctx)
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
        string rawId = ctx.Request.RouteValues["id"]?.ToString() ?? "";
        if (!long.TryParse(rawId, out long ticketId) || ticketId < 1)
        {
            return Httpx.Err(400, "bad id");
        }
        JsonElement? body = await Httpx.Body(ctx);
        if (body == null)
        {
            return Httpx.Err(400, "bad json");
        }
        string text = body.Value.Str("text");
        if (text.Length < 1 || text.Length > 4096)
        {
            return Httpx.Err(422, "text too long");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenTickets();
            object? exists = null;
            await using (NpgsqlCommand cmd = new("SELECT id FROM tickets WHERE id = $1", conn))
            {
                cmd.Parameters.AddWithValue(ticketId);
                exists = await cmd.ExecuteScalarAsync();
            }
            if (exists is null or DBNull)
            {
                return Httpx.Err(404, "ticket not found");
            }
            await using (NpgsqlCommand cmd = new(
                "INSERT INTO ticket_replies (ticket_id, text, created) VALUES ($1, $2, $3)",
                conn))
            {
                cmd.Parameters.AddWithValue(ticketId);
                cmd.Parameters.AddWithValue(text);
                cmd.Parameters.AddWithValue(Httpx.NowF());
                await cmd.ExecuteNonQueryAsync();
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new OkOut(true));
    }

    private async Task<IResult> AdminTickets(HttpContext ctx)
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
        List<TicketOut> items = [];
        List<long> ids = [];
        List<long> authorIds = [];
        try
        {
            await using (NpgsqlConnection conn = await Db.OpenTickets())
            {
                await using (NpgsqlCommand cmd = new(
                    "SELECT id, user_id, text, created FROM tickets ORDER BY id DESC LIMIT 200", conn))
                {
                    await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                    while (await reader.ReadAsync())
                    {
                        long id = reader.GetInt64(0);
                        long author = reader.GetInt64(1);
                        ids.Add(id);
                        authorIds.Add(author);
                        items.Add(new TicketOut(id, reader.GetString(2), reader.GetDouble(3), [], ""));
                    }
                }
                if (ids.Count > 0)
                {
                    Dictionary<long, List<ReplyOut>> replies = [];
                    await using NpgsqlCommand cmd = new(
                        "SELECT id, ticket_id, text, created FROM ticket_replies WHERE ticket_id = ANY($1) ORDER BY id ASC",
                        conn);
                    cmd.Parameters.AddWithValue(ids.ToArray());
                    await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                    while (await reader.ReadAsync())
                    {
                        ReplyOut reply = new(reader.GetInt64(0), reader.GetString(2), reader.GetDouble(3));
                        long ticketId = reader.GetInt64(1);
                        if (!replies.TryGetValue(ticketId, out List<ReplyOut>? list))
                        {
                            list = [];
                            replies[ticketId] = list;
                        }
                        list.Add(reply);
                    }
                    for (int i = 0; i < items.Count; i++)
                    {
                        List<ReplyOut> own = replies.TryGetValue(items[i].Id, out List<ReplyOut>? found) ? found : [];
                        items[i] = items[i] with { Replies = own };
                    }
                }
            }
            Dictionary<long, string> names = [];
            if (authorIds.Count > 0)
            {
                await using NpgsqlConnection main = await Db.OpenMain();
                await using NpgsqlCommand cmd = new("SELECT id, username FROM users WHERE id = ANY($1)", main);
                cmd.Parameters.AddWithValue(authorIds.Distinct().ToArray());
                await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
                while (await reader.ReadAsync())
                {
                    names[reader.GetInt64(0)] = reader.GetString(1);
                }
            }
            for (int i = 0; i < items.Count; i++)
            {
                long author = authorIds[i];
                items[i] = items[i] with { Username = names.TryGetValue(author, out string? n) ? n : "" };
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(items);
    }
}
