using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace WindStation.Chat;

public static class Ws
{
    public static async Task Handler(HttpContext ctx, Service svc, Conf conf)
    {
        string token = ctx.Request.Query["token"].ToString();
        (string User, bool IsAdmin)? identity = await Verify(conf, token);
        if (identity == null)
        {
            ctx.Response.StatusCode = StatusCodes.Status401Unauthorized;
            await ctx.Response.WriteAsync("auth required");
            return;
        }
        if (!ctx.WebSockets.IsWebSocketRequest)
        {
            ctx.Response.StatusCode = StatusCodes.Status400BadRequest;
            await ctx.Response.WriteAsync("websocket required");
            return;
        }
        using WebSocket socket = await ctx.WebSockets.AcceptWebSocketAsync();
        byte[] buffer = new byte[8192];
        while (socket.State == WebSocketState.Open)
        {
            string? frame = await Receive(socket, buffer);
            if (frame == null)
            {
                break;
            }
            string reply = HandleFrame(frame, svc, identity.Value.User, identity.Value.IsAdmin);
            await Send(socket, reply);
        }
    }

    private static string HandleFrame(string frame, Service svc, string user, bool isAdmin)
    {
        JsonElement root;
        try
        {
            root = JsonDocument.Parse(frame).RootElement;
        }
        catch (JsonException)
        {
            return "{\"error\":\"bad json\"}";
        }
        string action = root.TryGetProperty("action", out JsonElement a) ? a.GetString() ?? "" : "";
        string room = root.TryGetProperty("room", out JsonElement r) ? r.GetString() ?? "" : "";
        if (action != "list")
        {
            return "{\"error\":\"bad action\"}";
        }
        if (!Service.ValidRoom(room))
        {
            return "{\"error\":\"bad room\"}";
        }
        RoomDoc? info = svc.Room(room).GetAwaiter().GetResult();
        if (info == null)
        {
            return "{\"error\":\"room not found\"}";
        }
        if (info.User != user && !isAdmin)
        {
            return "{\"error\":\"forbidden\"}";
        }
        List<MsgDoc> messages = svc.Messages(room).GetAwaiter().GetResult();
        return JsonSerializer.Serialize(new Dictionary<string, List<MsgDoc>> { ["messages"] = messages },
            new JsonSerializerOptions(JsonSerializerDefaults.Web));
    }

    private static async Task<string?> Receive(WebSocket socket, byte[] buffer)
    {
        StringBuilder text = new();
        using CancellationTokenSource timeout = new(TimeSpan.FromSeconds(90));
        try
        {
            while (true)
            {
                WebSocketReceiveResult result = await socket.ReceiveAsync(buffer, timeout.Token);
                if (result.MessageType == WebSocketMessageType.Close)
                {
                    return null;
                }
                text.Append(Encoding.UTF8.GetString(buffer, 0, result.Count));
                if (text.Length > 8192)
                {
                    return null;
                }
                if (result.EndOfMessage)
                {
                    return text.ToString();
                }
            }
        }
        catch (Exception)
        {
            return null;
        }
    }

    private static async Task Send(WebSocket socket, string payload)
    {
        if (socket.State != WebSocketState.Open)
        {
            return;
        }
        using CancellationTokenSource timeout = new(TimeSpan.FromSeconds(5));
        try
        {
            await socket.SendAsync(Encoding.UTF8.GetBytes(payload), WebSocketMessageType.Text, true, timeout.Token);
        }
        catch (Exception)
        {
        }
    }

    private static async Task<(string User, bool IsAdmin)?> Verify(Conf conf, string token)
    {
        if (token.Length == 0)
        {
            return null;
        }
        try
        {
            using HttpClient http = new() { Timeout = TimeSpan.FromSeconds(2) };
            using HttpRequestMessage request = new(HttpMethod.Get,
                conf.ApiUrl.TrimEnd('/') + "/api/internal/verify?token=" + Uri.EscapeDataString(token));
            request.Headers.TryAddWithoutValidation("X-Wind-Station-Internal", conf.InternalSecret);
            using HttpResponseMessage response = await http.SendAsync(request);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }
            string body = await response.Content.ReadAsStringAsync();
            JsonElement root = JsonDocument.Parse(body).RootElement;
            string user = root.GetProperty("username").GetString() ?? "";
            bool admin = root.TryGetProperty("is_admin", out JsonElement el) && el.GetBoolean();
            if (user.Length == 0)
            {
                return null;
            }
            return (user, admin);
        }
        catch (Exception)
        {
            return null;
        }
    }
}
