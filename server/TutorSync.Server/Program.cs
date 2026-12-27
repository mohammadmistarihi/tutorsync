using System.Text.Json;
using System.Text.Json.Serialization;
using Microsoft.EntityFrameworkCore;
using TutorSync.Server;
using TutorSync.Server.Database;

// Starts the server and connects its parts. So far it knows sign-in, workspaces and invite codes.
// The rest of step 2 follows: docs/conversion-plan.md.

var builder = WebApplication.CreateBuilder(args);

// appsettings.json holds only settings that are not secret. A database password never goes in
// there: a real server gets it from the environment variable ConnectionStrings__TutorSync.
builder.Services.AddDbContext<TutorSyncDatabase>(options => options.UseNpgsql(builder.Configuration.GetConnectionString("TutorSync")));
builder.Services.AddSingleton(TimeProvider.System);
builder.Services.AddGoogleSignIn(builder.Configuration);
builder.Services.AddValidation(); // Enforces the limits written next to each field that an app sends.
builder.Services.ConfigureHttpJsonOptions(options =>
{
    options.SerializerOptions.Converters.Add(new JsonStringEnumConverter(new DatabaseWords(), allowIntegerValues: false));
    // Refuses a request where a value is missing or empty (null), instead of guessing it.
    options.SerializerOptions.RespectNullableAnnotations = true;
    options.SerializerOptions.RespectRequiredConstructorParameters = true;
});

var server = builder.Build();

// Every request passes these, in this order.
server.UseAuthentication(); // Who is asking?
server.UseAuthorization(); // Nobody gets further without signing in.
server.Use(async (http, next) =>
{
    try
    {
        await next(http);
    }
    catch (DbUpdateConcurrencyException)
    {
        // Nothing was saved.
        await Results.Problem("Someone else changed this at the same moment. Please try again.", statusCode: StatusCodes.Status409Conflict).ExecuteAsync(http);
    }
});
server.UseSeatCheck(); // Which seat do they hold in this workspace?

server.MapWorkspaceRequests();
server.Run();

/// <summary>Sends and receives a choice as the word that the database stores, such as "teacher_student".</summary>
internal sealed class DatabaseWords : JsonNamingPolicy
{
    public override string ConvertName(string name) => Words.ToDatabase(name);
}
