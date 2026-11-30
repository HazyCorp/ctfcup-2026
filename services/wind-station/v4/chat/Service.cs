using System.Text.Json;
using System.Text.RegularExpressions;

namespace WindStation.Chat;

public sealed class Service
{
    private static readonly JsonSerializerOptions JsonOpts = new(JsonSerializerDefaults.Web);
    private static readonly Regex RoomPattern = new("^[A-Za-z0-9._-]{1,64}$");

    private readonly MongoStore store;
    private readonly Cache cache;

    public Service(MongoStore store, Cache cache)
    {
        this.store = store;
        this.cache = cache;
    }

    public static bool ValidRoom(string room)
    {
        return RoomPattern.IsMatch(room);
    }

    public async Task<string> Send(string room, string user, string text, string attachment)
    {
        string id = await store.Send(room, user, text, attachment);
        await cache.Del("room:" + room);
        return id;
    }

    public async Task<List<MsgDoc>> Messages(string room)
    {
        string key = "room:" + room;
        string? cached = await cache.Get(key);
        List<MsgDoc>? parsed = DecodeMessages(cached);
        if (parsed != null)
        {
            return parsed;
        }
        List<MsgDoc> list = await store.ListMessages(room, 100);
        await cache.Put(key, JsonSerializer.Serialize(list, JsonOpts), 60);
        return list;
    }

    public async Task<List<MsgDoc>> Search(string room, string user, string term)
    {
        string key = "snapshot:" + user + ":" + room;
        string? cached = await cache.Get(key);
        List<MsgDoc>? msgs = DecodeMessages(cached);
        if (msgs == null)
        {
            msgs = await store.SearchScoped(room, user, 100);
            await cache.Nx(key, JsonSerializer.Serialize(msgs, JsonOpts));
        }
        string needle = term.ToLowerInvariant();
        return msgs.Where(m => m.Text.ToLowerInvariant().Contains(needle)).ToList();
    }

    public Task<RoomDoc?> Room(string room)
    {
        return store.GetRoom(room);
    }

    public Task<List<RoomDoc>> Rooms()
    {
        return store.ListRooms(200);
    }

    public Task<string> AddTelemetry(string user, string device, string text)
    {
        return store.AddTelemetry(user, device, text);
    }

    public async Task<List<TelemetryDoc>> Telemetry(string user)
    {
        List<MongoDB.Bson.BsonDocument> docs = await store.ListTelemetry(user, 50);
        return docs.Select(d => new TelemetryDoc(
            d.GetValue("_id", "").AsString,
            d.GetValue("device", "").AsString,
            d.GetValue("text", "").AsString,
            d.GetValue("created", 0.0).AsDouble)).ToList();
    }

    private static List<MsgDoc>? DecodeMessages(string? json)
    {
        if (json == null)
        {
            return null;
        }
        try
        {
            return JsonSerializer.Deserialize<List<MsgDoc>>(json, JsonOpts);
        }
        catch (JsonException)
        {
            return null;
        }
    }
}
