import { describe, it } from "node:test";
import assert from "node:assert/strict";
import {
  buildSilentSyncPayload,
  deriveRecipient,
  validateIdTokenClaims
} from "../src/firebase.ts";
import {
  createAccessTokenCache,
  createIsolateDedupe,
  createIsolateRateLimiter,
  createMembersCache,
  handleRelayRequest
} from "../src/index.ts";

const ENV = {
  FIREBASE_PROJECT_ID: "clingy-test",
  FIREBASE_CLIENT_EMAIL: "svc@clingy-test.iam.gserviceaccount.com",
  FIREBASE_PRIVATE_KEY: "unused-in-mock"
};

function createDeps(overrides = {}, notifyAffection = true) {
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
          JSON.stringify({ fields: { notifyAffection: { booleanValue: notifyAffection }, fcmToken: { stringValue: "tok-b-synthetic" } } }),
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

  it("respects the recipient gesture opt-out", async () => {
    const { deps, sentPayloads } = createDeps({}, false);
    const makeReq = () =>
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "gesture:00000000-0000-0000-0000-000000000001", kind: "gesture" })
      });

    const first = await handleRelayRequest(makeReq(), ENV, deps);
    assert.deepEqual(await first.json(), { status: "skipped" });
    assert.equal(sentPayloads.length, 0);
  });

  it("relays gesture kind silently with zero private payload and deduplicates eventId", async () => {
    const { deps, sentPayloads } = createDeps();
    const makeReq = () =>
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "gesture:00000000-0000-0000-0000-000000000001", kind: "gesture" })
      });

    const first = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(first.status, 200);
    assert.deepEqual(await first.json(), { status: "sent" });
    assert.equal(sentPayloads.length, 1);

    const msg = sentPayloads[0].message;
    assert.equal(msg.token, "tok-b-synthetic");
    assert.equal(msg.android.priority, "HIGH");
    assert.equal(msg.data.kind, "gesture");
    assert.equal(msg.data.eventId, "gesture:00000000-0000-0000-0000-000000000001");
    assert.equal(msg.notification, undefined);

    const second = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(second.status, 200);
    assert.deepEqual(await second.json(), { status: "deduplicated" });
    assert.equal(sentPayloads.length, 1);
  });
});

describe("private APK updates", () => {
  const env = { ...ENV, GITHUB_REPOSITORY: "example/app", GITHUB_RELEASE_TOKEN: "fixture" };
  const digest = "a".repeat(64);
  const request = (path = "", user = "valid-a") => new Request("https://example.test/updates" + path, {
    headers: { Authorization: "Bearer " + user }
  });
  const release = (version, suffix = "release") => ({
    tag_name: "v" + version, prerelease: true, draft: false,
    assets: [{ id: 5, name: "clingy-" + version + "-" + suffix + ".apk", size: 3,
      digest: "sha256:" + digest, state: "uploaded" }]
  });
  function setup(releases, location = "https://release-assets.githubusercontent.com/example") {
    const base = createDeps();
    return createDeps({ fetchFn: async (url, init) => {
      if (String(url).includes("firestore.googleapis.com")) return base.deps.fetchFn(url, init);
      if (String(url).startsWith("https://api.github.com/")) {
        assert.equal(init.redirect, "manual");
        assert.equal(init.headers.Authorization, "Bearer fixture");
        if (String(url).endsWith("/assets/5")) return Response.redirect(location);
        return Response.json(releases);
      }
      assert.equal(String(url), location);
      assert.equal(init.headers, undefined);
      return new Response("apk");
    }}).deps;
  }

  it("authenticates membership before contacting GitHub", async () => {
    const { deps } = createDeps();
    for (const [user, status] of [["bad", 401], ["valid-third", 403], ["valid-a", 503]]) {
      assert.equal((await handleRelayRequest(request("/apk", user), ENV, deps)).status, status);
    }
  });
  it("selects a signed release by version, never a draft, debug or unsigned APK", async () => {
    const deps = setup([release("0.9.0"), release("0.10.0"), release("0.11.0", "debug"),
      release("0.12.0", "release-unsigned"), { ...release("0.13.0"), draft: true }]);
    const metadata = await handleRelayRequest(request(), env, deps);
    assert.equal((await metadata.json()).code, 100000);
    assert.equal((await handleRelayRequest(request("/apk?sha256=old"), env, setup([release("0.10.0")]))).status, 409);
    const apk = await handleRelayRequest(request("/apk?sha256=" + digest), env, deps);
    assert.equal(await apk.text(), "apk");
    assert.equal(apk.headers.get("cache-control"), "private, no-store");
  });
  it("rejects untrusted redirects and handles an empty channel", async () => {
    assert.equal((await handleRelayRequest(request(), env, setup([]))).status, 204);
    const deps = setup([release("0.4.0")], "https://example.org/asset");
    assert.equal((await handleRelayRequest(request("/apk?sha256=" + digest), env, deps)).status, 502);
  });

  it("rejects redirect URLs with credentials or non-443 ports and adds nosniff header", async () => {
    for (const bad of [
      "https://user:pass@release-assets.githubusercontent.com/asset",
      "https://release-assets.githubusercontent.com:8443/asset"
    ]) {
      const res = await handleRelayRequest(request("/apk?sha256=" + digest), env, setup([release("0.4.0")], bad));
      assert.equal(res.status, 502);
      assert.equal(res.headers.get("x-content-type-options"), "nosniff");
      assert.equal(res.headers.get("cache-control"), "private, no-store");
    }
    const okRes = await handleRelayRequest(request(), env, setup([release("0.4.0")]));
    assert.equal(okRes.status, 200);
    assert.equal(okRes.headers.get("x-content-type-options"), "nosniff");
  });
});

describe("Worker security hardening", () => {
  it("sets nosniff and no-store headers on JSON responses", async () => {
    const { deps } = createDeps();
    const res = await handleRelayRequest(new Request("https://relay.example/health"), ENV, deps);
    assert.equal(res.status, 200);
    assert.equal(res.headers.get("x-content-type-options"), "nosniff");
    assert.equal(res.headers.get("cache-control"), "private, no-store");
  });

  it("rejects oversized /notify bodies by UTF-8 bytes and Content-Length", async () => {
    const { deps, sentPayloads } = createDeps();
    const bigMultiByte = JSON.stringify({ eventId: "é".repeat(600), kind: "agenda" });
    assert.ok(bigMultiByte.length < 1024);
    assert.ok(new TextEncoder().encode(bigMultiByte).byteLength > 1024);

    const resUtf8 = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: bigMultiByte
      }),
      ENV,
      deps
    );
    assert.equal(resUtf8.status, 413);
    assert.equal(sentPayloads.length, 0);

    const resHeader = await handleRelayRequest(
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: {
          Authorization: "Bearer valid-a",
          "Content-Type": "application/json",
          "Content-Length": "2048"
        },
        body: JSON.stringify({ eventId: "small", kind: "agenda" })
      }),
      ENV,
      deps
    );
    assert.equal(resHeader.status, 413);
    assert.equal(sentPayloads.length, 0);
  });

  it("caches OAuth tokens and shared/access members across requests until expiry", async () => {
    let mintCalls = 0;
    const getToken = createAccessTokenCache(async (_email, _key, _fetchFn, nowSec) => {
      mintCalls += 1;
      return { token: `tok-${mintCalls}`, expiresAtSec: nowSec + 3000 };
    });
    assert.equal(await getToken(ENV, fetch, 1000), "tok-1");
    assert.equal(await getToken(ENV, fetch, 3999), "tok-1");
    assert.equal(mintCalls, 1);
    assert.equal(await getToken(ENV, fetch, 4000), "tok-2");
    assert.equal(mintCalls, 2);

    let accessFetches = 0;
    const getMembers = createMembersCache(60);
    const mockFetch = async () => {
      accessFetches += 1;
      return Response.json({
        fields: { members: { arrayValue: { values: [{ stringValue: "uid-a" }, { stringValue: "uid-b" }] } } }
      });
    };
    assert.deepEqual((await getMembers(ENV, "tok-1", mockFetch, 1000, () => {})).members, ["uid-a", "uid-b"]);
    assert.deepEqual((await getMembers(ENV, "tok-1", mockFetch, 1059, () => {})).members, ["uid-a", "uid-b"]);
    assert.equal(accessFetches, 1);
    assert.deepEqual((await getMembers(ENV, "tok-1", mockFetch, 1060, () => {})).members, ["uid-a", "uid-b"]);
    assert.equal(accessFetches, 2);
  });

  it("enforces isolate-local rate limiting and deduplication without Cache API", () => {
    const rl = createIsolateRateLimiter(60, 2);
    assert.equal(rl("uid-a", 100), true);
    assert.equal(rl("uid-a", 101), true);
    assert.equal(rl("uid-a", 102), false);
    assert.equal(rl("uid-a", 120), true);

    const dedupe = createIsolateDedupe(300);
    assert.equal(dedupe("evt-1", 100), false);
    assert.equal(dedupe("evt-1", 399), true);
    assert.equal(dedupe("evt-1", 400), false);
  });

  it("unmarks dedupe on retryable 502 failures so client retry succeeds", async () => {
    const seen = new Set();
    let fcmAttempts = 0;
    const { deps, sentPayloads } = createDeps({
      checkAndMarkDedupe: async (eventId) => {
        if (seen.has(eventId)) return true;
        seen.add(eventId);
        return false;
      },
      unmarkDedupe: async (eventId) => {
        seen.delete(eventId);
      },
      fetchFn: async (url, init) => {
        const target = String(url);
        if (target.endsWith("/shared/access")) {
          return Response.json({
            fields: { members: { arrayValue: { values: [{ stringValue: "uid-a" }, { stringValue: "uid-b" }] } } }
          });
        }
        if (target.includes("/preferences/uid-b")) {
          return Response.json({
            fields: { fcmToken: { stringValue: "tok-b-synthetic" } }
          });
        }
        if (target.endsWith("/messages:send")) {
          fcmAttempts += 1;
          if (fcmAttempts === 1) return new Response("unavailable", { status: 503 });
          sentPayloads.push(JSON.parse(init.body));
          return Response.json({ name: "projects/clingy-test/messages/1" });
        }
        return new Response("not found", { status: 404 });
      }
    });
    const makeReq = () =>
      new Request("https://relay.example/notify", {
        method: "POST",
        headers: { Authorization: "Bearer valid-a", "Content-Type": "application/json" },
        body: JSON.stringify({ eventId: "evt-retry-502", kind: "agenda" })
      });

    const first = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(first.status, 502);
    assert.equal(sentPayloads.length, 0);

    const second = await handleRelayRequest(makeReq(), ENV, deps);
    assert.equal(second.status, 200);
    assert.deepEqual(await second.json(), { status: "sent" });
    assert.equal(sentPayloads.length, 1);
  });
});
