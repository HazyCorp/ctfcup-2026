using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Http;
using Npgsql;

namespace WindStation;

public sealed partial class App
{
    private async Task<IResult> PreviewTemplate(HttpContext ctx)
    {
        UserRow? user = await CurrentUser(ctx);
        if (user == null)
        {
            return Httpx.Err(401, "auth required");
        }
        JsonElement? body = await Httpx.Body(ctx);
        if (body == null)
        {
            return Httpx.Err(400, "bad json");
        }
        string template = body.Value.Str("template");
        if (template.Length < 1 || template.Length > 4096)
        {
            return Httpx.Err(422, "template from 1 to 4096 characters");
        }
        string city = user.Username;
        double temperature = 0;
        double windSpeed = 0;
        double pressure = 0;
        double humidity = 0;
        double precipitation = 0;
        try
        {
            await using NpgsqlConnection conn = await Db.OpenMain();
            await using NpgsqlCommand cmd = new(
                "SELECT city, temperature, wind_speed, pressure, humidity, precipitation FROM observations WHERE user_id = $1 ORDER BY id DESC LIMIT 1",
                conn);
            cmd.Parameters.AddWithValue(user.Id);
            await using NpgsqlDataReader reader = await cmd.ExecuteReaderAsync();
            if (await reader.ReadAsync())
            {
                city = reader.GetString(0);
                temperature = reader.GetDouble(1);
                windSpeed = reader.GetDouble(2);
                pressure = reader.GetDouble(3);
                humidity = reader.GetDouble(4);
                precipitation = reader.GetDouble(5);
            }
        }
        catch (PostgresException)
        {
            return Httpx.Err(500, "store error");
        }
        string? text = Tpl.Render(template, city, temperature, windSpeed, pressure, humidity, precipitation);
        if (text == null)
        {
            return Httpx.Err(400, "bad template");
        }
        if (Encoding.UTF8.GetByteCount(text) > 65536)
        {
            text = text[..Math.Min(text.Length, 65536)];
        }
        return Httpx.Json(new TplOut(text));
    }
}

public static class Tpl
{
    private static readonly Regex Tag = new(@"\{\{([^{}]*)\}\}");

    public static string? Render(string template, string city, double temperature, double windSpeed, double pressure, double humidity, double precipitation)
    {
        StringBuilder outText = new();
        int last = 0;
        foreach (Match m in Tag.Matches(template))
        {
            outText.Append(template[last..m.Index]);
            last = m.Index + m.Length;
            string expr = m.Groups[1].Value.Trim();
            string func = "plain";
            int space = expr.IndexOf(' ');
            if (space > 0)
            {
                func = expr[..space];
                expr = expr[(space + 1)..].Trim();
            }
            string value = Field(expr, city, temperature, windSpeed, pressure, humidity, precipitation);
            if (value == "")
            {
                return null;
            }
            switch (func)
            {
                case "plain":
                    outText.Append(value);
                    break;
                case "upper":
                    outText.Append(value.ToUpperInvariant());
                    break;
                case "lower":
                    outText.Append(value.ToLowerInvariant());
                    break;
                case "round":
                    outText.Append(Round(value));
                    break;
                default:
                    return null;
            }
        }
        outText.Append(template[last..]);
        return outText.ToString();
    }

    private static string Field(string name, string city, double temperature, double windSpeed, double pressure, double humidity, double precipitation)
    {
        return name switch
        {
            ".City" => city,
            ".Temperature" => temperature.ToString(CultureInfo.InvariantCulture),
            ".WindSpeed" => windSpeed.ToString(CultureInfo.InvariantCulture),
            ".Pressure" => pressure.ToString(CultureInfo.InvariantCulture),
            ".Humidity" => humidity.ToString(CultureInfo.InvariantCulture),
            ".Precipitation" => precipitation.ToString(CultureInfo.InvariantCulture),
            _ => "",
        };
    }

    private static string Round(string value)
    {
        if (double.TryParse(value, NumberStyles.Float, CultureInfo.InvariantCulture, out double d))
        {
            return Math.Round(d).ToString(CultureInfo.InvariantCulture);
        }
        return value;
    }
}
