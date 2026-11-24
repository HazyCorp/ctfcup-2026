using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private static readonly Regex UploadId = new("^[a-z0-9_]{1,64}$");
    private const long UploadMax = 2097152;

    private async Task<IResult> UploadFile(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        if (Storage == null)
        {
            return Httpx.Err(503, "storage unavailable");
        }
        IFormCollection form;
        try
        {
            form = await ctx.Request.ReadFormAsync();
        }
        catch (Exception)
        {
            return Httpx.Err(400, "bad form");
        }
        IFormFile? file = form.Files["file"];
        if (file == null)
        {
            return Httpx.Err(400, "file required");
        }
        if (file.Length < 1 || file.Length > UploadMax)
        {
            return Httpx.Err(413, "bad file");
        }
        byte[] data;
        using (MemoryStream buffer = new())
        {
            await file.CopyToAsync(buffer);
            data = buffer.ToArray();
        }
        string id = Sec.Id("up");
        string contentType = string.IsNullOrEmpty(file.ContentType) ? "application/octet-stream" : file.ContentType;
        if (!await Storage.Put(id, contentType, data))
        {
            return Httpx.Err(503, "storage unavailable");
        }
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "INSERT INTO uploads (id, user_id, name, content_type, created) VALUES ($1, $2, $3, $4, $5)",
                conn);
            cmd.Parameters.AddWithValue(id);
            cmd.Parameters.AddWithValue(user.Id);
            cmd.Parameters.AddWithValue(file.FileName);
            cmd.Parameters.AddWithValue(contentType);
            cmd.Parameters.AddWithValue(Httpx.NowF());
            await cmd.ExecuteNonQueryAsync();
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new UploadOut(id, "/api/uploads?id=" + id));
    }

    private async Task<IResult> DownloadFile(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string id = ctx.Request.Query["id"].ToString();
        if (!UploadId.IsMatch(id))
        {
            return Httpx.Err(404, "not found");
        }
        if (Storage == null)
        {
            return Httpx.Err(503, "storage unavailable");
        }
        long ownerId = 0;
        string contentType = "application/octet-stream";
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new("SELECT user_id, content_type FROM uploads WHERE id = $1", conn);
            cmd.Parameters.AddWithValue(id);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            if (!await reader.ReadAsync())
            {
                return Httpx.Err(404, "not found");
            }
            ownerId = reader.GetInt64(0);
            contentType = reader.GetString(1);
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        if (ownerId != user.Id && !user.IsAdmin)
        {
            return Httpx.Err(403, "forbidden");
        }
        byte[]? data = await Storage.Get(id);
        if (data == null)
        {
            return Httpx.Err(404, "not found");
        }
        return Results.Bytes(data, contentType);
    }
}
