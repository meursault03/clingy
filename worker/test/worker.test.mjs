import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  buildSilentSyncPayload,
  deriveRecipient,
  validateIdTokenClaims
} from "../src/firebase.ts";
import { handleRelayRequest } from "../src/index.ts";

const ENV = {
  FIREBASE_PROJECT_ID: "clingy-test",
  FIREBASE_CLIENT_EMAIL: "svc@clingy-test.iam.gserviceaccount.com",
  FIREBASE_PRIVATE_KEY: "unused-in-mock"
};

function createDeps(overrides = {}) {
  const seen = new Set();
  const counts = new Map();
  const sentPayloads = [];
  const logs = [];

  const deps = {
    fetchFn: async (url, init) => {
      const target = String(url);
      if (target.endsWith("/shared/access")) {
        return new Response(
          JSON.stringify({
            fields: {
              members: {
                arrayValue: {
                  values: [{ stringValue: "uid-a" }, { stringValue: "uid-b" }]
                }
              }
            }
          }),
          { status: 200 }
        );
      }
      if (target.includes("/preferences/uid-b")) {
        return new Response(
          JSON.stringify({ fields: { fcmToken: { stringValue: "tok-b-synthetic" } } }),
          { status: 200 }
        );
      }
      if (target.endsWith("/messages:send")) {
        sentPayloads.push(JSON.parse(init.body));
        return new Response(JSON.stringify({ name: "projects/clingy-test/messages/1" }), { status: 200 });
      }
      return new Response("not found", { status: 404 });
    },
    nowMs: () => 1_700_000_000_000,
    verifyToken: async (token) => (token === "valid-a" ? "uid-a" : token === "valid-third" ? "uid-third" : null),
    getAccessToken: async () => "oauth-synthetic",
    checkAndMarkDedupe: async (eventId) => {
      if (seen.has(eventId)) return true;
      seen.add(eventId);
      return false;
    },
    checkRateLimit: async (uid) => {
      const next = (counts.get(uid) ?? 0) + 1;
      counts.set(uid, next);
      return next <= 2;
    },
    log: (entry) => logs.push(entry),
    ...overrides
  };

  return { deps, sentPayloads, logs };
}

describe("Worker relay ADR 03", () => {
  it("validates token claims and rejects anonymous, expired, or wrong audience", () => {
    const base = {
      aud: "clingy-test",
      iss: "https://securetoken.google.com/clingy-test",
      sub: "uid-a",
      iat: 100,
      exp: 500,
      firebase: { sign_in_provider: "google.com" }
    };
    assert.equal(validateIdTokenClaims(base, "clingy-test", 200), "uid-a");
    assert.equal(validateIdTokenClaims({ ...base, aud: "other" }, "clingy-test", 200), null);
    assert.equal(validateIdTokenClaims({ ...base, exp: 199 }, "clingy-test", 200), null);
    assert.equal(
      validateIdTokenClaims({ ...base, firebase: { sign_in_provider: "anonymous" } }, "clingy-test", 200),
      null
    );
  });

  it("sends silent normal-priority FCM signal to partner with zero private data and deduplicates", async () => {
    const { deps, sentPayloads, logs } = createDeps();
    const makeReq = () =>
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-1", kind: "agenda" })
      });

    const first = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(first.status, 200);
    assert.deepEqual(await first.json(), { status: "sent" });
    assert.equal(sentPayloads.length, 1);

    const msg = sentPayloads[0].message;
    assert.equal(msg.token, "tok-b-synthetic");
    assert.equal(msg.android.priority, "NORMAL");
    assert.deepEqual(Object.keys(msg.data).sort(), ["eventId", "kind", "sentAt", "type"]);
    assert.equal(msg.notification, undefined);
    // Ensure logs contain no tokens or UIDs
    assert.equal(JSON.stringify(logs).includes("tok-b-synthetic"), false);
    assert.equal(JSON.stringify(logs).includes("uid-"), false);

    // Duplicate eventId returns 200 deduplicated without sending a second FCM
    const second = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(second.status, 200);
    assert.deepEqual(await second.json(), { status: "deduplicated" });
    assert.equal(sentPayloads.length, 1);
  });

  it("rejects unauthorized third user and enforces rate limit", async () => {
    const { deps, sentPayloads } = createDeps();
    const thirdRes = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-third", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-3", kind: "agenda" })
      }),
      ENV,
      deps
    );
    assert.equal(thirdRes.status, 403);
    assert.equal(sentPayloads.length, 0);

    // First two calls from uid-a pass rate limit; 3rd returns 429
    const r1 = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-a1", kind: "agenda" })
      }),
      ENV,
      deps
    );
    const r2 = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-a2", kind: "home" })
      }),
      ENV,
      deps
    );
    const r3 = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-a3", kind: "home" })
      }),
      ENV,
      deps
    );
    assert.equal(r1.status, 200);
    assert.equal(r2.status, 200);
    assert.equal(r3.status, 429);
  });

  it("derives recipient strictly from two-member list and omits private payload", () => {
    assert.equal(deriveRecipient(["uid-a", "uid-b"], "uid-a"), "uid-b");
    assert.equal(deriveRecipient(["uid-a", "uid-b"], "uid-third"), null);
    assert.equal(deriveRecipient(["uid-a"], "uid-a"), null);
    const payload = buildSilentSyncPayload("tok", "e1", "agenda", 123);
    assert.equal(payload.message.data.type, "sync");
  });
});
