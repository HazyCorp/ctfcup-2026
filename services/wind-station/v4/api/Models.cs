using System.Text.Json.Serialization;

namespace WindStation;

public sealed record UserRow(
    [property: JsonIgnore] long Id,
    [property: JsonIgnore] string Username,
    [property: JsonIgnore] string PassHash,
    [property: JsonIgnore] string Salt,
    [property: JsonIgnore] string Context,
    [property: JsonIgnore] bool IsAdmin,
    [property: JsonIgnore] double Created,
    [property: JsonIgnore] long Balance);

public sealed record TokenOut(string Token, [property: JsonPropertyName("is_admin")] bool IsAdmin);

public sealed record VerifyOut(string Username, [property: JsonPropertyName("is_admin")] bool IsAdmin);

public sealed record ErrorOut(string Error);

public sealed record OkOut(bool Ok);

public sealed record ContextOut(
    string Username,
    string Context,
    [property: JsonPropertyName("is_admin")] bool IsAdmin,
    long Balance);

public sealed record ObserverOut(
    long Id,
    string Username,
    string Context,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? City,
    long Observations,
    double Created);

public sealed record ObsOut(
    long Id,
    string City,
    double Temperature,
    [property: JsonPropertyName("wind_speed")] double WindSpeed,
    double Pressure,
    double Humidity,
    double Precipitation,
    double Created,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Username = null);

public sealed record ReplyOut(long Id, string Text, double Created);

public sealed record TicketOut(
    long Id,
    string Text,
    double Created,
    List<ReplyOut> Replies,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Username = null);

public sealed record MsgDoc(
    string Id,
    string Room,
    string User,
    string Text,
    double Created,
    string Attachment);

public sealed record RoomDoc(string Id, string User, double Created);

public sealed record RoomMsgsOut(string Room, List<MsgDoc> Messages);

public sealed record RoomsOut(List<RoomDoc> Rooms);

public sealed record TelemetryDoc(
    string Id,
    string Device,
    string Text,
    double Created);

public sealed record TelemetryOut(List<TelemetryDoc> Items);

public sealed record SendOut(bool Ok, string Id);

public sealed record BalanceOut(long Balance);

public sealed record TxOut(long Id, string Kind, long Amount, string Note, double Created);

public sealed record HistoryOut(List<TxOut> Transactions);

public sealed record UploadOut(string Id, string Url);

public sealed record AttachOut(
    string Name,
    string Kind,
    long Size,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Receipt,
    string Owner);

public sealed record PreviewOut(string Html);

public sealed record TplOut(string Text);

public sealed record LoginOut(
    long Id,
    [property: JsonPropertyName("user_id")]
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] long? UserId,
    string Username,
    bool Success,
    string Ip,
    [property: JsonPropertyName("user_agent")] string UserAgent,
    double Created);

public sealed record StatusOut(string Status);
