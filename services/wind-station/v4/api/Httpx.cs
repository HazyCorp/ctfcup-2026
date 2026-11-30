using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Http;

namespace WindStation;

public static class Httpx
{
    public const long MaxBody = 1048576;

    public static readonly JsonSerializerOptions JsonOpts = new(JsonSerializerDefaults.Web);

    public static IResult Json(object payload, int status = 200)
    {
        string body = JsonSerializer.Serialize(payload, JsonOpts);
        return Results.Content(body, "application/json", Encoding.UTF8, status);
    }

    public static IResult Err(int status, string message)
    {
        return Json(new ErrorOut(message), status);
    }

    public static IResult Bytes(byte[] data, string contentType)
    {
        return Results.Bytes(data, contentType);
    }

    public static async Task<JsonElement?> Body(HttpContext ctx)
    {
        try
        {
            using StreamReader reader = new(ctx.Request.Body, Encoding.UTF8);
            string text = await reader.ReadToEndAsync(ctx.RequestAborted);
            if (Encoding.UTF8.GetByteCount(text) > MaxBody)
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
        catch (InvalidOperationException)
        {
            return null;
        }
    }

    public static string Str(this JsonElement el, string name)
    {
        if (el.TryGetProperty(name, out JsonElement v) && v.ValueKind == JsonValueKind.String)
        {
            return v.GetString() ?? "";
        }
        return "";
    }

    public static double Num(this JsonElement el, string name)
    {
        if (el.TryGetProperty(name, out JsonElement v) && v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out double d))
        {
            return d;
        }
        return 0;
    }

    public static long Long(this JsonElement el, string name)
    {
        if (el.TryGetProperty(name, out JsonElement v))
        {
            if (v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out long l))
            {
                return l;
            }
            if (v.ValueKind == JsonValueKind.String && long.TryParse(v.GetString(), out long p))
            {
                return p;
            }
        }
        return 0;
    }

    public static string Bearer(HttpRequest req)
    {
        string? header = req.Headers.Authorization;
        if (string.IsNullOrEmpty(header))
        {
            return "";
        }
        const string prefix = "Bearer ";
        if (header.StartsWith(prefix, StringComparison.Ordinal))
        {
            return header[prefix.Length..].Trim();
        }
        return "";
    }

    public static string ClientIp(HttpRequest req)
    {
        string? fwd = req.Headers["X-Forwarded-For"];
        if (!string.IsNullOrEmpty(fwd))
        {
            int comma = fwd.IndexOf(',');
            return (comma >= 0 ? fwd[..comma] : fwd).Trim();
        }
        string? real = req.Headers["X-Real-IP"];
        if (!string.IsNullOrEmpty(real))
        {
            return real.Trim();
        }
        return req.HttpContext.Connection.RemoteIpAddress?.ToString() ?? "";
    }

    public static double NowF()
    {
        return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() / 1000.0;
    }
}
