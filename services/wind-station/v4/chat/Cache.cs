using System.Text;

namespace WindStation.Chat;

public sealed class Cache
{
    private readonly HttpClient http = new() { Timeout = TimeSpan.FromSeconds(2) };
    private readonly string baseUrl;
    private readonly int defaultTtl;

    public Cache(Conf conf)
    {
        baseUrl = conf.KviatorUrl.TrimEnd('/');
        defaultTtl = conf.CacheTtl > 0 ? conf.CacheTtl : 3600;
    }

    public async Task<string?> Get(string key)
    {
        try
        {
            using HttpResponseMessage response = await http.GetAsync(
                $"{baseUrl}/kv?key={Uri.EscapeDataString(key)}");
            if (response.StatusCode != System.Net.HttpStatusCode.OK)
            {
                return null;
            }
            return await response.Content.ReadAsStringAsync();
        }
        catch (Exception)
        {
            return null;
        }
    }

    public async Task Put(string key, string value, int ttlSeconds)
    {
        try
        {
            using StringContent content = new(value, Encoding.UTF8, "application/octet-stream");
            using HttpResponseMessage response = await http.PutAsync(
                $"{baseUrl}/kv?key={Uri.EscapeDataString(key)}&ttl={ttlSeconds}", content);
        }
        catch (Exception)
        {
        }
    }

    public async Task<bool> Nx(string key, string value)
    {
        try
        {
            using StringContent content = new(value, Encoding.UTF8, "application/octet-stream");
            using HttpResponseMessage response = await http.PostAsync(
                $"{baseUrl}/kv/nx?key={Uri.EscapeDataString(key)}&ttl={defaultTtl}", content);
            if (response.StatusCode != System.Net.HttpStatusCode.OK)
            {
                return false;
            }
            string body = await response.Content.ReadAsStringAsync();
            return body == "1";
        }
        catch (Exception)
        {
            return false;
        }
    }

    public async Task Del(string key)
    {
        try
        {
            using HttpRequestMessage request = new(HttpMethod.Delete,
                $"{baseUrl}/kv?key={Uri.EscapeDataString(key)}");
            using HttpResponseMessage response = await http.SendAsync(request);
        }
        catch (Exception)
        {
        }
    }
}
