using Microsoft.EntityFrameworkCore;
using Npgsql;
using TutorSync.Server.Database;

namespace TutorSync.Server.Tests;

/// <summary>
/// A check that needs PostgreSQL. Where there is none, such as on a personal computer, it is
/// skipped. On GitHub it always runs: without a database it fails there, so nobody can miss it.
/// </summary>
public sealed class DatabaseFactAttribute : FactAttribute
{
    public DatabaseFactAttribute()
    {
        if (TestDatabase.Server is null && Environment.GetEnvironmentVariable("GITHUB_ACTIONS") is null)
        {
            Skip = "Needs PostgreSQL 18. GitHub runs this check after every upload.";
        }
    }
}

/// <summary>A temporary database with the real tables and made-up data, for the checks only.</summary>
public sealed class TestDatabase : IAsyncLifetime
{
    /// <summary>Where PostgreSQL runs, for example "Host=localhost;Username=postgres".</summary>
    internal static readonly string? Server = Environment.GetEnvironmentVariable("TUTORSYNC_TEST_DATABASE");

    // A new name every time, so the checks can never touch a database that already exists.
    public string Address { get; } = $"{Server};Database=tutorsync_checks_{Guid.NewGuid():N}";

    public async Task InitializeAsync()
    {
        if (Server is null) return;
        await using var db = Open();
        await db.Database.EnsureCreatedAsync();
    }

    public async Task DisposeAsync()
    {
        if (Server is null) return;
        await using var db = Open();
        await db.Database.EnsureDeletedAsync();
    }

    /// <summary>Opens the database the way the server does. With a time, the server's clock stands still at that moment.</summary>
    public TutorSyncDatabase Open(DateTimeOffset? now = null) => new(
        new DbContextOptionsBuilder<TutorSyncDatabase>().UseNpgsql(Address).Options,
        now is null ? TimeProvider.System : new StoppedClock(now.Value));

    private sealed class StoppedClock(DateTimeOffset now) : TimeProvider
    {
        public override DateTimeOffset GetUtcNow() => now;
    }

    /// <summary>
    /// Tries one change directly in the database, past the server, and undoes it again.
    /// Returns PostgreSQL's reason if it refuses, or null if it accepts.
    /// </summary>
    public async Task<PostgresException?> Attempt(string sql, params object[] values)
    {
        await using var connection = new NpgsqlConnection(Address);
        await connection.OpenAsync();
        await using var undone = await connection.BeginTransactionAsync();
        await using var command = new NpgsqlCommand(sql, connection, undone);
        foreach (var value in values) command.Parameters.Add(new NpgsqlParameter { Value = value });
        try
        {
            Assert.True(await command.ExecuteNonQueryAsync() > 0, $"This changed nothing, so it proves nothing: {sql}");
            return null;
        }
        catch (PostgresException refusal)
        {
            return refusal;
        }
    }

    /// <summary>
    /// Tries to delete a record. Each time the database refuses, it notes which table stood in the
    /// way, takes that link away and tries again. Everything is undone at the end.
    /// </summary>
    public async Task<string[]> WhatStopsDeleting(string table, Guid id)
    {
        await using var connection = new NpgsqlConnection(Address);
        await connection.OpenAsync();
        await using var undone = await connection.BeginTransactionAsync();
        var inTheWay = new SortedSet<string>();
        while (true)
        {
            await undone.SaveAsync("before");
            await using var delete = new NpgsqlCommand($"DELETE FROM {table} WHERE id = $1", connection, undone);
            delete.Parameters.Add(new NpgsqlParameter { Value = id });
            try
            {
                Assert.Equal(1, await delete.ExecuteNonQueryAsync());
                return [.. inTheWay];
            }
            catch (PostgresException refusal) when (refusal.SqlState == PostgresErrorCodes.ForeignKeyViolation)
            {
                await undone.RollbackAsync("before");
                inTheWay.Add(refusal.TableName!);
                await using var unlink = new NpgsqlCommand($"ALTER TABLE {refusal.TableName} DROP CONSTRAINT \"{refusal.ConstraintName}\"", connection, undone);
                await unlink.ExecuteNonQueryAsync();
            }
        }
    }

    /// <summary>The first column of every row that a question to the database returns.</summary>
    public async Task<List<T>> Ask<T>(string sql, params object[] values)
    {
        await using var connection = new NpgsqlConnection(Address);
        await connection.OpenAsync();
        await using var command = new NpgsqlCommand(sql, connection);
        foreach (var value in values) command.Parameters.Add(new NpgsqlParameter { Value = value });
        await using var rows = await command.ExecuteReaderAsync();
        var answers = new List<T>();
        while (await rows.ReadAsync()) answers.Add(rows.GetFieldValue<T>(0));
        return answers;
    }

    /// <summary>Waits until this many changes are held up by another change that is not finished yet.</summary>
    public async Task UntilWaiting(int changes)
    {
        const string waiting = "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'";
        for (var tries = 0; (await Ask<long>(waiting)).Single() < changes; tries++)
        {
            Assert.True(tries < 500, "The changes did not meet.");
            await Task.Delay(20);
        }
    }
}

/// <summary>All checks of the tables share one temporary database, and each makes its own workspaces in it.</summary>
[CollectionDefinition(Name)]
public sealed class DatabaseChecks : ICollectionFixture<TestDatabase>
{
    public const string Name = "Database";
}
