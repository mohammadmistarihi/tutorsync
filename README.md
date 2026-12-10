# TutorSync

A tutoring management system for one teacher, one student and an optional supervisor: weekly plans, session logs, grades and exam readiness, behaviour notes, incidents and escalations, with strict rules about who may see what.

- **Web portal** (`web/`): the teacher's complete tool, the supervisor's screens and a minimal read-only view for the student. Plain HTML, CSS and JavaScript modules, with no build step.
- **Android app** (`app/`): Kotlin and Jetpack Compose. The student's main tool (plan, alarms, post-session forms) and a small teacher tool for use during sessions.
- **Database:** Cloud Firestore with Google sign-in. The security rules (`firestore.rules`) enforce who sees what, and 75 tests cover them.

## State (10 December 2026)

Google AI Studio generated the code from the specification. A review then found 22 problems, and most are now fixed; `docs/fixes.md` gives the status of each, and lists the problems still open. The system is not in real use yet. The Git tag `handover-2026-12-10` marks the version handed to a developer.

## Documents

| File | What it is for |
|---|---|
| `docs/handover.md` | **Start here** if you are working on the code |
| `docs/spec.md` | The product specification. Section 14 records the decisions made while building, and the gaps |
| `docs/features.md` | Every feature, by role, on the web and on Android: the checklist for any rebuild |
| `docs/data-model.md` | Every collection in the database, its fields, and who can read or change it |
| `docs/fixes.md` | The review findings, the fix list and its status |
| `CLAUDE.md` | The owner's working instructions for Claude Code, and the project's commands |

## Running it

You need Node.js. The web portal:

```
npx http-server web -p 8080 -c-1
```

Then open http://localhost:8080. Use `localhost`, because Google sign-in is allowed there. On Windows, type `npx.cmd` instead of `npx`. The local portal uses the real Firebase project.

The tests:

```
npm install
npm run test:rules
npm run test:analytics
```

`test:rules` runs the database rules tests in the Firestore emulator (a local copy of the database; it needs Java). `test:analytics` tests the web copy of the calculations.

The Android app opens in Android Studio; `docs/handover.md` explains how to build it.

## Rules that do not change

- **The visibility model.** Behaviour notes never reach the supervisor. Teaching feedback never reaches the teacher. Incidents reach the supervisor only through an escalation.
- **The calculations exist twice**, in `web/analytics.js` and `TutorAnalytics.kt`, and must give the same answers.
- **No secrets in the repository.** The repository is public.

AI Studio's original README is kept in `docs/ai-studio-original-readme.md`.
