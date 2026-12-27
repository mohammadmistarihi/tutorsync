using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json.Nodes;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.AspNetCore.Routing;
using Microsoft.AspNetCore.TestHost;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.IdentityModel.JsonWebTokens;
using Microsoft.IdentityModel.Protocols.OpenIdConnect;
using Microsoft.IdentityModel.Tokens;

namespace TutorSync.Server.Tests;

/// <summary>
/// The real server, running inside the checks, with a temporary database. Only Google is
/// replaced: made-up people get proofs signed with a key that is made for this run, and the
/// server checks those the same way as Google's.
/// </summary>
public sealed class TestServer : IAsyncLifetime
{
    public const string Project = "made-up-project";

    /// <summary>Takes the place of Google's key.</summary>
    public static readonly RsaSecurityKey Key = new(RSA.Create(2048)) { KeyId = "key-1" };

    private WebApplicationFactory<Program>? server;

    public TestDatabase Database { get; } = new();

    public async Task InitializeAsync()
    {
        await Database.InitializeAsync();
        if (TestDatabase.Server is null) return;
        server = new WebApplicationFactory<Program>().WithWebHostBuilder(host => host
            .UseEnvironment("Production") // Refuses the way it will in real use, without technical details.
            .UseSetting("Firebase:ProjectId", Project)
            .UseSetting("ConnectionStrings:TutorSync", Database.Address)
            .ConfigureTestServices(services => services.Configure<JwtBearerOptions>(
                JwtBearerDefaults.AuthenticationScheme,
                options => options.Configuration = new OpenIdConnectConfiguration { SigningKeys = { Key } })));
    }

    public async Task DisposeAsync()
    {
        if (server is not null) await server.DisposeAsync();
        await Database.DisposeAsync();
    }

    /// <summary>Every request the server knows, such as "GET /api/workspaces". Later parts are included by themselves.</summary>
    public string[] Requests =>
    [
        .. from request in server!.Services.GetRequiredService<EndpointDataSource>().Endpoints.OfType<RouteEndpoint>()
           from method in request.Metadata.GetRequiredMetadata<IHttpMethodMetadata>().HttpMethods
           select $"{method} {request.RoutePattern.RawText!.TrimEnd('/').Replace("{workspaceId:guid}", "{id}")}"
    ];

    /// <summary>A new made-up person who has signed in.</summary>
    public TestPerson SignIn(string? name)
    {
        var uid = $"uid-{Guid.NewGuid():N}";
        return new(WithProof(Proof(uid, name)), uid, name);
    }

    /// <summary>An app that sends this proof with every request, or none.</summary>
    public HttpClient WithProof(string? proof)
    {
        var app = server!.CreateClient();
        if (proof is not null) app.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", proof);
        return app;
    }

    /// <summary>A proof with the same fields as Google's. A check can change it to make a wrong one.</summary>
    public static string Proof(string? uid, string? name = "Someone", Action<SecurityTokenDescriptor>? change = null)
    {
        var now = DateTime.UtcNow;
        var proof = new SecurityTokenDescriptor
        {
            Issuer = $"https://securetoken.google.com/{Project}",
            Audience = Project,
            IssuedAt = now,
            Expires = now.AddHours(1),
            SigningCredentials = new(Key, SecurityAlgorithms.RsaSha256),
            Claims = new Dictionary<string, object>
            {
                ["auth_time"] = EpochTime.GetIntDate(now),
                ["email"] = $"{uid}@example.com",
                ["email_verified"] = true,
                ["firebase"] = new Dictionary<string, object> { ["sign_in_provider"] = "google.com" }
            }
        };
        if (uid is not null) proof.Claims["sub"] = proof.Claims["user_id"] = uid;
        if (name is not null) proof.Claims["name"] = name;
        change?.Invoke(proof);
        return new JsonWebTokenHandler { SetDefaultTimesOnTokenCreation = false }.CreateToken(proof);
    }

    /// <summary>A workspace where all three seats are taken, made the way people make it.</summary>
    public async Task<FullWorkspace> FullWorkspace()
    {
        TestPerson teacher = SignIn("Khaled"), student = SignIn("Sara"), supervisor = SignIn("Huda");
        var workspace = await teacher.Create();
        await student.Join(workspace.Code("student"));
        await supervisor.Join(workspace.Code("supervisor"));
        return new(teacher, student, supervisor, workspace.Address());
    }
}

public sealed record FullWorkspace(TestPerson Teacher, TestPerson Student, TestPerson Supervisor, string Address);

/// <summary>What the server answered.</summary>
public sealed record Answer(int Status, string Text)
{
    public JsonNode Json => JsonNode.Parse(Text)!;

    /// <summary>The reason it gives when it refuses.</summary>
    public string? Why => (string?)Json["detail"];
}

/// <summary>A made-up person, who sends requests the way the website or the phone app does.</summary>
public sealed class TestPerson(HttpClient app, string uid, string? name)
{
    public string Uid => uid;
    public string? Name => name;

    public async Task<Answer> Send(string method, string address, object? body = null)
    {
        using var request = new HttpRequestMessage(new HttpMethod(method), address);
        if (body is not null) request.Content = JsonContent.Create(body);
        using var response = await app.SendAsync(request);
        return new((int)response.StatusCode, await response.Content.ReadAsStringAsync());
    }

    /// <summary>Sends a request that must work, and returns what comes back.</summary>
    public async Task<JsonNode> Ask(string method, string address, object? body = null)
    {
        var answer = await Send(method, address, body);
        Assert.True(answer.Status is 200 or 201, $"{method} {address} was answered with {answer.Status} {answer.Text}");
        return answer.Json;
    }

    public Task<JsonNode> Create(string mode = "teacher_student", string title = "Physics") =>
        Ask("POST", "/api/workspaces", new { title, mode });

    public Task<JsonNode> Join(string code) => Ask("POST", "/api/workspaces/join", new { code });

    public Task<Answer> TryToJoin(string? code) => Send("POST", "/api/workspaces/join", new { code });
}

/// <summary>Short ways to read a workspace that the server sent.</summary>
public static class Reading
{
    public static string Address(this JsonNode workspace) => $"/api/workspaces/{(string?)workspace["id"]}";

    public static Guid Id(this JsonNode workspace) => Guid.Parse((string)workspace["id"]!);

    public static string Code(this JsonNode workspace, string role) =>
        (string)workspace["codes"]!.AsArray().Single(code => (string?)code!["role"] == role)!["code"]!;

    public static string[] CodeRoles(this JsonNode workspace) => workspace.Words("codes", "role");

    public static string[] MySeats(this JsonNode workspace) => [.. workspace["mySeats"]!.AsArray().Select(seat => (string)seat!)];

    public static string[] Words(this JsonNode workspace, string list, string field) =>
        [.. workspace[list]!.AsArray().Select(entry => (string)entry![field]!)];
}

/// <summary>These checks share one running server, and each makes its own people and workspaces.</summary>
[CollectionDefinition(Name)]
public sealed class ServerChecks : ICollectionFixture<TestServer>
{
    public const string Name = "Server";
}
