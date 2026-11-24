using System.Text;
using System.Text.Json;

namespace WindStation.Chat;

public static class Handlers
{
    private static readonly JsonSerializerOptions JsonOpts = new(JsonSerializerDefaults.Web);

    public static async Task<IResult> Message(HttpContext ctx, Service svc)
    {
        JsonElement? body = await Body(ctx);
        if (body == null)
        {
            return Err(400, "bad json");
        }
        string room = Str(body.Value, "room");
        string user = Str(body.Value, "user");
        string text = Str(body.Value, "text");
        string attachment = Str(body.Value, "attachment");
        if (!Service.ValidRoom(room) || user.Length < 1 || user.Length > 64 || text.Length < 1 || text.Length > 4096 || attachment.Length > 64)
        {
            return Err(400, "bad request");
        }
        string id = await svc.Send(room, user, text, attachment);
        return Ok(new Dictionary<string, string> { ["id"] = id });
    }

    public static async Task<IResult> Messages(HttpContext ctx, Service svc)
    {
        string room = ctx.Request.Query["room"].ToString();
        if (!Service.ValidRoom(room))
        {
            return Err(400, "bad request");
        }
        List<MsgDoc> messages = await svc.Messages(room);
        return Ok(new Dictionary<string, List<MsgDoc>> { ["messages"] = messages });
    }

    public static async Task<IResult> Room(HttpContext ctx, Service svc)
    {
        string room = ctx.Request.Query["room"].ToString();
        if (!Service.ValidRoom(room))
        {
            return Err(400, "bad request");
        }
        RoomDoc? doc = await svc.Room(room);
        if (doc == null)
        {
            return Err(404, "room not found");
        }
        return Ok(doc);
    }

    public static async Task<IResult> Rooms(HttpContext ctx, Service svc)
    {
        List<RoomDoc> rooms = await svc.Rooms();
        return Ok(new Dictionary<string, List<RoomDoc>> { ["rooms"] = rooms });
    }

    public static async Task<IResult> Search(HttpContext ctx, Service svc)
    {
        JsonElement? body = await Body(ctx);
        if (body == null)
        {
            return Err(400, "bad json");
        }
        string room = Str(body.Value, "room");
        string user = Str(body.Value, "user");
        string query = Str(body.Value, "query");
        if (!Service.ValidRoom(room) || user.Length < 1 || user.Length > 64)
        {
            return Err(400, "bad request");
        }
        if (query.Length < 1 || Encoding.UTF8.GetByteCount(query) > 4096)
        {
            return Err(400, "bad query");
        }
        List<MsgDoc> messages = await svc.Search(room, user, query);
        return Ok(new Dictionary<string, List<MsgDoc>> { ["messages"] = messages });
    }

    public static async Task<IResult> TelemetryAdd(HttpContext ctx, Service svc)
    {
        JsonElement? body = await Body(ctx);
        if (body == null)
        {
            return Err(400, "bad json");
        }
        string user = Str(body.Value, "user");
        string device = Str(body.Value, "device");
        string text = Str(body.Value, "text");
        if (user.Length < 1 || user.Length > 64 || device.Length < 1 || device.Length > 64 || text.Length < 1 || text.Length > 4096)
        {
            return Err(400, "bad request");
        }
        string id = await svc.AddTelemetry(user, device, text);
        return Ok(new Dictionary<string, string> { ["id"] = id });
    }

    public static async Task<IResult> TelemetryList(HttpContext ctx, Service svc)
    {
        string user = ctx.Request.Query["user"].ToString();
        if (user.Length < 1 || user.Length > 64)
        {
            return Err(400, "bad request");
        }
        List<TelemetryDoc> items = await svc.Telemetry(user);
        return Ok(new Dictionary<string, List<TelemetryDoc>> { ["items"] = items });
    }

    private static async Task<JsonElement?> Body(HttpContext ctx)
    {
        try
        {
            using StreamReader reader = new(ctx.Request.Body, Encoding.UTF8);
            string text = await reader.ReadToEndAsync(ctx.RequestAborted);
            if (Encoding.UTF8.GetByteCount(text) > 1048576)
            {
                return null;
            }
            return JsonDocument.Parse(text).RootElement.Clone();
        }
        catch (JsonException)
        {
            return null;
        }
        catch (IOException)
        {
            return null;
        }
    }

    private static string Str(JsonElement el, string name)
    {
        if (el.TryGetProperty(name, out JsonElement v) && v.ValueKind == JsonValueKind.String)
        {
            return v.GetString() ?? "";
        }
        return "";
    }

    private static IResult Ok(object payload)
    {
        return Results.Content(JsonSerializer.Serialize(payload, JsonOpts), "application/json", Encoding.UTF8);
    }

    private static IResult Err(int status, string message)
    {
        return Results.Content(
            JsonSerializer.Serialize(new Dictionary<string, string> { ["error"] = message }, JsonOpts),
            "application/json", Encoding.UTF8, status);
    }
}
