using Npgsql;

namespace WindStation;

public sealed class Db
{
    public NpgsqlDataSource Main { get; }
    public NpgsqlDataSource Tickets { get; }
    public NpgsqlDataSource Pay { get; }
    public NpgsqlDataSource Logs { get; }

    public Db(Conf conf)
    {
        Main = CreateSource(conf.Dsn);
        Tickets = CreateSource(conf.TicketsDsn);
        Pay = CreateSource(conf.PayDsn);
        Logs = CreateSource(conf.LogsDsn);
    }

    private static NpgsqlDataSource CreateSource(string dsn)
    {
        NpgsqlConnectionStringBuilder csb = new(dsn);
        csb.MaxPoolSize = 8;
        return NpgsqlDataSource.Create(csb);
    }

    public async Task<NpgsqlConnection> OpenMain()
    {
        return await OpenTried(Main);
    }

    public async Task<NpgsqlConnection> OpenTickets()
    {
        return await OpenTried(Tickets);
    }

    public async Task<NpgsqlConnection> OpenPay()
    {
        return await OpenTried(Pay);
    }

    public async Task<NpgsqlConnection> OpenLogs()
    {
        return await OpenTried(Logs);
    }

    private static async Task<NpgsqlConnection> OpenTried(NpgsqlDataSource source)
    {
        Exception? last = null;
        for (int i = 0; i < 60; i++)
        {
            try
            {
                return await source.OpenConnectionAsync();
            }
            catch (Exception e)
            {
                last = e;
                await Task.Delay(2000);
            }
        }
        throw last ?? new InvalidOperationException("db unreachable");
    }
}
