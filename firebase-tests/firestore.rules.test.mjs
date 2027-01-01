import { after, before, beforeEach, describe, it } from "node:test";
import fs from "node:fs";
import path from "node:path";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment
} from "@firebase/rules-unit-testing";
import {
  collectionGroup,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc
} from "firebase/firestore";

const MEMBER_A = "uid-member-a";
const MEMBER_B = "uid-member-b";
const THIRD_USER = "uid-third-user";
const UNKNOWN_PARTICIPANT = "uid-unknown-person";

const RULES_PATH = path.resolve(import.meta.dirname, "..", "firestore.rules");

function movieNight(overrides = {}) {
  return {
    title: "Movie night",
    createdBy: MEMBER_A,
    participants: [MEMBER_A, MEMBER_B],
    date: "2030-01-01",
    start: "19:30",
    endDate: null,
    end: null,
    zoneId: "America/Fortaleza",
    completed: false,
    revision: 1,
    updatedAt: 1000,
    deletedAt: null,
    ...overrides
  };
}

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: "demo-clingy",
    firestore: {
      rules: fs.readFileSync(RULES_PATH, "utf8"),
      host: "127.0.0.1",
      port: 8080
    }
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await setDoc(doc(db, "shared", "access"), {
      members: [MEMBER_A, MEMBER_B]
    });
  });
});

after(async () => {
  await testEnv.cleanup();
});

function memberDb(uid) {
  return testEnv.authenticatedContext(uid, {
    firebase: { sign_in_provider: "google.com" }
  }).firestore();
}

function anonymousDb() {
  return testEnv.authenticatedContext("uid-anon", {
    firebase: { sign_in_provider: "anonymous" }
  }).firestore();
}

describe("Firestore security rules", () => {
  it("allows authorized members to create, read, edit, complete, reopen, and soft-delete Movie night", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);

    await assertSucceeds(getDoc(doc(dbA, "shared", "access")));
    await assertSucceeds(getDoc(doc(dbB, "shared", "access")));

    const refA = doc(dbA, "activities", "act-1");
    const refB = doc(dbB, "activities", "act-1");

    await assertSucceeds(setDoc(refA, movieNight()));
    await assertSucceeds(getDoc(refB));

    await assertSucceeds(setDoc(refB, movieNight({ start: "20:00", revision: 2, updatedAt: 2000 })));
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", completed: true, revision: 3, updatedAt: 3000 })));
    await assertSucceeds(setDoc(refB, movieNight({ start: "20:00", completed: false, revision: 4, updatedAt: 4000 })));
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", completed: false, revision: 5, updatedAt: 5000, deletedAt: 5000 })));
  });

  it("enforces optimistic concurrency and rejects updates after concurrent delete or hard delete", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const refA = doc(dbA, "activities", "act-2");
    const refB = doc(dbB, "activities", "act-2");

    await assertSucceeds(setDoc(refA, movieNight()));
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", revision: 2, updatedAt: 2000 })));
    await assertFails(setDoc(refB, movieNight({ completed: true, revision: 2, updatedAt: 2100 })));
    await assertFails(deleteDoc(refA));
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", revision: 3, updatedAt: 3000, deletedAt: 3000 })));
    await assertFails(setDoc(refB, movieNight({ title: "Resurrected", revision: 4, updatedAt: 4000, deletedAt: null })));
  });

  it("denies unauthenticated, anonymous, and third authenticated users on all paths", async () => {
    const dbA = memberDb(MEMBER_A);
    await assertSucceeds(setDoc(doc(dbA, "activities", "act-3"), movieNight()));

    const unauth = testEnv.unauthenticatedContext().firestore();
    const anon = anonymousDb();
    const third = memberDb(THIRD_USER);

    for (const db of [unauth, anon, third]) {
      await assertFails(getDoc(doc(db, "shared", "access")));
      await assertFails(getDoc(doc(db, "activities", "act-3")));
      await assertFails(getDocs(collectionGroup(db, "exceptions")));
      await assertFails(setDoc(doc(db, "activities", "act-4"), movieNight({ createdBy: THIRD_USER })));
      await assertFails(getDoc(doc(db, "shared", "home")));
      await assertFails(setDoc(doc(db, "other", "doc"), { x: 1 }));
    }
  });

  it("rejects unknown or duplicate participants, immutable author changes, and unknown fields", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);

    await assertFails(setDoc(doc(dbA, "activities", "bad-p1"), movieNight({ participants: [UNKNOWN_PARTICIPANT] })));
    await assertFails(setDoc(doc(dbA, "activities", "bad-p2"), movieNight({ participants: [MEMBER_A, UNKNOWN_PARTICIPANT] })));
    await assertFails(setDoc(doc(dbA, "activities", "bad-dup"), movieNight({ participants: [MEMBER_A, MEMBER_A] })));
    await assertFails(setDoc(doc(dbA, "activities", "bad-extra"), movieNight({ extra: true })));
    await assertFails(setDoc(doc(dbA, "activities", "bad-time"), movieNight({ start: null, end: "21:00" })));

    await assertSucceeds(setDoc(doc(dbA, "activities", "act-5"), movieNight()));
    await assertFails(setDoc(doc(dbB, "activities", "act-5"), movieNight({ createdBy: MEMBER_B, revision: 2 })));
    await assertFails(setDoc(doc(dbB, "activities", "act-5"), movieNight({ participants: [UNKNOWN_PARTICIPANT], revision: 2 })));
  });

  it("denies attempts to modify permissions even by authorized members", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbThird = memberDb(THIRD_USER);

    await assertFails(setDoc(doc(dbA, "shared", "access"), { members: [MEMBER_A, THIRD_USER] }));
    await assertFails(updateDoc(doc(dbA, "shared", "access"), { members: [MEMBER_A, MEMBER_B, THIRD_USER] }));
    await assertFails(deleteDoc(doc(dbA, "shared", "access")));
    await assertFails(setDoc(doc(dbThird, "shared", "access"), { members: [THIRD_USER, MEMBER_A] }));
  });

  it("validates shared/home sinceDate, zoneId, and member display names", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const homeRefA = doc(dbA, "shared", "home");
    const homeRefB = doc(dbB, "shared", "home");

    await assertSucceeds(setDoc(homeRefA, { sinceDate: null, zoneId: "America/Fortaleza" }));
    await assertSucceeds(setDoc(homeRefB, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [MEMBER_A]: "PersonA", [MEMBER_B]: "PersonB" },
      updatedAt: 1000
    }));
    await assertSucceeds(getDoc(homeRefA));

    await assertFails(setDoc(homeRefA, { sinceDate: "08/09/2024", zoneId: "America/Fortaleza" }));
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [THIRD_USER]: "Intruder" }
    }));
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [MEMBER_A]: "   " }
    }));
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [MEMBER_A]: "x".repeat(41) }
    }));
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      extra: true
    }));
    await assertFails(deleteDoc(homeRefA));
  });

  it("validates recurring activities (0.3.0) while keeping 0.2.0 docs readable and writable", async () => {
    const dbA = memberDb(MEMBER_A);

    // 0.2.0 doc without repeat remains valid
    await assertSucceeds(setDoc(doc(dbA, "activities", "v02-doc"), movieNight()));

    // Valid weekly Mon/Wed recurrence
    await assertSucceeds(setDoc(doc(dbA, "activities", "rec-weekly"), movieNight({
      date: "2030-03-04",
      repeat: {
        frequency: "WEEKLY",
        interval: 1,
        weekdays: ["MONDAY", "WEDNESDAY"],
        until: "2030-06-28"
      }
    })));

    const weekly = doc(dbA, "activities", "rec-weekly");
    await assertFails(setDoc(weekly, movieNight({ revision: 2, completed: true })));
    await assertSucceeds(setDoc(weekly, movieNight({ revision: 2, repeat: null })));
    await assertSucceeds(setDoc(weekly, movieNight({ revision: 3 })));

    // Repeat without start date rejected
    await assertFails(setDoc(doc(dbA, "activities", "bad-rec-date"), movieNight({
      date: null,
      repeat: { frequency: "DAILY", interval: 1, weekdays: [], until: null }
    })));
    // Zero interval rejected
    await assertFails(setDoc(doc(dbA, "activities", "bad-rec-int"), movieNight({
      repeat: { frequency: "DAILY", interval: 0, weekdays: [], until: null }
    })));
    // Weekly with empty weekdays rejected
    await assertFails(setDoc(doc(dbA, "activities", "bad-rec-wd"), movieNight({
      repeat: { frequency: "WEEKLY", interval: 1, weekdays: [], until: null }
    })));
    // Until before start date rejected
    await assertFails(setDoc(doc(dbA, "activities", "bad-rec-until"), movieNight({
      date: "2030-03-10",
      repeat: { frequency: "DAILY", interval: 1, weekdays: [], until: "2030-03-01" }
    })));
  });

  it("keeps individual tasks visible but only their assignee can write", async () => {
    const a = memberDb(MEMBER_A);
    const b = memberDb(MEMBER_B);
    const own = doc(b, "activities", "practice");
    const other = doc(a, "activities", "practice");
    const task = movieNight({ participants: [MEMBER_B], repeat: {
      frequency: "DAILY", interval: 1, weekdays: [], until: null
    } });
    await assertSucceeds(setDoc(other, task));
    await assertSucceeds(getDoc(other));
    for (const patch of [{ completed: true }, { title: "Edit" }, { deletedAt: 1000 },
      { participants: [MEMBER_A, MEMBER_B] }]) {
      await assertFails(setDoc(other, { ...task, ...patch, revision: 2 }));
    }
    const ex = { activityId: "practice", originalDate: task.date, skipped: false, completed: true,
      override: null, revision: 1, updatedAt: 1000 };
    await assertFails(setDoc(doc(other, "exceptions", task.date), ex));
    await assertSucceeds(setDoc(doc(own, "exceptions", task.date), ex));
    await assertFails(setDoc(doc(other, "exceptions", task.date), { ...ex, revision: 2, completed: false }));
    await assertSucceeds(setDoc(own, { ...task, revision: 2, title: "Edit" }));
  });

  it("validates recurrence exceptions subcollection, collectionGroup read, and optimistic revisions", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const dbThird = memberDb(THIRD_USER);

    await assertSucceeds(setDoc(doc(dbA, "activities", "series-1"), movieNight({
      date: "2030-03-04",
      repeat: { frequency: "WEEKLY", interval: 1, weekdays: ["MONDAY", "WEDNESDAY"], until: "2030-06-28" }
    })));

    const exRefA = doc(dbA, "activities", "series-1", "exceptions", "2030-03-06");
    const exRefB = doc(dbB, "activities", "series-1", "exceptions", "2030-03-06");
    const exDoc = {
      activityId: "series-1",
      originalDate: "2030-03-06",
      skipped: false,
      completed: true,
      override: null,
      revision: 1,
      updatedAt: 1000
    };

    await assertSucceeds(setDoc(exRefA, exDoc));
    await assertSucceeds(getDoc(exRefB));
    await assertSucceeds(getDocs(collectionGroup(dbB, "exceptions")));
    await assertFails(getDoc(doc(dbThird, "activities", "series-1", "exceptions", "2030-03-06")));

    // Update with moved override requires revision increment
    await assertSucceeds(setDoc(exRefB, {
      ...exDoc,
      completed: false,
      override: {
        title: "Moved lecture",
        participants: [MEMBER_A, MEMBER_B],
        date: "2030-03-07",
        start: "18:00",
        endDate: null,
        end: null
      },
      revision: 2,
      updatedAt: 2000
    }));

    // Stale revision rejected
    await assertFails(setDoc(exRefA, { ...exDoc, revision: 2, updatedAt: 2100 }));
    // Mismatched activityId rejected
    await assertFails(setDoc(doc(dbA, "activities", "series-1", "exceptions", "2030-03-11"), {
      ...exDoc,
      activityId: "other-series",
      originalDate: "2030-03-11"
    }));
    // Hard delete denied
    await assertFails(deleteDoc(exRefA));
  });

  it("restricts preferences/{uid} strictly to its owner and validates FCM + notification preferences", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const dbThird = memberDb(THIRD_USER);

    const prefAA = doc(dbA, "preferences", MEMBER_A);
    const prefBA = doc(dbB, "preferences", MEMBER_A);
    const prefThirdA = doc(dbThird, "preferences", MEMBER_A);

    await assertSucceeds(setDoc(prefAA, { fcmToken: "synthetic-device-token-123", fcmUpdatedAt: 1000 }));
    await assertSucceeds(getDoc(prefAA));
    // Owner notification prefs merge alongside FCM token
    await assertSucceeds(setDoc(prefAA, {
      notifyCreate: true,
      notifyComplete: false,
      notifyTogetherEdit: true,
      remindersEnabled: true,
      dailySummaryEnabled: true,
      dailySummaryTime: "08:30",
      notifyAffection: true,
      defaultReminderMinutes: 30,
      hideLockScreenDetails: true,
      activityReminders: { "act-1": 10 },
      prefsUpdatedAt: 1500
    }, { merge: true }));
    await assertSucceeds(setDoc(prefAA, { fcmToken: null, fcmUpdatedAt: 2000 }, { merge: true }));

    await assertFails(setDoc(prefAA, { fcmToken: null, fcmUpdatedAt: 3000 }));
    await assertFails(setDoc(prefAA, { dailySummaryTime: "25:00" }, { merge: true }));
    await assertSucceeds(setDoc(prefAA, { activityReminders: { "act-2": 15 } },
      { mergeFields: ["activityReminders"] }));
    const stored = (await getDoc(prefAA)).data();
    if ("act-1" in stored.activityReminders || stored.fcmToken !== null || !stored.notifyCreate) {
      throw new Error("Replacing reminder map must retain token and settings only");
    }

    // Partner and third users cannot read or write owner's private preferences
    await assertFails(getDoc(prefBA));
    await assertFails(setDoc(prefBA, { remindersEnabled: false, prefsUpdatedAt: 3000 }, { merge: true }));
    await assertFails(getDoc(prefThirdA));
    await assertFails(setDoc(prefThirdA, { fcmToken: "override", fcmUpdatedAt: 3000 }));

    // Invalid fields rejected
    await assertFails(setDoc(prefAA, { fcmToken: "abc", fcmUpdatedAt: 3000, extra: true }));
    await assertFails(setDoc(prefAA, { fcmToken: "", fcmUpdatedAt: 3000 }));
    await assertFails(setDoc(prefAA, { dailySummaryTime: "8:30", prefsUpdatedAt: 3000 }, { merge: true }));
    await assertFails(setDoc(prefAA, { defaultReminderMinutes: -5, prefsUpdatedAt: 3000 }, { merge: true }));
    await assertFails(deleteDoc(prefAA));
  });

  it("authorizes gestures/{id} strictly between couple members, validates schema, and blocks mutation/replay", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const dbThird = memberDb(THIRD_USER);

    const hugRefA = doc(dbA, "gestures", "g-hug-1");
    const pokeRefA = doc(dbA, "gestures", "g-poke-1");
    const surpriseRefA = doc(dbA, "gestures", "g-surprise-1");
    const goodnightRefA = doc(dbA, "gestures", "g-goodnight-1");
    const cheerRefA = doc(dbA, "gestures", "g-cheer-1");

    await assertSucceeds(setDoc(hugRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "HUG",
      occurrenceRef: null,
      createdAt: 1000
    }));
    await assertSucceeds(setDoc(pokeRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "POKE",
      createdAt: 1001
    }));
    await assertSucceeds(setDoc(surpriseRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "SURPRISE",
      occurrenceRef: null,
      createdAt: 1002
    }));
    await assertSucceeds(setDoc(goodnightRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "GOODNIGHT",
      occurrenceRef: null,
      createdAt: 1003
    }));
    await assertSucceeds(setDoc(cheerRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "CHEER",
      occurrenceRef: "act-1:2030-01-10",
      createdAt: 1004
    }));

    // Partner can read
    await assertSucceeds(getDoc(doc(dbB, "gestures", "g-hug-1")));
    await assertSucceeds(getDoc(doc(dbB, "gestures", "g-cheer-1")));

    // Self-target rejected
    await assertFails(setDoc(doc(dbA, "gestures", "g-self"), {
      from: MEMBER_A,
      to: MEMBER_A,
      kind: "HUG",
      createdAt: 1005
    }));
    // Spoofed sender rejected
    await assertFails(setDoc(doc(dbA, "gestures", "g-spoof"), {
      from: MEMBER_B,
      to: MEMBER_A,
      kind: "HUG",
      createdAt: 1006
    }));
    // Invalid kind rejected
    await assertFails(setDoc(doc(dbA, "gestures", "g-bad-kind"), {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "WAVE",
      createdAt: 1007
    }));
    // CHEER requires non-blank occurrenceRef
    await assertFails(setDoc(doc(dbA, "gestures", "g-cheer-empty"), {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "CHEER",
      occurrenceRef: null,
      createdAt: 1008
    }));
    // Extra field rejected
    await assertFails(setDoc(doc(dbA, "gestures", "g-extra"), {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "POKE",
      extra: true,
      createdAt: 1009
    }));
    // Overwrite/update and delete denied (immutable, prevents replay/tampering)
    await assertFails(setDoc(hugRefA, {
      from: MEMBER_A,
      to: MEMBER_B,
      kind: "HUG",
      occurrenceRef: null,
      createdAt: 2000
    }));
    await assertFails(deleteDoc(hugRefA));

    // Third user denied read & write
    await assertFails(getDoc(doc(dbThird, "gestures", "g-hug-1")));
    await assertFails(setDoc(doc(dbThird, "gestures", "g-third"), {
      from: THIRD_USER,
      to: MEMBER_A,
      kind: "HUG",
      createdAt: 1010
    }));
  });
});
