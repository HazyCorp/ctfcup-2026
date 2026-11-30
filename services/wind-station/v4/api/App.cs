using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    public Conf Conf { get; }
    public Db Db { get; }
    public S3? Storage { get; }
    public ChatClient Chat { get; }

    public App(Conf conf, Db db, S3? storage, ChatClient chat)
    {
        Conf = conf;
        Db = db;
        Storage = storage;
        Chat = chat;
    }

    public void Map(WebApplication web)
    {
        web.MapMethods("/health", ["GET"], new Func<Task<IResult>>(async () => Health()));
        web.MapMethods("/api/register", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => Register(ctx)));
        web.MapMethods("/api/login", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => Login(ctx)));
        web.MapMethods("/api/context", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => GetContext(ctx)));
        web.MapMethods("/api/context", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => SetContext(ctx)));
        web.MapMethods("/api/observers", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => ObserverProfile(ctx)));
        web.MapMethods("/api/observations", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => CreateObservation(ctx)));
        web.MapMethods("/api/observations", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => ListObservations(ctx)));
        web.MapMethods("/api/feed", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => Feed(ctx)));
        web.MapMethods("/api/tickets", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => CreateTicket(ctx)));
        web.MapMethods("/api/tickets", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => ListTickets(ctx)));
        web.MapMethods("/api/tickets/preview", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => PreviewTicket(ctx)));
        web.MapMethods("/api/tickets/{id}/reply", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => ReplyTicket(ctx)));
        web.MapMethods("/api/templates/preview", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => PreviewTemplate(ctx)));
        web.MapMethods("/api/uploads", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => UploadFile(ctx)));
        web.MapMethods("/api/uploads", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => DownloadFile(ctx)));
        web.MapMethods("/api/chat/message", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => ChatSend(ctx)));
        web.MapMethods("/api/chat/messages", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => ChatList(ctx)));
        web.MapMethods("/api/chat/search", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => ChatSearch(ctx)));
        web.MapMethods("/api/chat/attachments", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => AttachmentUpload(ctx)));
        web.MapMethods("/api/chat/attachments", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AttachmentGet(ctx)));
        web.MapMethods("/api/chat/attachments/receipt", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AttachmentReceipt(ctx)));
        web.MapMethods("/api/telemetry", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => TelemetrySend(ctx)));
        web.MapMethods("/api/telemetry", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => TelemetryList(ctx)));
        web.MapMethods("/api/balance", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => GetBalance(ctx)));
        web.MapMethods("/api/balance/history", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => BalanceHistory(ctx)));
        web.MapMethods("/api/balance/topup", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => TopupBalance(ctx)));
        web.MapMethods("/api/admin/observations", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AdminObservations(ctx)));
        web.MapMethods("/api/admin/logins", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AdminLogins(ctx)));
        web.MapMethods("/api/admin/tickets", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AdminTickets(ctx)));
        web.MapMethods("/api/admin/chat/rooms", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AdminRooms(ctx)));
        web.MapMethods("/api/admin/chat/rooms/{id}", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => AdminRoom(ctx)));
        web.MapMethods("/api/internal/verify", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => InternalVerify(ctx)));
    }

    private IResult Health()
    {
        return Httpx.Json(new StatusOut("ok"));
    }

    public async Task<UserRow?> CurrentUser(HttpContext ctx)
    {
        string token = Httpx.Bearer(ctx.Request);
        if (token.Length == 0)
        {
            return null;
        }
        JwtClaims? claims = Jwt.Validate(Conf.JwtSecret, token);
        if (claims == null)
        {
            return null;
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "SELECT id, username, pass_hash, salt, context, is_admin, created, balance FROM users WHERE username = $1",
                conn);
            cmd.Parameters.AddWithValue(claims.Sub);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            if (!await reader.ReadAsync())
            {
                return null;
            }
            UserRow row = new(
                reader.GetInt64(0),
                reader.GetString(1),
                reader.GetString(2),
                reader.GetString(3),
                reader.GetString(4),
                reader.GetBoolean(5),
                reader.GetDouble(6),
                reader.GetInt64(7));
            return row;
        }
        catch (PostgresException)
        {
            return null;
        }
    }

    public async Task<IResult> LogFailedLogin(HttpContext ctx, string username)
    {
        await WriteLogin(ctx, username, false, null);
        return Httpx.Err(401, "invalid credentials");
    }

    public async Task WriteLogin(HttpContext ctx, string username, bool success, long? userId)
    {
        try
        {
            await using NpgsqlConnection conn = await Db.OpenLogs();
            await using NpgsqlCommand cmd = new(
                "INSERT INTO login_log (user_id, username, success, ip, user_agent, created) VALUES ($1, $2, $3, $4, $5, $6)",
                conn);
            cmd.Parameters.AddWithValue((object?)userId ?? DBNull.Value);
            cmd.Parameters.AddWithValue(username);
            cmd.Parameters.AddWithValue(success);
            cmd.Parameters.AddWithValue(Httpx.ClientIp(ctx.Request));
            string agent = ctx.Request.Headers.UserAgent.ToString();
            if (agent.Length > 256)
            {
                agent = agent[..256];
            }
            cmd.Parameters.AddWithValue(agent);
            cmd.Parameters.AddWithValue(Httpx.NowF());
            await cmd.ExecuteNonQueryAsync();
        }
        catch (Exception)
        {
        }
    }
}
