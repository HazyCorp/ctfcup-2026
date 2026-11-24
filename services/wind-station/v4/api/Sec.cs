using System.Security.Cryptography;

namespace WindStation;

public static class Sec
{
    public static string Hex(int bytes)
    {
        return Convert.ToHexString(RandomNumberGenerator.GetBytes(bytes)).ToLowerInvariant();
    }

    public static string Id(string prefix)
    {
        return prefix + "_" + Hex(6);
    }

    public static string NewContext()
    {
        return "wsc_" + Hex(16);
    }

    public static string Receipt()
    {
        return Hex(16);
    }

    public static bool Equal(string a, string b)
    {
        byte[] x = System.Text.Encoding.UTF8.GetBytes(a);
        byte[] y = System.Text.Encoding.UTF8.GetBytes(b);
        return CryptographicOperations.FixedTimeEquals(x, y);
    }

    public static long NowF()
    {
        return DateTimeOffset.UtcNow.ToUnixTimeSeconds();
    }
}
