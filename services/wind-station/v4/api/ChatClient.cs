using System.Text;
using System.Text.Json;

namespace WindStation;

public sealed class ChatClient
{
    private readonly HttpClient http;
    private readonly string secret;

    public ChatClient(Conf conf)
    {
        http = new HttpClient
        {
            BaseAddress = new Uri(conf.ChatUrl),
            Timeout = TimeSpan.FromSeconds(5),
        };
        secret = conf.InternalSecret;
    }

    public async Task<string?> Send(string room, string user, string text, string attachment)
    {
        Dictionary<string, string> payload = new()
        {
            ["room"] = room,
            ["user"] = user,
            ["text"] = text,
            ["attachment"] = attachment,
        };
        JsonElement? el = await Call(HttpMethod.Post, "/internal/chat/message", Json(payload));
        if (el == null)
        {
            return null;
        }
        return el.Value.Str("id");
    }

    public async Task<(int Status, RoomDoc? Room)> GetRoom(string room)
    {
        (int status, JsonElement? el) = await Call2(HttpMethod.Get, "/internal/chat/room?room=" + Uri.EscapeDataString(room), null);
        if (status != 200 || el == null || el.Value.ValueKind != JsonValueKind.Object)
        {
            return (status, null);
        }
        string id = el.Value.Str("id");
        if (id.Length == 0)
        {
            return (404, null);
        }
        return (200, new RoomDoc(id, el.Value.Str("user"), el.Value.Num("created")));
    }

    public async Task<List<MsgDoc>?> ListMessages(string room)
    {
        JsonElement? el = await Call(HttpMethod.Get, "/internal/chat/messages?room=" + Uri.EscapeDataString(room), null);
        return el == null ? null : ReadMessages(el.Value);
    }

    public async Task<List<MsgDoc>?> Search(string room, string user, string query)
    {
        Dictionary<string, string> payload = new()
        {
            ["room"] = room,
            ["user"] = user,
            ["query"] = query,
        };
        JsonElement? el = await Call(HttpMethod.Post, "/internal/chat/search", Json(payload));
        return el == null ? null : ReadMessages(el.Value);
    }

    public async Task<string?> TelemetryAdd(string user, string device, string text)
    {
        Dictionary<string, string> payload = new()
        {
            ["user"] = user,
            ["device"] = device,
            ["text"] = text,
        };
        JsonElement? el = await Call(HttpMethod.Post, "/internal/telemetry", Json(payload));
        if (el == null)
        {
            return null;
        }
        return el.Value.Str("id");
    }

    public async Task<List<TelemetryDoc>?> TelemetryList(string user)
    {
        JsonElement? el = await Call(HttpMethod.Get, "/internal/telemetry?user=" + Uri.EscapeDataString(user), null);
        if (el == null)
        {
            return null;
        }
        List<TelemetryDoc> items = [];
        if (el.Value.TryGetProperty("items", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                items.Add(new TelemetryDoc(
                    item.Str("id"),
                    item.Str("device"),
                    item.Str("text"),
                    item.Num("created")));
            }
        }
        return items;
    }

    public async Task<List<RoomDoc>?> ListRooms()
    {
        JsonElement? el = await Call(HttpMethod.Get, "/internal/chat/rooms", null);
        if (el == null)
        {
            return null;
        }
        List<RoomDoc> rooms = [];
        if (el.Value.TryGetProperty("rooms", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                rooms.Add(new RoomDoc(item.Str("id"), item.Str("user"), item.Num("created")));
            }
        }
        return rooms;
    }

    private static List<MsgDoc> ReadMessages(JsonElement el)
    {
        List<MsgDoc> messages = [];
        if (el.TryGetProperty("messages", out JsonElement arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (JsonElement item in arr.EnumerateArray())
            {
                messages.Add(new MsgDoc(
                    item.Str("id"),
                    item.Str("room"),
                    item.Str("user"),
                    item.Str("text"),
                    item.Num("created"),
                    item.Str("attachment")));
            }
        }
        return messages;
    }

    private static StringContent Json(object payload)
    {
        return new StringContent(JsonSerializer.Serialize(payload), Encoding.UTF8, "application/json");
    }

    private async Task<JsonElement?> Call(HttpMethod method, string path, HttpContent? content)
    {
        (int status, JsonElement? el) = await Call2(method, path, content);
        return status == 200 ? el : null;
    }

    private async Task<(int Status, JsonElement? Body)> Call2(HttpMethod method, string path, HttpContent? content)
    {
        try
        {
            using HttpRequestMessage request = new(method, path);
            if (content != null)
            {
                request.Content = content;
            }
            request.Headers.TryAddWithoutValidation("x-wind-internal", secret);
            using HttpResponseMessage response = await http.SendAsync(request);
            int status = (int)response.StatusCode;
            if (status != 200)
            {
                return (status, null);
            }
            string body = await response.Content.ReadAsStringAsync();
            return (200, JsonDocument.Parse(body).RootElement.Clone());
        }
        catch (Exception)
        {
            return (0, null);
        }
    }
}
