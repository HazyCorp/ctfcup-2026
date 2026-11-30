using System.Security.Cryptography;
using System.Text;

namespace WindStation;

public static class Passwords
{
    private const int Iterations = 120000;
    private const int KeyLen = 32;

    public static string NewSalt()
    {
        return Sec.Hex(16);
    }

    public static string Hash(string password, string saltHex)
    {
        byte[] key = Rfc2898DeriveBytes.Pbkdf2(
            Encoding.UTF8.GetBytes(password),
            SaltBytes(saltHex),
            Iterations,
            HashAlgorithmName.SHA256,
            KeyLen);
        return Convert.ToHexString(key).ToLowerInvariant();
    }

    private static byte[] SaltBytes(string saltHex)
    {
        try
        {
            return Convert.FromHexString(saltHex);
        }
        catch (FormatException)
        {
            return Encoding.UTF8.GetBytes(saltHex);
        }
    }

    public static bool Verify(string password, string saltHex, string expectedHex)
    {
        byte[] got;
        byte[] want;
        try
        {
            got = Rfc2898DeriveBytes.Pbkdf2(
                Encoding.UTF8.GetBytes(password),
                SaltBytes(saltHex),
                Iterations,
                HashAlgorithmName.SHA256,
                KeyLen);
            want = Convert.FromHexString(expectedHex);
        }
        catch (Exception)
        {
            return false;
        }
        return got.Length == want.Length && CryptographicOperations.FixedTimeEquals(got, want);
    }

    public static string DummyHash()
    {
        return Hash("dummy-password-for-timing", NewSalt());
    }
}
