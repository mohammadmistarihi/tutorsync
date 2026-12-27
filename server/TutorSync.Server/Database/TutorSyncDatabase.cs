using System.Linq.Expressions;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.ChangeTracking;
using Microsoft.EntityFrameworkCore.Metadata;
using Microsoft.EntityFrameworkCore.Storage.ValueConversion;

namespace TutorSync.Server.Database;

/// <summary>
/// The database: its tables, how they are linked, and what happens when something is deleted.
///
/// It does not decide who may see or change a record. That is the server's job, and comes in
/// the next parts of step 2 (docs/conversion-plan.md).
/// </summary>
public class TutorSyncDatabase(DbContextOptions<TutorSyncDatabase> options, TimeProvider clock) : DbContext(options)
{
    public DbSet<Workspace> Workspaces => Set<Workspace>();
    public DbSet<Invite> Invites => Set<Invite>();

    public DbSet<Course> Courses => Set<Course>();
    public DbSet<Topic> Topics => Set<Topic>();
    public DbSet<Assessment> Assessments => Set<Assessment>();
    public DbSet<AssessmentTopic> AssessmentTopics => Set<AssessmentTopic>();
    public DbSet<Material> Materials => Set<Material>();

    public DbSet<WeeklyPlan> WeeklyPlans => Set<WeeklyPlan>();
    public DbSet<PlannedSession> PlannedSessions => Set<PlannedSession>();
    public DbSet<PlannedSessionCourse> PlannedSessionCourses => Set<PlannedSessionCourse>();
    public DbSet<PlannedSessionTopic> PlannedSessionTopics => Set<PlannedSessionTopic>();
    public DbSet<SessionRecord> SessionRecords => Set<SessionRecord>();
    public DbSet<SessionRecordCourse> SessionRecordCourses => Set<SessionRecordCourse>();
    public DbSet<SessionRecordTopic> SessionRecordTopics => Set<SessionRecordTopic>();
    public DbSet<StudyLog> StudyLogs => Set<StudyLog>();
    public DbSet<RescheduleRequest> RescheduleRequests => Set<RescheduleRequest>();

    public DbSet<SessionNote> SessionNotes => Set<SessionNote>();
    public DbSet<Incident> Incidents => Set<Incident>();
    public DbSet<CheckIn> CheckIns => Set<CheckIn>();
    public DbSet<CheckInIncident> CheckInIncidents => Set<CheckInIncident>();
    public DbSet<Escalation> Escalations => Set<Escalation>();

    public DbSet<ComprehensionEntry> ComprehensionEntries => Set<ComprehensionEntry>();
    public DbSet<TeachingFeedback> TeachingFeedback => Set<TeachingFeedback>();

    protected override void ConfigureConventions(ModelConfigurationBuilder settings) =>
        settings.Properties<DateTimeOffset>().HaveConversion<UtcConverter>();

    protected override void OnModelCreating(ModelBuilder model)
    {
        // ---------- Seats and invite codes ----------

        model.Entity<Workspace>().ToTable(table => table.HasCheckConstraint(
            "ck_workspaces_supervisor_is_someone_else",
            "supervisor_uid <> teacher_uid AND supervisor_uid <> student_uid"));

        // To find someone's workspaces quickly.
        model.Entity<Workspace>().HasIndex(w => w.TeacherUid);
        model.Entity<Workspace>().HasIndex(w => w.StudentUid);
        model.Entity<Workspace>().HasIndex(w => w.SupervisorUid);

        model.Entity<Invite>().HasKey(i => i.Code);
        model.Entity<Invite>().HasIndex(i => new { i.WorkspaceId, i.Role }).IsUnique(); // One code per seat.
        model.Entity<Invite>().ToTable(table =>
        {
            table.HasCheckConstraint("ck_invites_code_matches_role", "(role = 'student') = (code LIKE 'STU%')");
            table.HasCheckConstraint("ck_invites_lasts_7_days", "expires_at > created_at AND expires_at <= created_at + interval '168 hours'");
        });

        // ---------- Links, and what happens when something is deleted ----------
        // Same as today (fix 15). Where nothing "goes along", the database refuses the delete
        // while something still points at the record, so no link can ever lead nowhere.

        const DeleteBehavior GoesAlong = DeleteBehavior.Cascade;
        const DeleteBehavior StopsIt = DeleteBehavior.NoAction;

        // A course takes its topics, assessments and links with it. Session history, study logs
        // and planned sessions stop it.
        Link<Topic, Course>(model, nameof(Topic.CourseId), GoesAlong);
        Link<Assessment, Course>(model, nameof(Assessment.CourseId), GoesAlong);
        Link<Material, Course>(model, nameof(Material.CourseId), GoesAlong);
        Link<ComprehensionEntry, Course>(model, nameof(ComprehensionEntry.CourseId), StopsIt);
        Link<StudyLog, Course>(model, nameof(StudyLog.CourseId), StopsIt);

        // The student's ratings are history. A link in the course file stays with its course,
        // so the server takes the topic, plan or session off it first.
        Link<ComprehensionEntry, Topic>(model, nameof(ComprehensionEntry.TopicId), StopsIt);
        Link<Material, Topic>(model, nameof(Material.TopicId), StopsIt);
        Link<Material, WeeklyPlan>(model, nameof(Material.PlanId), StopsIt);
        Link<Material, PlannedSession>(model, nameof(Material.PlannedSessionId), StopsIt);

        // A session that took place cannot be unplanned. An answered request stays, without its session.
        Link<PlannedSession, WeeklyPlan>(model, nameof(PlannedSession.PlanId), StopsIt);
        Link<SessionRecord, PlannedSession>(model, nameof(SessionRecord.PlannedSessionId), StopsIt);
        Link<RescheduleRequest, PlannedSession>(model, nameof(RescheduleRequest.PlannedSessionId), StopsIt);

        // Session history is never deleted.
        Link<ComprehensionEntry, SessionRecord>(model, nameof(ComprehensionEntry.SessionRecordId), StopsIt);
        Link<TeachingFeedback, SessionRecord>(model, nameof(TutorSync.Server.Database.TeachingFeedback.SessionRecordId), StopsIt);
        Link<SessionNote, SessionRecord>(model, nameof(SessionNote.SessionRecordId), StopsIt);
        Link<Incident, SessionRecord>(model, nameof(Incident.SessionRecordId), StopsIt);

        // Lists. A deleted topic is taken off the assessments and planned sessions that list it.
        List<Assessment, AssessmentTopic, Topic>(model, a => a.CoveredTopics, nameof(AssessmentTopic.AssessmentId), nameof(AssessmentTopic.TopicId), GoesAlong);
        List<PlannedSession, PlannedSessionTopic, Topic>(model, s => s.Topics, nameof(PlannedSessionTopic.PlannedSessionId), nameof(PlannedSessionTopic.TopicId), GoesAlong);
        List<PlannedSession, PlannedSessionCourse, Course>(model, s => s.Courses, nameof(PlannedSessionCourse.PlannedSessionId), nameof(PlannedSessionCourse.CourseId), StopsIt);
        List<SessionRecord, SessionRecordTopic, Topic>(model, r => r.Topics, nameof(SessionRecordTopic.SessionRecordId), nameof(SessionRecordTopic.TopicId), StopsIt);
        List<SessionRecord, SessionRecordCourse, Course>(model, r => r.Courses, nameof(SessionRecordCourse.SessionRecordId), nameof(SessionRecordCourse.CourseId), StopsIt);
        List<CheckIn, CheckInIncident, Incident>(model, c => c.RelatedIncidents, nameof(CheckInIncident.CheckInId), nameof(CheckInIncident.IncidentId), StopsIt);

        // ---------- The same for every table ----------

        foreach (var table in model.Model.GetEntityTypes().ToList())
        {
            // Everything in a workspace goes when the workspace is deleted, for example when a
            // person asks for their data to be removed (fix 10). Nothing is left behind.
            if (table.FindProperty(nameof(WorkspaceRecord.WorkspaceId)) is not null)
            {
                model.Entity(table.ClrType).HasOne(typeof(Workspace)).WithMany()
                    .HasForeignKey(nameof(WorkspaceRecord.WorkspaceId)).OnDelete(DeleteBehavior.Cascade);
            }

            table.SetTableName(Words.ToDatabase(table.GetTableName()!));
            foreach (var field in table.GetProperties())
            {
                if (field.IsConcurrencyToken) continue; // PostgreSQL keeps this one itself.
                field.SetColumnName(Words.ToDatabase(field.Name));
                field.ValueGenerated = ValueGenerated.Never; // The server fills in every field itself.

                if (field.ClrType.IsEnum)
                {
                    field.SetValueConverter((ValueConverter)Activator.CreateInstance(typeof(WordConverter<>).MakeGenericType(field.ClrType))!);
                }
                if (field.Name is nameof(WorkspaceRecord.WorkspaceId) or nameof(WorkspaceRecord.CreatedByUid) or nameof(WorkspaceRecord.CreatedAt))
                {
                    field.SetAfterSaveBehavior(PropertySaveBehavior.Throw); // Never changes once saved.
                }
            }
            TableLimits.AddTo(table);
        }
    }

    /// <summary>
    /// Links one record to another. The link carries the workspace's ID as well, so the database
    /// refuses any link that leads into another workspace.
    /// </summary>
    private static void Link<TFrom, TTo>(ModelBuilder model, string column, DeleteBehavior whenDeleted)
        where TFrom : class
        where TTo : WorkspaceRecord =>
        model.Entity<TFrom>().HasOne<TTo>().WithMany()
            .HasForeignKey(nameof(WorkspaceRecord.WorkspaceId), column)
            .HasPrincipalKey(nameof(WorkspaceRecord.WorkspaceId), nameof(WorkspaceRecord.Id))
            .OnDelete(whenDeleted);

    /// <summary>A list inside a record, such as the topics of an assessment. It is always loaded with the record.</summary>
    private static void List<TRecord, TEntry, TTo>(
        ModelBuilder model, Expression<Func<TRecord, IEnumerable<TEntry>?>> list, string recordColumn, string column, DeleteBehavior whenDeleted)
        where TRecord : WorkspaceRecord
        where TEntry : class
        where TTo : WorkspaceRecord
    {
        model.Entity<TRecord>().HasMany(list).WithOne()
            .HasForeignKey(nameof(WorkspaceRecord.WorkspaceId), recordColumn)
            .HasPrincipalKey(nameof(WorkspaceRecord.WorkspaceId), nameof(WorkspaceRecord.Id))
            .OnDelete(DeleteBehavior.Cascade);
        model.Entity<TRecord>().Navigation(list).AutoInclude();
        Link<TEntry, TTo>(model, column, whenDeleted);
    }

    // ---------- Times ----------

    public override int SaveChanges(bool acceptAllChangesOnSuccess)
    {
        SetTimes();
        return base.SaveChanges(acceptAllChangesOnSuccess);
    }

    public override Task<int> SaveChangesAsync(bool acceptAllChangesOnSuccess, CancellationToken cancellationToken = default)
    {
        SetTimes();
        return base.SaveChangesAsync(acceptAllChangesOnSuccess, cancellationToken);
    }

    /// <summary>
    /// Puts the server's own time on everything that is about to be saved. Change records with
    /// SaveChanges only: EF Core's ExecuteUpdate would skip this.
    /// </summary>
    private void SetTimes()
    {
        var now = clock.GetUtcNow();
        var all = ChangeTracker.Entries().ToList();
        foreach (var record in all)
        {
            if (record.State == EntityState.Added && record.Metadata.FindProperty(nameof(WorkspaceRecord.CreatedAt)) is not null)
            {
                record.Property(nameof(WorkspaceRecord.CreatedAt)).CurrentValue = now;
            }
            if (record.Metadata.FindProperty(nameof(EditableRecord.UpdatedAt)) is not null
                && (record.State is EntityState.Added or EntityState.Modified
                    || (record.State == EntityState.Unchanged && record.Collections.Any(ListChanged))))
            {
                record.Property(nameof(EditableRecord.UpdatedAt)).CurrentValue = now;
            }
        }

        // Adding or removing a topic of an assessment is a change to the assessment as well.
        bool ListChanged(CollectionEntry list)
        {
            var recordColumn = ((INavigation)list.Metadata).ForeignKey.Properties.Last().Name;
            var recordId = list.EntityEntry.Property(nameof(WorkspaceRecord.Id)).CurrentValue;
            return all.Any(entry => entry.Metadata == list.Metadata.TargetEntityType
                && entry.State is EntityState.Added or EntityState.Deleted
                && Equals(entry.Property(recordColumn).CurrentValue, recordId));
        }
    }
}
