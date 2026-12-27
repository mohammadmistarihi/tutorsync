// Checks that the server's calculations (C#) give the same answers as the current portal's
// (web/analytics.js).
//
// It makes up thousands of students' records, lets both versions calculate everything, and
// compares every number and every sentence. A single difference is an error.
//
// GitHub runs it after every upload (.github/workflows/server-checks.yml). By hand, from the
// project folder:  node server/compare-with-portal/compare.mjs
//
// Temporary: delete this folder when the old portal (web/) is retired.

import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import * as portal from "../../web/analytics.js";

// Several time zones, because the start of a day decides which incidents count.
const TIME_ZONES = ["Asia/Riyadh", "UTC", "America/New_York", "Africa/Cairo"];
const CASES_PER_ZONE = 5000;

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;
const NOW = Date.UTC(2026, 11, 27, 18, 30, 15, 123);

// ---------- Making up records ----------

/** Random numbers that come out the same on every run, so that a failure can be repeated. */
function repeatableRandom(seed) {
  return () => {
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const TITLES = ["Vectors", "الميكانيكا", 'The "hard" part', "50% review", "Units {A}", ""];
const RATINGS = ["understood", "partial", "unclear"];
const FOLDERS = ["syllabus", "teaching_material", "assessments_given", "assessments_submitted"];
const PUNCTUALITY = ["on_time", "late", "teacher_delay"];
const INCIDENTS = ["late_15_plus", "unexplained_absence", "no_show_30_plus", "declined_under_24h"];

/** Made-up records in the current portal's format, including missing fields and awkward values. */
function makeCase(random) {
  const chance = (p) => random() < p;
  const whole = (from, to) => from + Math.floor(random() * (to - from + 1));
  const pick = (list) => list[whole(0, list.length - 1)];
  const several = (count, make) => Array.from({ length: count }, (_, i) => make(i));
  const maybe = (p, fields) => (chance(p) ? fields : {});
  // Exactly on a limit, or just before or after it.
  const around = (ms) => ms + pick([0, -1, 1, -MINUTE, MINUTE, -3 * HOUR, 3 * HOUR]);

  const courses = several(whole(0, 3), (i) => ({
    id: `c${i}`,
    title: pick(TITLES),
    code: `K${i}`,
    ...maybe(0.8, { targetGrade: pick([0, 50, 60, 75, 90, 95.5, 100]) })
  }));
  const courseId = () => (courses.length > 0 && chance(0.93) ? pick(courses).id : "deleted");

  const topics = several(whole(0, 9), (i) => ({
    id: `t${i}`,
    courseId: courseId(),
    title: pick(TITLES),
    ...maybe(0.8, { examinable: chance(0.8) }),
    ...maybe(0.9, { covered: chance(0.7) }),
    ...maybe(0.9, { latestUnderstanding: pick([...RATINGS, "unrated"]) })
  }));

  const assessments = several(whole(0, 9), (i) => {
    const maxScore = pick([8, 10, 16, 20, 25, 30, 40, 50, 80, 100, 200, 0]);
    return {
      id: `a${i}`,
      courseId: courseId(),
      title: pick([`Quiz ${i}`, "Midterm", "نهائي"]),
      date: chance(0.08) ? "" : localDate(NOW - whole(0, 150) * DAY),
      weight: pick([0, 5, 7.5, 10, 12.5, 15, 20, 25, 30, 33.3, 33.4, 40, 50, 70, 100, whole(0, 1000) / 10]),
      maxScore,
      ...maybe(0.8, { score: whole(0, maxScore * 2) / 2 }),
      ...maybe(0.9, { coveredTopicIds: several(whole(0, 5), () => `t${whole(0, 10)}`) }),
      ...maybe(0.5, { submittedWorkUrl: pick(["", "https://example.com/work"]) })
    };
  });

  const lateWeeks = whole(1, 6);
  const agingWeeks = whole(1, 16);
  const windowWeeks = whole(1, 16);
  const testDays = assessments.filter((a) => a.date).map((a) => startOfDay(a.date));
  const incidentTime = () => {
    if (testDays.length > 0 && chance(0.6)) return around(pick(testDays) - pick([0, 14]) * DAY);
    if (chance(0.5)) return around(NOW - Math.min(agingWeeks, windowWeeks) * 7 * DAY);
    return NOW - whole(0, 160 * DAY);
  };

  return {
    lateWeeks,
    agingWeeks,
    windowWeeks,
    categories: pick([INCIDENTS.slice(0, 1), INCIDENTS.slice(1), INCIDENTS]),
    assignment: {
      title: pick(TITLES),
      startDate: localDate(NOW - whole(0, 300) * DAY),
      ...maybe(0.7, { studentName: pick(["", "Zaid", "سارة"]) }),
      ...maybe(0.7, { teacherName: pick(["", "Dr. T"]) })
    },
    courses,
    topics,
    assessments,
    materials: several(whole(0, 8), () => ({ courseId: courseId(), folderType: pick(FOLDERS) })),
    ratings: several(whole(0, 12), () => ({
      courseId: courseId(),
      topicId: `t${whole(0, 10)}`,
      understanding: pick(RATINGS)
    })),
    records: several(whole(0, 8), () => {
      const start = chance(0.4) ? around(NOW - lateWeeks * 7 * DAY) : NOW - whole(0, 90 * DAY);
      return {
        actualStartTimeMs: start,
        ...maybe(0.85, { actualEndTimeMs: pick([0, start, start - 5000, start + whole(0, 3 * HOUR)]) }),
        punctualityFlag: pick(PUNCTUALITY)
      };
    }),
    incidents: several(whole(0, 7), () => ({
      category: pick(INCIDENTS),
      occurredAtMs: incidentTime(),
      ...maybe(0.6, { voided: chance(0.2) })
    }))
  };
}

const startOfDay = (date) => {
  const [year, month, day] = date.split("-").map(Number);
  return new Date(year, month - 1, day).getTime();
};

const localDate = (ms) => {
  const d = new Date(ms);
  const twoDigits = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${twoDigits(d.getMonth() + 1)}-${twoDigits(d.getDate())}`;
};

// ---------- The two sets of answers ----------

/** Everything the current portal calculates for one case. */
function portalAnswers(c) {
  const standings = portal.computeCourseStandings(c.courses, c.topics, c.assessments, c.materials, c.ratings);
  return {
    standings,
    correlation: portal.computeHonestCorrelation(c.assessments, c.records, c.incidents),
    recentLates: portal.countRecentLates(c.records, c.lateWeeks),
    activeIncidents: portal
      .countActiveAgedIncidents(c.incidents, c.agingWeeks, c.windowWeeks, c.categories)
      .map((i) => i.occurredAtMs),
    report: portal.buildDescriptiveReportDraft(c.assignment, standings, c.records, c.ratings)
  };
}

/** The same case in the server's format: "late_15_plus" becomes "Late15Plus", and so on. */
function forServer(c) {
  const choice = (text) =>
    text && text.split("_").map((word) => word[0].toUpperCase() + word.slice(1)).join("");
  const moment = (ms) => new Date(ms).toISOString();
  return {
    ...c,
    now: moment(NOW),
    categories: c.categories.map(choice),
    topics: c.topics.map((t) => ({ ...t, latestUnderstanding: choice(t.latestUnderstanding) })),
    assessments: c.assessments.map((a) => ({ ...a, date: a.date || null })),
    materials: c.materials.map((m) => ({ courseId: m.courseId, folder: choice(m.folderType) })),
    ratings: c.ratings.map((r) => ({ ...r, understanding: choice(r.understanding) })),
    records: c.records.map((r) => ({
      actualStart: moment(r.actualStartTimeMs),
      actualEnd: r.actualEndTimeMs ? moment(r.actualEndTimeMs) : null,
      punctuality: choice(r.punctualityFlag)
    })),
    incidents: c.incidents.map((i) => ({
      category: choice(i.category),
      occurredAt: moment(i.occurredAtMs),
      voided: i.voided
    }))
  };
}

// ---------- Comparing ----------

/** Leaves only the calculated values. The portal also returns the records it was given. */
const calculatedOnly = (answer) => ({
  ...answer,
  standings: answer.standings.map(({ course, topics, assessments, materials, ...values }) => ({
    courseId: course.id,
    ...values
  }))
});

/** Compares two answers exactly and lists every difference. Returns how many values it compared. */
function compare(where, expected, actual, differences) {
  if (expected && actual && typeof expected === "object" && typeof actual === "object") {
    const names = new Set([...Object.keys(expected), ...Object.keys(actual)]);
    let count = 0;
    for (const name of names) count += compare(`${where}.${name}`, expected[name], actual[name], differences);
    return count;
  }
  if (expected !== actual) {
    differences.push(`${where}: portal ${JSON.stringify(expected)}, server ${JSON.stringify(actual)}`);
  }
  return 1;
}

function compareAll(label, portalList, serverList, differences) {
  // Through JSON first, so that both sides are plain data.
  const plain = (list) => JSON.parse(JSON.stringify(list.map(calculatedOnly)));
  return compare(label, plain(portalList), plain(serverList), differences);
}

/** Made-up cases for one time zone, with the portal's answers. */
function prepare(timeZone, count, seed) {
  process.env.TZ = timeZone;
  const actualZone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  if (actualZone !== timeZone) throw new Error(`Could not switch to ${timeZone}; still in ${actualZone}.`);
  Date.now = () => NOW;
  const random = repeatableRandom(seed);
  const cases = Array.from({ length: count }, () => makeCase(random));
  return { cases, expected: cases.map(portalAnswers) };
}

function main() {
  const here = path.dirname(fileURLToPath(import.meta.url));
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), "compare-with-portal-"));
  const program = path.join(temp, "program");
  execFileSync("dotnet", ["build", here, "-c", "Release", "-o", program, "--nologo", "-v", "quiet"], { stdio: "inherit" });

  const differences = [];
  let caseCount = 0;
  let valueCount = 0;
  TIME_ZONES.forEach((timeZone, i) => {
    const { cases, expected } = prepare(timeZone, CASES_PER_ZONE, i + 1);
    const casesFile = path.join(temp, `cases-${i}.json`);
    const answersFile = path.join(temp, `answers-${i}.json`);
    fs.writeFileSync(casesFile, JSON.stringify(cases.map(forServer)));
    execFileSync("dotnet", [path.join(program, "CompareWithPortal.dll"), casesFile, answersFile, timeZone], { stdio: "inherit" });

    caseCount += cases.length;
    valueCount += compareAll(timeZone, expected, JSON.parse(fs.readFileSync(answersFile, "utf8")), differences);
  });
  fs.rmSync(temp, { recursive: true });

  const summary = `${caseCount} made-up cases in ${TIME_ZONES.length} time zones, ${valueCount} answers compared, ${differences.length} different.`;
  const onGitHub = Boolean(process.env.GITHUB_ACTIONS);
  if (differences.length > 0) {
    console.log(differences.slice(0, 20).join("\n"));
    console.log(onGitHub ? `::error title=Comparison::${summary}` : summary);
    process.exitCode = 1;
  } else {
    console.log(onGitHub ? `::notice title=Comparison::${summary}` : summary);
  }
}

main();
