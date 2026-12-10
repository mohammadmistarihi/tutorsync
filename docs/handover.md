# Handover guide

For the developer taking over TutorSync, December 2026. It covers what must not change, how to run and test everything, how the code is organised, what to watch for when moving to a framework, and what is still open.

The owner is a private tutor, not a programmer, who follows the project through GitHub and these documents. Everything below is written so the owner can follow it too.

---

## 1. Start here

Read these in order:

1. `README.md`: what the project is (two minutes).
2. `docs/spec.md`: the product. Section 14 records the decisions made while building and the gaps.
3. `docs/features.md`: every feature, by role, on the web and on Android. This is the checklist for any rebuild.
4. `docs/data-model.md`: the database, and who may read and change each kind of record.
5. `docs/fixes.md`: what the review found, what is fixed (status table at the top) and what is open.

The Git tag `handover-2026-12-10` marks the exact version handed over. `git diff handover-2026-12-10` shows everything that has changed since.

---

## 2. What must not change without the owner's agreement

1. **The visibility model** (specification section 6, `docs/data-model.md`). Behaviour notes never reach the supervisor. Teaching feedback never reaches the teacher; the teacher sees only monthly averages. Incidents reach the supervisor only inside an escalation. `firestore.rules` enforces this on the server, and `firestore.test.js` checks it. If a change would weaken any of it, stop and ask the owner.
2. **The calculations** (specification section 14.1). They exist twice: `web/analytics.js` and `app/src/main/java/com/example/data/model/TutorAnalytics.kt`. Both test files hold them to the same 16 answers. A change to one must be made to the other, unless you merge them into one copy (fix 19).
3. **History is kept.** Session records, comprehension ratings and study logs are never deleted; incidents are voided, not deleted. Reports are built from this history.
4. **Times.** Calendar dates are the device's own date (never `toISOString()`, which gives UTC). `createdAt` is always the server's time; the rules refuse anything else.
5. **No secrets in the repository. It is public.** The Firebase keys in `web/firebase-config.js` and `app/google-services.json` are public by design. Signing keys (`*.keystore`, `*.jks`) must never be committed. `debug.keystore` is already in `.gitignore`; add `*.jks` before creating a release key.
6. **No feature disappears silently.** `docs/features.md` is the list. Dropping a feature is the owner's decision.
7. **The owner decides what goes live:** deploying rules to the real database, publishing the web portal, and when real student data goes in.

---

## 3. Keeping changes visible

The owner wants nothing lost and nothing hidden. In practice:

- **Keep the history.** No force-pushes or history rewrites on `master`. If something must be undone, add a commit that undoes it (`git revert`).
- **Small commits with plain-language messages** that say what changed and why. The existing log is the model.
- **Update the documents in the same commit as the change:** the status in `docs/fixes.md`, the checklist in `docs/features.md`, the database in `docs/data-model.md`, decisions in `docs/spec.md` section 14. The owner's original sections 1–13 of the specification stay as they are.
- **For the framework move, use a branch,** and a pull request when it is ready, so `master` keeps working meanwhile and the owner can see the whole change before it lands.
- **Keep the old `web/` until the new version passes `docs/features.md`.** Then remove it in its own commit, with the owner's agreement.

---

## 4. How the repository is organised

```
web/                       web portal: plain HTML, CSS and JavaScript modules, no build step
  index.html, styles.css
  app.js                   the whole portal: state, live listeners, rendering, event handlers (~2,600 lines)
  session-log.js           the Session Log tab
  analytics.js             the calculations (copy 1 of 2)
  analytics.test.js        its tests
  dates.js                 todayLocalIso(): the local calendar date
  firebase-config.js       Firebase project settings (public)
app/                       Android app: Kotlin, Jetpack Compose
  src/main/java/com/example/
    MainActivity.kt
    auth/                  Google sign-in
    data/model/            TutorModels.kt (data classes); TutorAnalytics.kt (calculations, copy 2 of 2)
    data/remote/           TutorRepository.kt: every database read and write
    viewmodel/             TutorViewModel.kt: combines the live data into what the screens show
    ui/                    screens: Plan, Courses, Feedback and Reports tabs, onboarding
    alarm/                 session alarms: scheduling, full-screen alarm, re-arming after a restart
  src/test/                unit tests
  google-services.json     Firebase settings (public)
firestore.rules            database security rules: the only protection on the server
firestore.test.js          75 tests for the rules, run in the Firestore emulator
firebase.json              Firebase tool settings: rules, emulator, hosting of web/
package.json               test tools and the Firebase command-line tool (npm)
docs/                      the documents listed in section 1
CLAUDE.md                  the owner's instructions for Claude Code, and the project's commands
```

**Web portal.** One `state` object holds the signed-in user, the workspaces and each collection's records. Live listeners (`onSnapshot`) keep `state.data` current and call `render()`, which rebuilds the page from `state` as an HTML string. The `bind…Events` functions attach the handlers after each render. Every value typed by a user goes through `esc()` before it is inserted into HTML.

**Android app.** `TutorRepository` turns Firestore queries into Kotlin flows and does every write. `TutorViewModel` combines the flows into one bundle per workspace, sorted and with the calculations done. The Compose screens draw that bundle.

**No server code.** Both apps talk to Firestore directly; the rules are the server-side check.

---

## 5. Running and testing

You need Git, Node.js (LTS), a Java JDK for the Firestore emulator (the owner uses Temurin) and, for the app, Android Studio. On Windows PowerShell, type `npm.cmd` and `npx.cmd` instead of `npm` and `npx`.

```
npm install
npm run test:rules          # 75 tests in the Firestore emulator, about 15 seconds
npm run test:analytics      # 16 tests of web/analytics.js
npx http-server web -p 8080 -c-1
```

The last line serves the portal at http://localhost:8080. Use `localhost`, because Google sign-in only allows the addresses listed in Firebase.

- **The local portal uses the real database** (`web/firebase-config.js`). Signing in and creating a workspace writes real records to the owner's project. To develop without that, use a Firebase project of your own: change the settings locally and do not commit them.
- **`PERMISSION_DENIED` lines in the rules test output are normal.** They come from tests checking that something is refused. What counts is `fail 0` at the end.

### Android

- Open the top folder in Android Studio and let Gradle sync. Versions: Gradle 9.3.1, Android Gradle Plugin 9.1.1, Kotlin 2.4.21, compile and target SDK 36, minimum SDK 24. The owner has declined Android Studio's upgrade offers so far; an upgrade belongs in a commit of its own.
- **Tests:** `TutorAnalyticsTest` (16, the calculations), `TutorRepositoryTest` (3) and `ExampleUnitTest` (1) pass. `ExampleRobolectricTest` is an AI Studio leftover that fails; ignore it.
- **No Gradle wrapper scripts.** `gradlew` and `gradlew.bat` are missing, although `gradle/wrapper/gradle-wrapper.properties` exists. `gradle wrapper --gradle-version 9.3.1` would add them and allow command-line builds (item 32).

### Running the app on a phone

Building an installable app needs a signing key, and Google sign-in needs that key to be registered in Firebase:

1. `app/build.gradle.kts` signs debug builds with `debug.keystore` in the top folder (password `android`, alias `androiddebugkey`). The file is not in the repository. To create one:

   ```
   keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   ```

2. Get its SHA-1 fingerprint: `keytool -list -v -keystore debug.keystore -storepass android`.
3. In the Firebase console (project settings, the Android app `com.aistudio.tutorsync.mkrxqv`), add the fingerprint and download the updated `google-services.json`. This needs access to the owner's Firebase project.

Without step 3, the app builds but Google sign-in fails. The release signing settings expect `my-upload-key.jks` and passwords from environment variables; they are only needed to publish to Google Play.

Once the app runs on a phone, do the four checks at the end of `docs/fixes.md`.

### Changing the database rules

Follow `CLAUDE.md`, "Put the database rules live": tests first, then a dry run, then the deploy, which the owner approves. The rules live on a named database, `ai-studio-android-tutorsyn-8a71fca2-…`, not the default one. Both apps name it, and the Firebase tool finds it through `firebase.json`.

---

## 6. Patterns that are easy to get wrong

| Pattern | Why |
|---|---|
| Every query filters `where("memberUids", "array-contains", uid)` | Rules are not filters: without it, Firestore refuses the whole query |
| `createdAt: serverTimestamp()` on every create | The rules refuse any other value (fix 21) |
| Member lists are built from the workspace record, per collection, with no duplicates | `docs/data-model.md`, "Who sees what"; item 33 |
| Changes that must agree go in one batch: `writeBatch` (web), `db.batch()` (Android) | Joining, approving a reschedule, deleting a course. The rules for some only pass when the writes arrive together |
| A batch holds at most 400 writes | Firestore refuses more than 500 (fix 18) |
| Dates are built from the device's calendar (`todayLocalIso()`) | `toISOString()` gives UTC, a day behind in Riyadh until 3 AM (fix 5) |
| Lists are sorted before they are shown or "the latest" is picked | Firestore returns document-ID order, which is effectively random (items 24, 30) |
| User text is escaped; links open only if they start with `https://` | Fix 11. Most frameworks escape by default; do not bypass it with raw-HTML features such as `dangerouslySetInnerHTML` or `v-html` |
| No empty `catch` blocks | A swallowed error hid a real bug once (fixes 8 and 20) |

---

## 7. Moving to a framework

**What carries over unchanged, whatever the framework:**
- `firestore.rules` and `firestore.test.js`. They test the database, not the screens.
- The data model in `docs/data-model.md`.
- `web/analytics.js`: plain JavaScript with no browser or Firebase code, so any JavaScript or TypeScript project can import it as is. Its tests come with it.

**A safe order:**
1. Keep the database, the rules and the data model as they are.
2. Rebuild screen by screen, ticking off `docs/features.md`.
3. Keep `npm run test:rules` and `npm run test:analytics` passing throughout.
4. Retire the old `web/` only when the new version passes the checklist, with the owner's agreement.

**If one framework covers both the web and the phone** (for example React Native, Flutter or Kotlin Multiplatform), one copy of the calculations becomes possible (fix 19). The hardest part to port is the Android alarm: exact alarms, a full-screen alarm over the lock screen, an alarm channel that gets through Do Not Disturb, and re-arming after a restart. Section 3 of the specification explains why it exists. The current version is in `app/src/main/java/com/example/alarm/`.

**If the database or the data model changes,** the visibility model must be enforced again on the server and tested again. The current rules tests describe what must hold.

**Server functions** would close several open items: deleting a workspace (fix 10), notifications (13), one copy of the calculations (19), the monthly feedback totals (21) and giving a new member access to older records (item 31). Cloud Functions need Firebase's pay-as-you-go plan, which is the owner's decision.

**Publishing.** `firebase.json` publishes the `web/` folder with Firebase Hosting, but the portal has never been published (item 32). A framework with a build step publishes its build folder instead, so change `hosting.public`. A new web address must be added to Firebase Authentication's authorised domains, or Google sign-in refuses it.

---

## 8. Open work

The status table at the top of `docs/fixes.md` has everything. The main points:

- **Visibility:** item 23. The Auto-Draft semester report counts behaviour notes, and the supervisor can read the saved report.
- **Wrong answers:** item 24. The comprehension check can use an old rating.
- **Missing on the web:** item 25 (asking to move a session, counter-proposing) and item 26 (correcting a start time).
- **Not as specified:** item 27 (escalation evidence), item 30 (unsorted lists), and fix 15 (the plan's "last updated" time).
- **Bug:** item 33. Member sync fails in a workspace with study logs.
- **Decisions for the owner:** items 23, 27 and 28, the one-response month (fix 21), and where one copy of the calculations should live (fix 19). They are listed in the specification, section 14.3.
- **Later phases:** server deletion (10), notifications (13), real offline saving (14), a recycle bin (15), Android "no access" screen (22).

---

## 9. Claude Code in this repository

`CLAUDE.md` is read automatically at the start of every Claude Code session in this folder. Its first section describes the owner, a beginner, and asks Claude to explain everything and wait for approval before each change. If you use Claude Code, tell it at the start of a session that you are a developer, or put your own preferences in your personal `~/.claude/CLAUDE.md`, which applies to your sessions only. The project rules in `CLAUDE.md` (visibility model, two copies of the calculations, no secrets, a commit after each change) apply to everyone.

---

## 10. AI Studio leftovers

Kept, and safe to remove with the owner's agreement:

- `metadata.json` and `.env.example` mention a Gemini key. The app does not use Gemini.
- `firebase-blueprint.json` is AI Studio's original data model and is out of date. Use `docs/data-model.md`.
- `public/assets/aistudio/tutoring-app-spec_289a08f0.pdf` is the specification as given to AI Studio.
- `docs/ai-studio-original-readme.md` is AI Studio's README.
- The "do not remove or modify" comments on the signing settings in `app/build.gradle.kts` were written for AI Studio's build service.
- The app ID, `com.aistudio.tutorsync.mkrxqv`, is registered in Firebase. Changing it means registering a new Android app there.
