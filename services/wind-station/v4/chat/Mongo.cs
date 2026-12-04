using System.Security.Cryptography;
using MongoDB.Bson;
using MongoDB.Driver;

namespace WindStation.Chat;

public sealed class MongoStore
{
    private readonly IMongoDatabase database;
    private readonly IMongoCollection<BsonDocument> messages;
    private readonly IMongoCollection<BsonDocument> rooms;
    private readonly IMongoCollection<BsonDocument> telemetry;

    private MongoStore(IMongoDatabase database)
    {
        this.database = database;
        messages = database.GetCollection<BsonDocument>("messages");
        rooms = database.GetCollection<BsonDocument>("rooms");
        telemetry = database.GetCollection<BsonDocument>("telemetry");
    }

    public async Task PingAsync()
    {
        using CancellationTokenSource cts = new(TimeSpan.FromSeconds(2));
        await database.RunCommandAsync<BsonDocument>(new BsonDocument("ping", 1), cancellationToken: cts.Token);
    }

    public static async Task<MongoStore> ConnectAsync(string uri)
    {
        Exception? last = null;
        for (int i = 0; i < 60; i++)
        {
            try
            {
                MongoClient client = new(uri);
                IMongoDatabase database = client.GetDatabase("windchat");
                await database.RunCommandAsync<BsonDocument>(new BsonDocument("ping", 1));
                MongoStore store = new(database);
                await store.EnsureIndexes();
                return store;
            }
            catch (Exception e)
            {
                last = e;
                await Task.Delay(2000);
            }
        }
        throw last ?? new InvalidOperationException("mongo unreachable");
    }

    private async Task EnsureIndexes()
    {
        try
        {
            await messages.Indexes.CreateOneAsync(
                new CreateIndexModel<BsonDocument>(Builders<BsonDocument>.IndexKeys
                    .Ascending("room").Ascending("created")));
            await rooms.Indexes.CreateOneAsync(
                new CreateIndexModel<BsonDocument>(Builders<BsonDocument>.IndexKeys
                    .Ascending("created")));
        }
        catch (MongoException)
        {
        }
    }

    public async Task<string> Send(string room, string user, string text, string attachment)
    {
        double created = NowF();
        BsonDocument roomFilter = new() { ["_id"] = room };
        BsonDocument roomUpdate = new()
        {
            ["$setOnInsert"] = new BsonDocument { ["owner"] = user, ["created"] = created },
        };
        await rooms.UpdateOneAsync(roomFilter, roomUpdate, new UpdateOptions { IsUpsert = true });
        string id = "m_" + Convert.ToHexString(RandomNumberGenerator.GetBytes(6)).ToLowerInvariant();
        BsonDocument doc = new()
        {
            ["_id"] = id,
            ["room"] = room,
            ["user"] = user,
            ["text"] = text,
            ["created"] = created,
            ["attachment"] = attachment,
        };
        await messages.InsertOneAsync(doc);
        return id;
    }

    public async Task<List<MsgDoc>> ListMessages(string room, int limit)
    {
        BsonDocument filter = new() { ["room"] = room };
        SortDefinition<BsonDocument> sort = Builders<BsonDocument>.Sort.Ascending("created");
        List<BsonDocument> docs = await messages
            .Find(filter)
            .Sort(sort)
            .Limit(limit)
            .ToListAsync();
        return docs.Select(ReadMsg).ToList();
    }

    public async Task<List<MsgDoc>> SearchScoped(string room, string user, int limit)
    {
        BsonDocument filter = new() { ["room"] = room, ["user"] = user };
        SortDefinition<BsonDocument> sort = Builders<BsonDocument>.Sort.Ascending("created");
        List<BsonDocument> docs = await messages
            .Find(filter)
            .Sort(sort)
            .Limit(limit)
            .ToListAsync();
        return docs.Select(ReadMsg).ToList();
    }

    public async Task<RoomDoc?> GetRoom(string room)
    {
        BsonDocument filter = new() { ["_id"] = room };
        BsonDocument? doc = await rooms.Find(filter).FirstOrDefaultAsync();
        if (doc == null)
        {
            return null;
        }
        return new RoomDoc(room, doc.GetValue("owner", "").AsString, doc.GetValue("created", 0.0).AsDouble);
    }

    public async Task<List<RoomDoc>> ListRooms(int limit)
    {
        SortDefinition<BsonDocument> sort = Builders<BsonDocument>.Sort.Descending("created");
        List<BsonDocument> docs = await rooms
            .Find(new BsonDocument())
            .Sort(sort)
            .Limit(limit)
            .ToListAsync();
        return docs.Select(d => new RoomDoc(
            d.GetValue("_id", "").AsString,
            d.GetValue("owner", "").AsString,
            d.GetValue("created", 0.0).AsDouble)).ToList();
    }

    public async Task<string> AddTelemetry(string user, string device, string text)
    {
        string id = "t_" + Convert.ToHexString(RandomNumberGenerator.GetBytes(6)).ToLowerInvariant();
        BsonDocument doc = new()
        {
            ["_id"] = id,
            ["user"] = user,
            ["device"] = device,
            ["text"] = text,
            ["created"] = NowF(),
        };
        await telemetry.InsertOneAsync(doc);
        return id;
    }

    public async Task<List<BsonDocument>> ListTelemetry(string user, int limit)
    {
        BsonDocument filter = new() { ["user"] = user };
        SortDefinition<BsonDocument> sort = Builders<BsonDocument>.Sort.Descending("_id");
        return await telemetry.Find(filter).Sort(sort).Limit(limit).ToListAsync();
    }

    public async Task Clean(int ttlSeconds)
    {
        double bound = NowF() - ttlSeconds;
        await messages.DeleteManyAsync(new BsonDocument("created", new BsonDocument("$lt", bound)));
        await rooms.DeleteManyAsync(new BsonDocument("created", new BsonDocument("$lt", bound)));
        await telemetry.DeleteManyAsync(new BsonDocument("created", new BsonDocument("$lt", bound)));
    }

    private static MsgDoc ReadMsg(BsonDocument doc)
    {
        return new MsgDoc(
            doc.GetValue("_id", "").AsString,
            doc.GetValue("room", "").AsString,
            doc.GetValue("user", "").AsString,
            doc.GetValue("text", "").AsString,
            doc.GetValue("created", 0.0).AsDouble,
            doc.GetValue("attachment", "").AsString);
    }

    public static double NowF()
    {
        return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() / 1000.0;
    }
}
