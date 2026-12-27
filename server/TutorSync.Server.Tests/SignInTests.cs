using System.Net;
using System.Text;
using System.Text.Json.Nodes;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Options;
using Microsoft.IdentityModel.Tokens;
using System.Security.Cryptography;

namespace TutorSync.Server.Tests;

/// <summary>
/// Checks for signing in. The comments that start with "Today" name the test in firestore.test.js
/// that a check takes over.
/// </summary>
[Collection(ServerChecks.Name)]
public class SignInTests(TestServer server)
{
    // Today: "Unauthenticated users cannot read or write tutoring_assignments"
    [DatabaseFact(DisplayName = "Without signing in nobody gets an answer, whatever they ask for")]
    public async Task SigningInIsNeeded()
    {
        Assert.Contains("GET /api/workspaces", server.Requests);
        var app = server.WithProof(null);
        var before = await server.Database.Ask<long>("SELECT count(*) FROM workspaces");

        foreach (var known in server.Requests.Append("GET /api/something-else").Append("GET /"))
        {
            var (method, address) = (known.Split(' ')[0], known.Split(' ')[1].Replace("{id}", Guid.NewGuid().ToString()));
            using var request = new HttpRequestMessage(new HttpMethod(method), address);
            using var response = await app.SendAsync(request);
            Assert.True(response.StatusCode == HttpStatusCode.Unauthorized, $"{known} was answered with {response.StatusCode}");
            Assert.Empty(await response.Content.ReadAsStringAsync());
        }
        Assert.Equal(before, await server.Database.Ask<long>("SELECT count(*) FROM workspaces"));
    }

    [DatabaseFact(DisplayName = "A proof that Google did not sign is refused")]
    public async Task ForgedProofs()
    {
        var genuine = TestServer.Proof("uid-of-someone");
        Assert.Equal(HttpStatusCode.OK, await Try(genuine));

        var parts = genuine.Split('.');
        var changed = JsonNode.Parse(Base64UrlEncoder.Decode(parts[1]))!;
        changed["sub"] = "uid-of-someone-else";
        var publicKey = Encoding.UTF8.GetBytes(TestServer.Key.Rsa.ExportSubjectPublicKeyInfoPem());

        await AllRefused(new()
        {
            ["signed with someone else's key"] = TestServer.Proof("uid-of-someone", change: p => p.SigningCredentials = new(NewKey("key-2"), SecurityAlgorithms.RsaSha256)),
            ["signed with someone else's key that has the same name"] = TestServer.Proof("uid-of-someone", change: p => p.SigningCredentials = new(NewKey("key-1"), SecurityAlgorithms.RsaSha256)),
            ["signed in another way, with Google's public key as the password"] = TestServer.Proof("uid-of-someone", change: p => p.SigningCredentials = new(new SymmetricSecurityKey(publicKey) { KeyId = "key-1" }, SecurityAlgorithms.HmacSha256)),
            ["signed with the right key in a way Google does not use"] = TestServer.Proof("uid-of-someone", change: p => p.SigningCredentials = new(TestServer.Key, SecurityAlgorithms.RsaSha512)),
            ["changed after it was signed"] = $"{parts[0]}.{Base64UrlEncoder.Encode(changed.ToJsonString())}.{parts[2]}",
            ["not signed"] = $"{Base64UrlEncoder.Encode("""{"alg":"none","typ":"JWT"}""")}.{parts[1]}.",
            ["the signature is missing"] = $"{parts[0]}.{parts[1]}.",
            ["only a user ID"] = "uid-of-someone",
        });
    }

    [DatabaseFact(DisplayName = "A proof that was made for another app is refused")]
    public async Task ProofsForAnotherApp() => await AllRefused(new()
    {
        ["for another project"] = TestServer.Proof("uid-of-someone", change: p => p.Audience = "another-project"),
        ["from another project"] = TestServer.Proof("uid-of-someone", change: p => p.Issuer = "https://securetoken.google.com/another-project"),
        ["from another service"] = TestServer.Proof("uid-of-someone", change: p => p.Issuer = $"https://example.com/{TestServer.Project}"),
        ["does not say for whom"] = TestServer.Proof("uid-of-someone", change: p => p.Audience = null),
        ["does not say from whom"] = TestServer.Proof("uid-of-someone", change: p => p.Issuer = null),
    });

    [DatabaseFact(DisplayName = "A proof that has run out is refused")]
    public async Task ExpiredProofs() => await AllRefused(new()
    {
        // The server allows 5 minutes, because no two clocks are exactly the same.
        ["ran out 6 minutes ago"] = TestServer.Proof("uid-of-someone", change: p => { p.IssuedAt = DateTime.UtcNow.AddMinutes(-66); p.Expires = DateTime.UtcNow.AddMinutes(-6); }),
        ["has no end"] = TestServer.Proof("uid-of-someone", change: p => p.Expires = null),
    });

    [DatabaseFact(DisplayName = "A proof must say who is asking")]
    public async Task ProofsWithoutAPerson() => await AllRefused(new()
    {
        ["no user ID"] = TestServer.Proof(null),
        ["an empty user ID"] = TestServer.Proof(""),
        ["a user ID that is too long to be real"] = TestServer.Proof(new string('u', 129)),
    });

    [Fact(DisplayName = "In real use, the server accepts only Google's signature, and only for TutorSync")]
    public void KeysComeFromGoogle()
    {
        // The server with its own settings, without the made-up key.
        using var real = new WebApplicationFactory<Program>();
        var options = real.Services.GetRequiredService<IOptionsMonitor<JwtBearerOptions>>().Get(JwtBearerDefaults.AuthenticationScheme);

        Assert.Equal("https://securetoken.google.com/gen-lang-client-0140437376/.well-known/openid-configuration", options.MetadataAddress);
        Assert.True(options.RequireHttpsMetadata);
        Assert.Null(options.Configuration);
        Assert.Equal("https://securetoken.google.com/gen-lang-client-0140437376", options.TokenValidationParameters.ValidIssuer);
        Assert.Equal("gen-lang-client-0140437376", options.TokenValidationParameters.ValidAudience);
        Assert.Empty(options.TokenValidationParameters.IssuerSigningKeys ?? []);
    }

    [DatabaseFact(DisplayName = "The server does not keep or send anyone's email address, although the proof has it")]
    public async Task NoEmailAddresses()
    {
        // Two of them have no name at Google. Their email address must not take its place.
        TestPerson teacher = server.SignIn(null), student = server.SignIn("Sara"), supervisor = server.SignIn(null);
        var workspace = await teacher.Create();
        await student.Join(workspace.Code("student"));
        await supervisor.Join(workspace.Code("supervisor"));
        foreach (var person in new[] { teacher, student, supervisor })
        {
            Assert.DoesNotContain("@", (await person.Ask("GET", workspace.Address())).ToJsonString());
        }
        Assert.Empty(await server.Database.Ask<string>("SELECT w::text FROM workspaces w WHERE w::text LIKE '%@%'"));
        Assert.Empty(await server.Database.Ask<string>("SELECT i::text FROM invites i WHERE i::text LIKE '%@%'"));
    }

    private static RsaSecurityKey NewKey(string name) => new(RSA.Create(2048)) { KeyId = name };

    private async Task<HttpStatusCode> Try(string proof)
    {
        using var response = await server.WithProof(proof).GetAsync("/api/workspaces");
        return response.StatusCode;
    }

    private async Task AllRefused(Dictionary<string, string> proofs)
    {
        var accepted = new List<string>();
        foreach (var (what, proof) in proofs)
        {
            if (await Try(proof) != HttpStatusCode.Unauthorized) accepted.Add(what);
        }
        Assert.Empty(accepted);
    }
}
