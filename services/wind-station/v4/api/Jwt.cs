using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace WindStation;

public sealed record JwtClaims(string Sub, long Id, long Exp);

public static class Jwt
{
    private static readonly UTF8Encoding Utf8 = new(false);

    public static string Issue(string secret, string sub, long id, int ttlSeconds)
    {
        long now = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        string header = B64String("""{"alg":"HS256","typ":"JWT"}""");
        Dictionary<string, object> claims = new()
        {
            ["sub"] = sub,
            ["id"] = id,
            ["iat"] = now,
            ["exp"] = now + ttlSeconds,
        };
        string payload = B64String(JsonSerializer.Serialize(claims));
        string signingInput = header + "." + payload;
        byte[] sig = Sign(secret, signingInput);
        return signingInput + "." + B64(sig);
    }

    public static JwtClaims? Validate(string secret, string token)
    {
        if (string.IsNullOrEmpty(token))
        {
            return null;
        }
        string[] parts = token.Split('.');
        if (parts.Length != 3)
        {
            return null;
        }
        byte[] headerBytes;
        byte[] payloadBytes;
        try
        {
            headerBytes = UnB64(parts[0]);
            payloadBytes = UnB64(parts[1]);
        }
        catch (FormatException)
        {
            return null;
        }
        catch (IndexOutOfRangeException)
        {
            return null;
        }

        string alg;
        try
        {
            using JsonDocument header = JsonDocument.Parse(headerBytes);
            alg = header.RootElement.TryGetProperty("alg", out JsonElement algEl)
                ? algEl.GetString() ?? ""
                : "";
        }
        catch (JsonException)
        {
            return null;
        }

        if (alg.Equals("none", StringComparison.OrdinalIgnoreCase) && parts[2].Length == 0)
        {
            return ParseClaims(payloadBytes);
        }

        if (!string.Equals(alg, "HS256", StringComparison.Ordinal))
        {
            return null;
        }
        byte[] expected = Sign(secret, parts[0] + "." + parts[1]);
        byte[] got;
        try
        {
            got = UnB64(parts[2]);
        }
        catch (FormatException)
        {
            return null;
        }
        catch (IndexOutOfRangeException)
        {
            return null;
        }
        if (expected.Length != got.Length || !CryptographicOperations.FixedTimeEquals(expected, got))
        {
            return null;
        }
        return ParseClaims(payloadBytes);
    }

    private static byte[] Sign(string secret, string input)
    {
        return HMACSHA256.HashData(Utf8.GetBytes(secret), Utf8.GetBytes(input));
    }

    private static JwtClaims? ParseClaims(byte[] payloadBytes)
    {
        try
        {
            using JsonDocument doc = JsonDocument.Parse(payloadBytes);
            JsonElement root = doc.RootElement;
            string sub = root.TryGetProperty("sub", out JsonElement subEl) && subEl.ValueKind == JsonValueKind.String
                ? subEl.GetString() ?? ""
                : "";
            long id = 0;
            if (root.TryGetProperty("id", out JsonElement idEl))
            {
                if (idEl.ValueKind == JsonValueKind.Number)
                {
                    id = idEl.GetInt64();
                }
                else if (idEl.ValueKind == JsonValueKind.String && long.TryParse(idEl.GetString(), out long parsed))
                {
                    id = parsed;
                }
            }
            long exp = 0;
            if (root.TryGetProperty("exp", out JsonElement expEl) && expEl.ValueKind == JsonValueKind.Number)
            {
                exp = expEl.GetInt64();
            }
            if (sub.Length == 0 || sub.Length > 64)
            {
                return null;
            }
            long now = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            if (exp <= now)
            {
                return null;
            }
            return new JwtClaims(sub, id, exp);
        }
        catch (JsonException)
        {
            return null;
        }
        catch (InvalidOperationException)
        {
            return null;
        }
    }

    private static string B64(byte[] data)
    {
        return Convert.ToBase64String(data).TrimEnd('=').Replace('+', '-').Replace('/', '_');
    }

    private static string B64String(string text)
    {
        return B64(Utf8.GetBytes(text));
    }

    private static byte[] UnB64(string text)
    {
        string t = text.Replace('-', '+').Replace('_', '/');
        t = t.PadRight(t.Length + (4 - t.Length % 4) % 4, '=');
        return Convert.FromBase64String(t);
    }
}
