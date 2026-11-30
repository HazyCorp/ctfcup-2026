using Microsoft.AspNetCore.Http;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> TelemetrySend(HttpContext ctx)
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
        string device = body.Value.Str("device");
        string text = body.Value.Str("text");
        if (device.Length < 1 || device.Length > 64 || text.Length < 1 || text.Length > 4096)
        {
            return Httpx.Err(422, "bad telemetry");
        }
        string? id = await Chat.TelemetryAdd(user.Username, device, text);
        if (id == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new SendOut(true, id));
    }

    private async Task<IResult> TelemetryList(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        List<TelemetryDoc>? items = await Chat.TelemetryList(user.Username);
        if (items == null)
        {
            return Httpx.Err(503, "chat unavailable");
        }
        return Httpx.Json(new TelemetryOut(items));
    }
}
