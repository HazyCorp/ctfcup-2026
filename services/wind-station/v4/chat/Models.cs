namespace WindStation.Chat;

public sealed record MsgDoc(
    string Id,
    string Room,
    string User,
    string Text,
    double Created,
    string Attachment);

public sealed record RoomDoc(
    string Id,
    string User,
    double Created);

public sealed record TelemetryDoc(
    string Id,
    string Device,
    string Text,
    double Created);
