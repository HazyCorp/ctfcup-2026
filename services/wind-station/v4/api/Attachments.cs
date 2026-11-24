using System.Text;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Http;

namespace WindStation;

public sealed partial class App
{
    private static readonly Regex AttachName = new("^[A-Za-z0-9._-]{1,200}$");
    private static readonly Regex ExtName = new("^[a-z0-9]{1,7}$");
    private const long AttachMax = 2097152;

    private async Task<IResult> AttachmentUpload(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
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
        if (file.Length < 1 || file.Length > AttachMax)
        {
            return Httpx.Err(413, "bad file");
        }
        string kind = form["kind"];
        bool archive = kind == "archive";
        byte[] data;
        using (MemoryStream buffer = new())
        {
            await file.CopyToAsync(buffer);
            data = buffer.ToArray();
        }
        string ext = ExtensionOf(file.FileName);
        string prefix = archive ? "f_" : "a_";
        string name = prefix + Sec.Hex(6) + ext;
        string dir = Path.Combine(Conf.AttachmentsDir, archive ? "archive" : "outbox");
        string path = Path.Combine(dir, name);
        string? receipt = null;
        byte[] stored = data;
        if (archive)
        {
            receipt = Sec.Hex(16);
            stored = Encoding.UTF8.GetBytes(receipt + "\n").Concat(data).ToArray();
        }
        try
        {
            Directory.CreateDirectory(dir);
            PruneAttachments();
            await File.WriteAllBytesAsync(path, stored);
        }
        catch (Exception)
        {
            return Httpx.Err(500, "store error");
        }
        return Httpx.Json(new AttachOut(name, archive ? "archive" : "outbox", data.Length, receipt, user.Username));
    }

    private async Task<IResult> AttachmentGet(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string name = ctx.Request.Query["name"].ToString();
        if (!AttachName.IsMatch(name))
        {
            return Httpx.Err(400, "bad name");
        }
        string path = Path.Combine(Conf.AttachmentsDir, "outbox", Path.GetFileName(name));
        if (!path.StartsWith(Path.Combine(Conf.AttachmentsDir, "outbox"), StringComparison.Ordinal)
            || !File.Exists(path) || new FileInfo(path).Length > AttachMax * 4)
        {
            return Httpx.Err(404, "attachment not found");
        }
        byte[] data;
        try
        {
            data = await File.ReadAllBytesAsync(path);
        }
        catch (Exception)
        {
            return Httpx.Err(404, "attachment not found");
        }
        return Results.Bytes(data, "application/octet-stream");
    }

    private async Task<IResult> AttachmentReceipt(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        string name = ctx.Request.Query["name"].ToString();
        string receipt = ctx.Request.Query["receipt"].ToString();
        if (!AttachName.IsMatch(name) || receipt.Length < 8)
        {
            return Httpx.Err(400, "bad request");
        }
        string path = Path.Combine(Conf.AttachmentsDir, "archive", Path.GetFileName(name));
        if (!path.StartsWith(Path.Combine(Conf.AttachmentsDir, "archive"), StringComparison.Ordinal))
        {
            return Httpx.Err(404, "archive entry not found");
        }
        byte[] stored;
        try
        {
            stored = await File.ReadAllBytesAsync(path);
        }
        catch (Exception)
        {
            return Httpx.Err(404, "archive entry not found");
        }
        int nl = Array.IndexOf(stored, (byte)'\n');
        if (nl < 0)
        {
            return Httpx.Err(403, "bad receipt");
        }
        string head = Encoding.UTF8.GetString(stored, 0, nl);
        if (!Sec.Equal(head, receipt))
        {
            return Httpx.Err(403, "bad receipt");
        }
        byte[] rest = stored[(nl + 1)..];
        return Results.Bytes(rest, "application/octet-stream");
    }

    private static string ExtensionOf(string original)
    {
        string ext = Path.GetExtension(original).ToLowerInvariant().TrimStart('.');
        if (ext.Length >= 1 && ext.Length <= 7 && ExtName.IsMatch(ext))
        {
            return "." + ext;
        }
        return "";
    }

    private void PruneAttachments()
    {
        try
        {
            DateTime bound = DateTime.UtcNow.AddSeconds(-Conf.Ttl);
            foreach (string sub in new[] { "outbox", "archive" })
            {
                string dir = Path.Combine(Conf.AttachmentsDir, sub);
                if (!Directory.Exists(dir))
                {
                    continue;
                }
                foreach (string path in Directory.EnumerateFiles(dir))
                {
                    try
                    {
                        if (File.GetLastWriteTimeUtc(path) < bound)
                        {
                            File.Delete(path);
                        }
                    }
                    catch (IOException)
                    {
                    }
                }
            }
        }
        catch (Exception)
        {
        }
    }
}
