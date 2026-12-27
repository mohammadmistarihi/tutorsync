using System.Security.Claims;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.Authorization;

namespace TutorSync.Server;

/// <summary>
/// Google sign-in, through Firebase as today. With every request the website or the phone app
/// sends a proof: a short text, signed by Google, that says who is asking. It is valid for one
/// hour, and the app then gets a new one by itself. The server never sees a password.
/// </summary>
public static class SignIn
{
    public static void AddGoogleSignIn(this IServiceCollection services, IConfiguration settings)
    {
        var project = settings["Firebase:ProjectId"]
            ?? throw new InvalidOperationException("appsettings.json must name the Firebase project (Firebase:ProjectId).");

        services.AddAuthentication(JwtBearerDefaults.AuthenticationScheme).AddJwtBearer(options =>
        {
            // The server finds Google's public keys through this address. Anyone can check a
            // signature with them, but only Google can make one.
            options.Authority = $"https://securetoken.google.com/{project}";
            options.MapInboundClaims = false; // Keep Google's own field names, such as "sub".

            // What Firebase tells every server to check. The signature and the end time are
            // always checked. The two times in the past ("iat" and "auth_time") are left to Google:
            // a server whose clock runs a little behind would refuse someone who has just signed in.
            // https://firebase.google.com/docs/auth/admin/verify-id-tokens
            options.TokenValidationParameters.ValidIssuer = options.Authority;
            options.TokenValidationParameters.ValidAudience = project;
            options.TokenValidationParameters.ValidAlgorithms = ["RS256"];
            options.Events = new JwtBearerEvents
            {
                OnTokenValidated = proof =>
                {
                    if (proof.Principal?.FindFirstValue("sub") is not { Length: >= 1 and <= 128 }) proof.Fail("The proof does not say who is asking.");
                    return Task.CompletedTask;
                }
            };
        });

        // Nobody gets an answer without signing in. This also covers requests that are added later.
        services.AddAuthorizationBuilder()
            .SetFallbackPolicy(new AuthorizationPolicyBuilder().RequireAuthenticatedUser().Build());
    }
}

/// <summary>The person who is asking, as their proof describes them. Any request can use it.</summary>
/// <param name="Uid">Their user ID at Firebase, the same as today.</param>
/// <param name="Name">Their name at Google, at most 80 letters. Null if they have none.</param>
public sealed record Person(string Uid, string? Name)
{
    public static ValueTask<Person?> BindAsync(HttpContext request) => ValueTask.FromResult<Person?>(From(request.User));

    public static Person From(ClaimsPrincipal proof)
    {
        var name = proof.FindFirstValue("name")?.Trim();
        if (name?.Length > 80) name = name[..(char.IsHighSurrogate(name[79]) ? 79 : 80)]; // Never cut an emoji in half.
        return new(proof.FindFirstValue("sub")!, string.IsNullOrEmpty(name) ? null : name);
    }
}
