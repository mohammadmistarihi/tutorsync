using System.Security.Cryptography;
using TutorSync.Core;
using TutorSync.Server.Database;
using Assessment = TutorSync.Server.Database.Assessment;
using ComprehensionEntry = TutorSync.Server.Database.ComprehensionEntry;
using Course = TutorSync.Server.Database.Course;
using Incident = TutorSync.Server.Database.Incident;
using Material = TutorSync.Server.Database.Material;
using SessionRecord = TutorSync.Server.Database.SessionRecord;
using Topic = TutorSync.Server.Database.Topic;

namespace TutorSync.Server.Tests;

/// <summary>Made-up data: a workspace with at least one record of every kind, and every field filled in.</summary>
public sealed class ExampleWorkspace
{
    public const string Teacher = "teacher-uid", Student = "student-uid", Supervisor = "supervisor-uid";

    /// <summary>When the example was saved: 27 December 2026, 9:30 PM in Riyadh.</summary>
    public static readonly DateTimeOffset Saved = new(2026, 12, 27, 21, 30, 0, TimeSpan.FromHours(3));

    public static readonly DateOnly Sunday = new(2026, 12, 27);

    public Workspace Workspace { get; } = new()
    {
        TeacherUid = Teacher, StudentUid = Student, SupervisorUid = Supervisor,
        TeacherName = "الأستاذ خالد", StudentName = "سارة", SupervisorName = "Dr. Huda",
        Title = "فيزياء ١٠١ · Physics", Mode = WorkspaceMode.TeacherStudent, Status = WorkspaceStatus.Paused,
        StartDate = new(2026, 9, 1), TimeZone = "Asia/Dubai",
        LateThresholdCount = 4, LateThresholdWeeks = 3, NoShowThresholdCount = 5, NoShowThresholdWeeks = 6, AgingWeeks = 8,
        ReportStatus = ReportStatus.Draft, DescriptiveReportText = "1. COVERAGE\nالوحدة الأولى مكتملة."
    };

    public Invite Invite { get; }
    public Course Course { get; }
    public Topic Topic { get; }
    public Topic SecondTopic { get; }
    public Assessment Assessment { get; }
    public Material Material { get; }
    public WeeklyPlan Plan { get; }
    public PlannedSession Planned { get; }
    public SessionRecord Session { get; }
    public StudyLog StudyLog { get; }
    public RescheduleRequest Request { get; }
    public ComprehensionEntry Rating { get; }
    public TeachingFeedback Feedback { get; }
    public SessionNote Note { get; }
    public Incident Incident { get; }
    public CheckIn CheckIn { get; }
    public Escalation Escalation { get; }

    public ExampleWorkspace()
    {
        var id = Workspace.Id;
        Invite = new() { WorkspaceId = id, CreatedByUid = Teacher, Code = NewCode("STU"), Role = InviteRole.Student, ExpiresAt = Saved.AddDays(7) };

        Course = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, Title = "الميكانيكا", Code = "PHYS101", Instructor = "Dr. Saleh", Semester = "Fall 2026",
            Schedule = "Sun, Tue 10:00", TargetGrade = 92.5, DriveRootUrl = "https://drive.google.com/course"
        };
        Topic = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, CourseId = Course.Id, Title = "Vectors · المتجهات", ChapterOrder = 1,
            Examinable = true, Covered = true, LatestUnderstanding = Understanding.Partial
        };
        SecondTopic = new() { WorkspaceId = id, CreatedByUid = Teacher, CourseId = Course.Id, Title = "Forces", ChapterOrder = 2, Examinable = true };
        Assessment = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, CourseId = Course.Id, Title = "Midterm", Type = AssessmentType.Midterm, Date = new(2026, 11, 5),
            Weight = 33.3, Score = 17.25, MaxScore = 20, SubmittedWorkUrl = "https://drive.google.com/work",
            CoveredTopics = { new() { TopicId = Topic.Id }, new() { TopicId = SecondTopic.Id } }
        };

        Plan = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, WeekStart = new(2026, 12, 26), Title = "Week 16", PublishState = PublishState.Published,
            PublishedAt = Saved.AddDays(-1), Version = 2, VersionHistory = ["v1 · Published", "v2 · تغيير الموعد"], ChangeSummary = "Moved Tuesday"
        };
        Planned = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, PlanId = Plan.Id, Date = Sunday, StartTime = new(17, 0), DurationMinutes = 60,
            SessionType = SessionType.ExamRevision, Status = SessionStatus.Completed, AlarmEnabled = true, AlarmLeadMinutes = 30, Notes = "Bring the formula sheet",
            Courses = { new() { CourseId = Course.Id } }, Topics = { new() { TopicId = Topic.Id } }
        };
        Session = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, PlannedSessionId = Planned.Id, Date = Sunday,
            ActualStart = At(17, 20), ActualEnd = At(18, 25), PunctualityFlag = Punctuality.Late, LateMinutes = 20,
            MethodUsed = TeachingMethod.PracticeProblems, DetailState = DetailState.Completed, StudentFeedbackSubmitted = true,
            Courses = { new() { CourseId = Course.Id } }, Topics = { new() { TopicId = Topic.Id } }
        };
        StudyLog = new() { WorkspaceId = id, CreatedByUid = Student, Date = Sunday, CourseId = Course.Id, CourseTitle = "الميكانيكا", Minutes = 45 };
        Request = new()
        {
            WorkspaceId = id, CreatedByUid = Student, PlannedSessionId = Planned.Id, RequesterRole = RequesterRole.Student, OriginalSlot = "2026-12-27 16:00 (60m)",
            ProposedDate = Sunday, ProposedTime = new(18, 0), Reason = "محاضرة متأخرة", State = RequestState.CounterProposed,
            CounterDate = Sunday, CounterTime = new(17, 0), ResponseNote = "5 is better", LastActorUid = Teacher
        };
        Material = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, Title = "Vectors handout", DriveUrl = "https://drive.google.com/handout", FolderType = MaterialFolder.TeachingMaterial,
            CourseId = Course.Id, TopicId = Topic.Id, PlanId = Plan.Id, PlannedSessionId = Planned.Id
        };

        Rating = new()
        {
            WorkspaceId = id, CreatedByUid = Student, SessionRecordId = Session.Id, CourseId = Course.Id, TopicId = Topic.Id, TopicTitle = "Vectors",
            Understanding = Understanding.Partial, FlaggedIssue = FlaggedIssue.NeedsExamples
        };
        Feedback = new()
        {
            WorkspaceId = id, CreatedByUid = Student, SessionRecordId = Session.Id, MonthKey = "2026-12",
            PaceRating = 2, ClarityRating = 3, MethodRating = 4, DeliveryRating = 5, Comment = "الشرح سريع قليلًا"
        };
        Note = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, SessionRecordId = Session.Id, NoteType = NoteType.Concern,
            Category = NoteCategory.Arrived15PlusLate, Comment = "Traffic again"
        };
        Incident = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, SessionRecordId = Session.Id, Category = IncidentCategory.Late15Plus,
            StudentReason = StudentReason.ClassRanOver, Voided = true, OccurredAt = At(17, 20)
        };
        CheckIn = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, Note = "Spoke about arriving on time", OccurredAt = At(18, 30),
            RelatedIncidents = { new() { IncidentId = Incident.Id } }
        };
        Escalation = new()
        {
            WorkspaceId = id, CreatedByUid = Teacher, Title = "Repeated lateness", Summary = "Three late starts in two weeks.",
            EvidenceItems = ["Dec 27: late_15_plus (class_ran_over)", "Dec 20: late_15_plus (traffic)"], CheckInSummary = "Spoke on Dec 27",
            Status = EscalationStatus.Acknowledged, SupervisorResponse = "سأتواصل مع الطالب"
        };
    }

    public object[] Records =>
    [
        Workspace, Invite, Course, Topic, SecondTopic, Assessment, Material, Plan, Planned, Session, StudyLog, Request,
        Rating, Feedback, Note, Incident, CheckIn, Escalation
    ];

    public async Task<ExampleWorkspace> SaveIn(TestDatabase database)
    {
        await using var db = database.Open(Saved);
        db.AddRange(Records);
        await db.SaveChangesAsync();
        return this;
    }

    /// <summary>A moment on Sunday, on a clock in Riyadh.</summary>
    public static DateTimeOffset At(int hour, int minute) => new(2026, 12, 27, hour, minute, 0, TimeSpan.FromHours(3));

    public static string NewCode(string prefix) => prefix + RandomNumberGenerator.GetString("ABCDEFGHJKLMNPQRSTUVWXYZ23456789", 10);
}
