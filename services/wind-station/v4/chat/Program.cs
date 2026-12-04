using System.Security.Cryptography;
using System.Text;
using Microsoft.Extensions.DependencyInjection;
using MongoDB.Driver;
using WindStation.Chat;

Conf conf = Conf.Load();
MongoStore store = await MongoStore.ConnectAsync(conf.MongoUri);
Cache cache = new(conf);
Service service = new(store, cache);

WebApplicationBuilder builder = WebApplication.CreateBuilder(args);
builder.Logging.ClearProviders();
WebApplication app = builder.Build();
app.UseWebSockets();

app.Use(async (ctx, next) =>
{
    if (ctx.Request.Path.StartsWithSegments("/internal"))
    {
        string header = ctx.Request.Headers["x-wind-internal"].ToString();
        byte[] got = Encoding.UTF8.GetBytes(header);
        byte[] want = Encoding.UTF8.GetBytes(conf.InternalSecret);
        if (want.Length == 0 || got.Length != want.Length || !CryptographicOperations.FixedTimeEquals(got, want))
        {
            ctx.Response.StatusCode = StatusCodes.Status403Forbidden;
            await ctx.Response.WriteAsync("{\"error\":\"internal only\"}");
            return;
        }
    }
    await next();
});

app.MapMethods("/health", ["GET"], new Func<Task<IResult>>(async () =>
{
    try
    {
        await store.PingAsync();
        return Results.Text("ok");
    }
    catch (Exception e) when (e is MongoException or OperationCanceledException)
    {
        return Results.Text("store down", statusCode: StatusCodes.Status503ServiceUnavailable);
    }
}));
app.MapMethods("/api/chat/ws", ["GET"], new Func<HttpContext, Task>(ctx => Ws.Handler(ctx, service, conf)));
app.MapMethods("/internal/chat/message", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.Message(ctx, service)));
app.MapMethods("/internal/chat/messages", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.Messages(ctx, service)));
app.MapMethods("/internal/chat/room", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.Room(ctx, service)));
app.MapMethods("/internal/chat/rooms", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.Rooms(ctx, service)));
app.MapMethods("/internal/chat/search", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.Search(ctx, service)));
app.MapMethods("/internal/telemetry", ["POST"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.TelemetryAdd(ctx, service)));
app.MapMethods("/internal/telemetry", ["GET"], new Func<HttpContext, Task<IResult>>(ctx => Handlers.TelemetryList(ctx, service)));

_ = Task.Run(async () =>
{
    while (true)
    {
        try
        {
            await store.Clean(conf.Ttl);
        }
        catch (Exception)
        {
        }
        await Task.Delay(60000);
    }
});

app.Run();
