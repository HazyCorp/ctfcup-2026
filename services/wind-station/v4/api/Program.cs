using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http.Features;
using WindStation;

Conf conf = Conf.Load();
await Setup.Run(conf);

Db db = new(conf);
S3? storage = await S3.TryCreateAsync(conf);
ChatClient chatClient = new(conf);
App app = new(conf, db, storage, chatClient);

WebApplicationBuilder builder = WebApplication.CreateBuilder(args);
builder.Logging.ClearProviders();
builder.Services.Configure<FormOptions>(options =>
{
    options.MultipartBodyLengthLimit = 2162688;
});
WebApplication web = builder.Build();

app.Map(web);
_ = Task.Run(() => Clean.Loop(app));

web.Run();
