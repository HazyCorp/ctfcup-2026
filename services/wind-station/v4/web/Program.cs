using Yarp.ReverseProxy.Configuration;

static string Normalize(string url)
{
    if (url.StartsWith("ws://", StringComparison.Ordinal))
    {
        return "http://" + url["ws://".Length..];
    }
    if (url.StartsWith("wss://", StringComparison.Ordinal))
    {
        return "https://" + url["wss://".Length..];
    }
    return url;
}

string apiUrl = Normalize(Environment.GetEnvironmentVariable("WS_API_URL") ?? "http://wind-station-api:8080");
string chatUrl = Normalize(Environment.GetEnvironmentVariable("WS_CHAT_WS_URL") ?? "http://wind-station-chat:8080");

List<RouteConfig> routes =
[
    new RouteConfig
    {
        RouteId = "chat-ws",
        ClusterId = "chat",
        Match = new RouteMatch { Path = "/api/chat/ws" },
    },
    new RouteConfig
    {
        RouteId = "api-all",
        ClusterId = "api",
        Match = new RouteMatch { Path = "/api/{**catch-all}" },
    },
    new RouteConfig
    {
        RouteId = "api-health",
        ClusterId = "api",
        Match = new RouteMatch { Path = "/health" },
    },
];

List<ClusterConfig> clusters =
[
    new ClusterConfig
    {
        ClusterId = "api",
        Destinations = new Dictionary<string, DestinationConfig>
        {
            ["default"] = new DestinationConfig { Address = apiUrl },
        },
    },
    new ClusterConfig
    {
        ClusterId = "chat",
        Destinations = new Dictionary<string, DestinationConfig>
        {
            ["default"] = new DestinationConfig { Address = chatUrl },
        },
    },
];

WebApplicationBuilder builder = WebApplication.CreateBuilder(args);
builder.Logging.ClearProviders();
builder.Services.AddRazorPages();
builder.Services.AddHttpClient();
builder.Services.AddReverseProxy().LoadFromMemory(routes, clusters);

WebApplication app = builder.Build();
app.UseStaticFiles();
app.UseWebSockets();
app.MapReverseProxy();
app.MapRazorPages();
app.Run();
