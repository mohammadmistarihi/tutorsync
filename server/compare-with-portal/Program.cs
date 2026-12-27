// Runs the C# calculations on the made-up cases from compare.mjs and writes the answers.
// Used by compare.mjs: <file with cases> <file for answers> <time zone>

using System.Text.Json;
using System.Text.Json.Serialization;
using TutorSync.Core;

var options = new JsonSerializerOptions(JsonSerializerDefaults.Web)
{
    Converters = { new JsonStringEnumConverter() }
};
var cases = JsonSerializer.Deserialize<Case[]>(File.ReadAllText(args[0]), options)!;
var timeZone = TimeZoneInfo.FindSystemTimeZoneById(args[2]);

var answers = cases.Select(c =>
{
    var standings = Analytics.ComputeCourseStandings(c.Courses, c.Topics, c.Assessments, c.Materials, c.Ratings);
    return new
    {
        Standings = standings,
        Correlation = Analytics.ComputeHonestCorrelation(c.Assessments, c.Records, c.Incidents, timeZone),
        RecentLates = Analytics.CountRecentLates(c.Records, c.Now, c.LateWeeks),
        ActiveIncidents = Analytics
            .FindActiveAgedIncidents(c.Incidents, c.Now, c.AgingWeeks, c.WindowWeeks, c.Categories)
            .Select(i => i.OccurredAt.ToUnixTimeMilliseconds()),
        Report = Analytics.BuildDescriptiveReportDraft(c.Assignment, standings, c.Records, c.Ratings)
    };
});
File.WriteAllText(args[1], JsonSerializer.Serialize(answers, options));

record Case(
    DateTimeOffset Now,
    int LateWeeks,
    int AgingWeeks,
    int WindowWeeks,
    IncidentCategory[] Categories,
    TutoringAssignment Assignment,
    Course[] Courses,
    Topic[] Topics,
    Assessment[] Assessments,
    Material[] Materials,
    ComprehensionEntry[] Ratings,
    SessionRecord[] Records,
    Incident[] Incidents);
