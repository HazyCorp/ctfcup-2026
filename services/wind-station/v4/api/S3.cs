using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace WindStation;

public sealed class S3
{
    private static readonly string EmptyHash =
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private readonly HttpClient http = new() { Timeout = TimeSpan.FromSeconds(8) };
    private readonly string endpoint;
    private readonly string accessKey;
    private readonly string secretKey;
    private readonly string bucket;

    private S3(Conf conf)
    {
        endpoint = conf.S3Endpoint;
        accessKey = conf.S3Key;
        secretKey = conf.S3Secret;
        bucket = conf.S3Bucket;
    }

    public static async Task<S3?> TryCreateAsync(Conf conf)
    {
        if (conf.S3Endpoint.Length == 0 || conf.S3Key.Length == 0)
        {
            return null;
        }
        S3 client = new(conf);
        for (int i = 0; i < 60; i++)
        {
            int? head = await client.Raw(HttpMethod.Head, $"/{conf.S3Bucket}", null, null);
            if (head == 200)
            {
                return client;
            }
            if (head == 404)
            {
                int? made = await client.Raw(HttpMethod.Put, $"/{conf.S3Bucket}", null, null);
                if (made == 200 || made == 409)
                {
                    return client;
                }
            }
            await Task.Delay(2000);
        }
        return null;
    }

    public async Task<bool> Put(string id, string contentType, byte[] data)
    {
        int? status = await Raw(HttpMethod.Put, $"/{bucket}/{id}", data, contentType);
        return status == 200;
    }

    public async Task<byte[]?> Get(string id)
    {
        try
        {
            using HttpRequestMessage request = Build(HttpMethod.Get, $"/{bucket}/{id}", Array.Empty<byte>(), null);
            using HttpResponseMessage response = await http.SendAsync(request);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }
            return await response.Content.ReadAsByteArrayAsync();
        }
        catch (Exception)
        {
            return null;
        }
    }

    private async Task<int?> Raw(HttpMethod method, string path, byte[]? data, string? contentType)
    {
        try
        {
            using HttpRequestMessage request = Build(method, path, data ?? Array.Empty<byte>(), contentType);
            using HttpResponseMessage response = await http.SendAsync(request);
            return (int)response.StatusCode;
        }
        catch (Exception)
        {
            return null;
        }
    }

    private HttpRequestMessage Build(HttpMethod method, string path, byte[] payload, string? contentType)
    {
        string amzDate = DateTime.UtcNow.ToString("yyyyMMdd'T'HHmmss'Z'", CultureInfo.InvariantCulture);
        string dateStamp = amzDate[..8];
        string payloadHash = payload.Length == 0 ? EmptyHash : Hex(SHA256.HashData(payload));

        List<(string Name, string Value)> headers =
        [
            ("host", endpoint),
            ("x-amz-content-sha256", payloadHash),
            ("x-amz-date", amzDate),
        ];
        if (contentType != null)
        {
            headers.Add(("content-type", contentType));
        }
        headers.Sort((a, b) => string.CompareOrdinal(a.Name, b.Name));

        StringBuilder canonicalHeaders = new();
        List<string> names = [];
        foreach ((string name, string value) in headers)
        {
            canonicalHeaders.Append(name).Append(':').Append(value.Trim()).Append('\n');
            names.Add(name);
        }
        string signedHeaders = string.Join(";", names);
        string canonicalUri = CanonicalUri(path);
        string canonicalRequest = string.Join('\n',
            method.Method, canonicalUri, "", canonicalHeaders.ToString(), signedHeaders, payloadHash);

        string scope = $"{dateStamp}/us-east-1/s3/aws4_request";
        string stringToSign = string.Join('\n',
            "AWS4-HMAC-SHA256", amzDate, scope, Hex(SHA256.HashData(Encoding.UTF8.GetBytes(canonicalRequest))));

        byte[] kDate = Hmac(Encoding.UTF8.GetBytes("AWS4" + secretKey), dateStamp);
        byte[] kRegion = Hmac(kDate, "us-east-1");
        byte[] kService = Hmac(kRegion, "s3");
        byte[] kSigning = Hmac(kService, "aws4_request");
        string signature = Hex(Hmac(kSigning, stringToSign));

        HttpRequestMessage request2 = new(method, $"http://{endpoint}{path}");
        if (payload.Length > 0 || method == HttpMethod.Put)
        {
            request2.Content = new ByteArrayContent(payload);
            if (contentType != null)
            {
                request2.Content.Headers.TryAddWithoutValidation("Content-Type", contentType);
            }
        }
        request2.Headers.TryAddWithoutValidation("x-amz-date", amzDate);
        request2.Headers.TryAddWithoutValidation("x-amz-content-sha256", payloadHash);
        request2.Headers.TryAddWithoutValidation("Authorization",
            $"AWS4-HMAC-SHA256 Credential={accessKey}/{scope}, SignedHeaders={signedHeaders}, Signature={signature}");
        return request2;
    }

    private static string CanonicalUri(string path)
    {
        string[] segments = path.Split('/');
        for (int i = 0; i < segments.Length; i++)
        {
            segments[i] = UriEncode(segments[i]);
        }
        return string.Join('/', segments);
    }

    private static string UriEncode(string text)
    {
        StringBuilder outText = new();
        foreach (byte b in Encoding.UTF8.GetBytes(text))
        {
            char c = (char)b;
            if (char.IsAsciiLetterOrDigit(c) || c == '-' || c == '.' || c == '_' || c == '~')
            {
                outText.Append(c);
            }
            else
            {
                outText.Append('%').Append(b.ToString("X2", CultureInfo.InvariantCulture));
            }
        }
        return outText.ToString();
    }

    private static byte[] Hmac(byte[] key, string data)
    {
        using HMACSHA256 hmac = new(key);
        return hmac.ComputeHash(Encoding.UTF8.GetBytes(data));
    }

    private static string Hex(byte[] data)
    {
        return Convert.ToHexString(data).ToLowerInvariant();
    }
}
