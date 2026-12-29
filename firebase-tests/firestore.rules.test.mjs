import { after, before, beforeEach, describe, it } from "node:test";
import fs from "node:fs";
import path from "node:path";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment
} from "@firebase/rules-unit-testing";
import {
  deleteDoc,
  doc,
  getDoc,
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
    projectId: "clingy-rules-test",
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

    // Member B edits start time to 20:00 (rev 1 -> 2)
    await assertSucceeds(setDoc(refB, movieNight({ start: "20:00", revision: 2, updatedAt: 2000 })));
    // Member A completes (rev 2 -> 3)
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", completed: true, revision: 3, updatedAt: 3000 })));
    // Member B reopens (rev 3 -> 4)
    await assertSucceeds(setDoc(refB, movieNight({ start: "20:00", completed: false, revision: 4, updatedAt: 4000 })));
    // Member A soft-deletes (rev 4 -> 5)
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", completed: false, revision: 5, updatedAt: 5000, deletedAt: 5000 })));
  });

  it("enforces optimistic concurrency and rejects updates after concurrent delete or hard delete", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const refA = doc(dbA, "activities", "act-2");
    const refB = doc(dbB, "activities", "act-2");

    await assertSucceeds(setDoc(refA, movieNight()));
    // A edits time rev 1 -> 2
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", revision: 2, updatedAt: 2000 })));
    // B tries to complete from stale rev 1 (sending revision 2) -> rejected
    await assertFails(setDoc(refB, movieNight({ completed: true, revision: 2, updatedAt: 2100 })));
    // Hard delete is always denied
    await assertFails(deleteDoc(refA));
    // A soft-deletes rev 2 -> 3
    await assertSucceeds(setDoc(refA, movieNight({ start: "20:00", revision: 3, updatedAt: 3000, deletedAt: 3000 })));
    // B cannot overwrite a soft-deleted activity even with revision 4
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
    // Changing createdBy on update is rejected
    await assertFails(setDoc(doc(dbB, "activities", "act-5"), movieNight({ createdBy: MEMBER_B, revision: 2 })));
    // Injecting unknown participant on update is rejected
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

    // Backward-compatible minimal doc without names or updatedAt
    await assertSucceeds(setDoc(homeRefA, { sinceDate: null, zoneId: "America/Fortaleza" }));
    // Full doc with real names and timestamp
    await assertSucceeds(setDoc(homeRefB, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [MEMBER_A]: "PersonA", [MEMBER_B]: "PersonB" },
      updatedAt: 1000
    }));
    await assertSucceeds(getDoc(homeRefA));

    // Invalid date format
    await assertFails(setDoc(homeRefA, { sinceDate: "08/09/2024", zoneId: "America/Fortaleza" }));
    // Unknown member key in names map
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      names: { [THIRD_USER]: "Intruder" }
    }));
    // Blank or overly long display name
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
    // Unknown field
    await assertFails(setDoc(homeRefA, {
      sinceDate: "2024-09-08",
      zoneId: "America/Fortaleza",
      extra: true
    }));
    // Delete denied
    await assertFails(deleteDoc(homeRefA));
  });

  it("restricts preferences/{uid} strictly to its owner and validates FCM fields", async () => {
    const dbA = memberDb(MEMBER_A);
    const dbB = memberDb(MEMBER_B);
    const dbThird = memberDb(THIRD_USER);

    const prefAA = doc(dbA, "preferences", MEMBER_A);
    const prefBA = doc(dbB, "preferences", MEMBER_A);
    const prefThirdA = doc(dbThird, "preferences", MEMBER_A);

    await assertSucceeds(setDoc(prefAA, { fcmToken: "synthetic-device-token-123", fcmUpdatedAt: 1000 }));
    await assertSucceeds(getDoc(prefAA));
    // Clearing token on sign-out
    await assertSucceeds(setDoc(prefAA, { fcmToken: null, fcmUpdatedAt: 2000 }));

    // Partner and third users cannot read or write owner's private preferences
    await assertFails(getDoc(prefBA));
    await assertFails(setDoc(prefBA, { fcmToken: "override", fcmUpdatedAt: 3000 }));
    await assertFails(getDoc(prefThirdA));
    await assertFails(setDoc(prefThirdA, { fcmToken: "override", fcmUpdatedAt: 3000 }));

    // Unknown field, blank token, or delete denied
    await assertFails(setDoc(prefAA, { fcmToken: "abc", fcmUpdatedAt: 3000, extra: true }));
    await assertFails(setDoc(prefAA, { fcmToken: "", fcmUpdatedAt: 3000 }));
    await assertFails(deleteDoc(prefAA));
  });
});
