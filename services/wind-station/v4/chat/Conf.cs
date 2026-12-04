using System.IO;

namespace WindStation.Chat;

public sealed class Conf
{
    public int Port { get; init; } = 8080;
    public string MongoUri { get; init; } = "";
    public string KviatorUrl { get; init; } = "";
    public string ApiUrl { get; init; } = "";
    public string InternalSecret { get; init; } = "";
    public int Ttl { get; init; } = 2400;
    public int CacheTtl { get; init; } = 3600;

    private static string Env(string name, string fallback)
    {
        string? value = Environment.GetEnvironmentVariable(name);
        if (!string.IsNullOrEmpty(value))
        {
            return value;
        }
        string? path = Environment.GetEnvironmentVariable(name + "_FILE");
        if (!string.IsNullOrEmpty(path))
        {
            try
            {
                return File.ReadAllText(path).Trim();
            }
            catch (IOException)
            {
            }
            catch (UnauthorizedAccessException)
            {
            }
        }
        return fallback;
    }

    private static int EnvInt(string name, int fallback)
    {
        string? value = Environment.GetEnvironmentVariable(name);
        return int.TryParse(value, out int parsed) ? parsed : fallback;
    }

    public static Conf Load()
    {
        return new Conf
        {
            Port = EnvInt("PORT", 8080),
            MongoUri = Env("WS_MONGO_URI", ""),
            KviatorUrl = Env("WS_KVIATOR_URL", "http://wind-station-cache:8080"),
            ApiUrl = Env("WS_API_URL", "http://wind-station-api:8080"),
            InternalSecret = Env("WS_INTERNAL_SECRET", ""),
            Ttl = EnvInt("WS_TTL", 2400),
            CacheTtl = EnvInt("WS_CACHE_TTL", 3600),
        };
    }
}
