using System.Text;
using System.Text.RegularExpressions;

namespace WindStation;

public static class Markdown
{
    private static readonly Regex Inline = new(
        "`([^`]+)`|\\*\\*([^*]+)\\*\\*|_([^_]+)_|\\[([^\\]]*)\\]\\(([^\\s)]*)\\)");

    public static string Render(string src, string ownContext)
    {
        string[] blocks = src.Replace("\r\n", "\n").Split("\n\n");
        StringBuilder html = new();
        foreach (string block in blocks)
        {
            if (block.Trim().Length == 0)
            {
                continue;
            }
            html.Append("<p>");
            html.Append(InlineRender(block, ownContext));
            html.Append("</p>");
        }
        return html.ToString();
    }

    private static string InlineRender(string text, string ownContext)
    {
        StringBuilder outText = new();
        int last = 0;
        foreach (Match m in Inline.Matches(text))
        {
            outText.Append(Escape(text[last..m.Index]));
            last = m.Index + m.Length;
            if (m.Groups[1].Success)
            {
                outText.Append("<code>").Append(Escape(m.Groups[1].Value)).Append("</code>");
            }
            else if (m.Groups[2].Success)
            {
                outText.Append("<strong>").Append(Escape(m.Groups[2].Value)).Append("</strong>");
            }
            else if (m.Groups[3].Success)
            {
                outText.Append("<em>").Append(Escape(m.Groups[3].Value)).Append("</em>");
            }
            else
            {
                string label = m.Groups[4].Value;
                string url = m.Groups[5].Value;
                string? href = ResolveHref(url, ownContext);
                if (href == null)
                {
                    outText.Append(Escape(m.Value));
                }
                else
                {
                    outText.Append("<a href=\"").Append(Escape(href)).Append("\">")
                        .Append(Escape(label)).Append("</a>");
                }
            }
        }
        outText.Append(Escape(text[last..]));
        return outText.ToString().Replace("\n", "<br>\n");
    }

    private static string? ResolveHref(string url, string ownContext)
    {
        if (url.StartsWith("http://", StringComparison.Ordinal) || url.StartsWith("https://", StringComparison.Ordinal))
        {
            return url;
        }
        if (url.StartsWith("windstation://", StringComparison.OrdinalIgnoreCase))
        {
            string rest = url["windstation://".Length..];
            if (rest.Length == 0 || rest == "self" || rest == "self/")
            {
                return ownContext;
            }
            return url;
        }
        return null;
    }

    private static string Escape(string text)
    {
        return text.Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");
    }
}
