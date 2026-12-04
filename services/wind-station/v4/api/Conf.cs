using System.IO;
using System.Text;

namespace WindStation;

public sealed class Conf
{
    public int Port { get; init; } = 8080;
    public string Dsn { get; init; } = "";
    public string TicketsDsn { get; init; } = "";
    public string PayDsn { get; init; } = "";
    public string LogsDsn { get; init; } = "";
    public string SetupDsn { get; init; } = "";
    public string AdminUser { get; init; } = "admin";
    public string AdminPassword { get; init; } = "";
    public int Ttl { get; init; } = 2400;
    public int LoginFailTtl { get; init; } = 86400;
    public int ChatCost { get; init; } = 150;
    public string AttachmentsDir { get; init; } = "/var/lib/wind-station/attachments";
    public string ChatUrl { get; init; } = "http://wind-station-chat:8080";
    public string S3Endpoint { get; init; } = "";
    public string S3Key { get; init; } = "";
    public string S3Secret { get; init; } = "";
    public string S3Bucket { get; init; } = "";
    public string InternalSecret { get; init; } = "";
    public string JwtSecret { get; init; } = "";
    public int JwtTtl { get; init; } = 3600;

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

    public static string NormalizeDsn(string dsn)
    {
        if (dsn.Length == 0)
        {
            return dsn;
        }
        if (!dsn.StartsWith("postgres://", StringComparison.Ordinal)
            && !dsn.StartsWith("postgresql://", StringComparison.Ordinal))
        {
            return dsn;
        }
        Uri uri = new(dsn);
        string[] creds = uri.UserInfo.Split(':', 2);
        string user = Uri.UnescapeDataString(creds[0]);
        string pass = creds.Length > 1 ? Uri.UnescapeDataString(creds[1]) : "";
        int port = uri.Port > 0 ? uri.Port : 5432;
        string database = uri.AbsolutePath.Trim('/');
        StringBuilder result = new();
        result.Append("Host=").Append(uri.Host)
            .Append(";Port=").Append(port)
            .Append(";Database=").Append(database)
            .Append(";Username=").Append(user)
            .Append(";Password=").Append(pass);
        foreach (string pair in uri.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            string[] kv = pair.Split('=', 2);
            if (kv.Length != 2)
            {
                continue;
            }
            if (kv[0] == "sslmode")
            {
                result.Append(";SSL Mode=").Append(kv[1] == "disable" ? "Disable" : kv[1]);
            }
            else if (kv[0] == "connect_timeout" || kv[0] == "timeout")
            {
                result.Append(";Timeout=").Append(kv[1]);
            }
            else
            {
                result.Append(';').Append(kv[0]).Append('=').Append(kv[1]);
            }
        }
        return result.ToString();
    }

    public static Conf Load()
    {
        return new Conf
        {
            Port = EnvInt("PORT", 8080),
            Dsn = NormalizeDsn(Env("WS_DSN", "")),
            TicketsDsn = NormalizeDsn(Env("WS_TICKETS_DSN", "")),
            PayDsn = NormalizeDsn(Env("WS_BILLING_DSN", "")),
            LogsDsn = NormalizeDsn(Env("WS_LOGS_DSN", "")),
            SetupDsn = NormalizeDsn(Env("WS_SETUP_DSN", "")),
            AdminUser = Env("WS_ADMIN_USER", "admin"),
            AdminPassword = Env("WS_ADMIN_PASSWORD", ""),
            Ttl = EnvInt("WS_TTL", 2400),
            LoginFailTtl = EnvInt("WS_LOGIN_FAIL_TTL", 86400),
            ChatCost = EnvInt("WS_CHAT_COST", 150),
            AttachmentsDir = Env("WS_ATTACHMENTS_DIR", "/var/lib/wind-station/attachments"),
            ChatUrl = Env("WS_CHAT_URL", "http://wind-station-chat:8080"),
            S3Endpoint = Env("WS_S3_ENDPOINT", ""),
            S3Key = Env("WS_S3_KEY", ""),
            S3Secret = Env("WS_S3_SECRET", ""),
            S3Bucket = Env("WS_S3_BUCKET", "wind-uploads"),
            InternalSecret = Env("WS_INTERNAL_SECRET", ""),
            JwtSecret = Env("WS_JWT_SECRET", ""),
            JwtTtl = EnvInt("WS_JWT_TTL", 3600),
        };
    }
}
