import { appUpdate } from "./updates.ts";
import {
  buildSilentSyncPayload,
  deriveRecipient,
  extractFcmToken,
  extractMembers,
  type JwkKey,
  mintServiceAccountAccessToken,
  verifyFirebaseIdToken
} from "./firebase.ts";

export interface RelayEnv {
  GITHUB_RELEASE_TOKEN?: string;
  GITHUB_REPOSITORY?: string;
  FIREBASE_PROJECT_ID: string;
  FIREBASE_CLIENT_EMAIL: string;
  FIREBASE_PRIVATE_KEY: string;
}

export interface RelayDeps {
  fetchFn: typeof fetch;
  nowMs: () => number;
  verifyToken: (token: string, projectId: string, nowSec: number) => Promise<string | null>;
  getAccessToken: (env: RelayEnv, nowSec: number) => Promise<string>;
  checkAndMarkDedupe: (eventId: string) => Promise<boolean>;
  checkRateLimit: (uid: string, nowSec: number) => Promise<boolean>;
  log: (entry: Record<string, unknown>) => void;
}

const JWK_ENDPOINT =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const RATE_LIMIT_WINDOW_SEC = 60;
const RATE_LIMIT_MAX_PER_WINDOW = 30;
const DEDUPE_TTL_SEC = 300;
const ALLOWED_KINDS = new Set(["agenda", "home", "gesture"]);

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" }
  });
}

export async function handleRelayRequest(
  request: Request,
  env: RelayEnv,
  deps: RelayDeps
): Promise<Response> {
  const url = new URL(request.url);
  if (request.method === "GET" && url.pathname === "/health") {
    return json(200, { ok: true });
  }
  const update = request.method === "GET" && (url.pathname === "/updates" || url.pathname === "/updates/apk");
  if (!update && (request.method !== "POST" || url.pathname !== "/notify")) {
    return json(404, { error: "not_found" });
  }

  const authHeader = request.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return json(401, { error: "missing_bearer" });
  }
  const idToken = authHeader.slice("Bearer ".length).trim();
  const nowMs = deps.nowMs();
  const nowSec = Math.floor(nowMs / 1000);

  const callerUid = await deps.verifyToken(idToken, env.FIREBASE_PROJECT_ID, nowSec);
  if (!callerUid) {
    deps.log({ event: "auth_rejected" });
    return json(401, { error: "invalid_token" });
  }

  const allowed = await deps.checkRateLimit(callerUid, nowSec);
  if (!allowed) {
    deps.log({ event: "rate_limited" });
    return json(429, { error: "rate_limited" });
  }

  let accessToken: string;
  try {
    accessToken = await deps.getAccessToken(env, nowSec);
  } catch (err) {
    deps.log({ event: "oauth_error", detail: err instanceof Error ? err.message : "unknown" });
    return json(502, { error: "upstream_auth_failed" });
  }

  const firestoreBase = `https://firestore.googleapis.com/v1/projects/${env.FIREBASE_PROJECT_ID}/databases/(default)/documents`;
  const accessRes = await deps.fetchFn(`${firestoreBase}/shared/access`, {
    headers: { Authorization: `Bearer ${accessToken}` }
  });
  if (!accessRes.ok) {
    deps.log({ event: "access_lookup_failed", status: accessRes.status });
    return json(502, { error: "access_lookup_failed" });
  }
  const members = extractMembers(await accessRes.json());
  const recipientUid = members ? deriveRecipient(members, callerUid) : null;
  if (!recipientUid) {
    deps.log({ event: "unauthorized_member" });
    return json(403, { error: "forbidden" });
  }

  if (update) {
    try {
      return await appUpdate(url, env, deps.fetchFn);
    } catch {
      return json(502, { error: "update_unavailable" });
    }
  }

  let body: { eventId?: unknown; kind?: unknown };
  try {
    const raw = await request.text();
    if (raw.length > 1024) return json(413, { error: "payload_too_large" });
    body = JSON.parse(raw) as { eventId?: unknown; kind?: unknown };
  } catch {
    return json(400, { error: "invalid_json" });
  }

  const eventId = typeof body.eventId === "string" ? body.eventId.trim() : "";
  const kind = typeof body.kind === "string" ? body.kind.trim() : "";
  if (eventId.length < 1 || eventId.length > 128 || !ALLOWED_KINDS.has(kind)) {
    return json(400, { error: "invalid_fields" });
  }

  const duplicate = await deps.checkAndMarkDedupe(eventId);
  if (duplicate) {
    deps.log({ event: "duplicate_ignored", kind });
    return json(200, { status: "deduplicated" });
  }

  const prefRes = await deps.fetchFn(`${firestoreBase}/preferences/${encodeURIComponent(recipientUid)}`, {
    headers: { Authorization: `Bearer ${accessToken}` }
  });
  if (prefRes.status === 404) {
    deps.log({ event: "recipient_no_prefs", kind });
    return json(200, { status: "no_token" });
  }
  if (!prefRes.ok) {
    deps.log({ event: "prefs_lookup_failed", status: prefRes.status });
    return json(502, { error: "prefs_lookup_failed" });
  }
  const fcmToken = extractFcmToken(await prefRes.json());
  if (!fcmToken) {
    deps.log({ event: "recipient_no_token", kind });
    return json(200, { status: "no_token" });
  }

  const fcmPayload = buildSilentSyncPayload(fcmToken, eventId, kind, nowMs);
  const fcmRes = await deps.fetchFn(
    `https://fcm.googleapis.com/v1/projects/${env.FIREBASE_PROJECT_ID}/messages:send`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json; charset=utf-8"
      },
      body: JSON.stringify(fcmPayload)
    }
  );
  if (!fcmRes.ok) {
    deps.log({ event: "fcm_send_failed", status: fcmRes.status, kind });
    return json(fcmRes.status === 404 ? 200 : 502, {
      status: fcmRes.status === 404 ? "stale_token" : "fcm_failed"
    });
  }

  deps.log({ event: "sync_signal_sent", kind });
  return json(200, { status: "sent" });
}

interface CloudflareCacheLike {
  match(req: Request): Promise<Response | undefined>;
  put(req: Request, res: Response): Promise<void>;
}

function defaultCache(): CloudflareCacheLike | null {
  const storage = (globalThis as { caches?: { default?: CloudflareCacheLike } }).caches;
  return storage?.default ?? null;
}

async function fetchJwksCached(cache: CloudflareCacheLike | null): Promise<JwkKey[]> {
  const req = new Request(JWK_ENDPOINT);
  if (cache) {
    const hit = await cache.match(req);
    if (hit) {
      const data = (await hit.json()) as { keys?: JwkKey[] };
      if (Array.isArray(data.keys)) return data.keys;
    }
  }
  const res = await fetch(JWK_ENDPOINT);
  if (!res.ok) return [];
  const data = (await res.json()) as { keys?: JwkKey[] };
  if (cache) {
    await cache.put(
      req,
      new Response(JSON.stringify(data), {
        headers: {
          "Content-Type": "application/json",
          "Cache-Control": "public, max-age=3600"
        }
      })
    );
  }
  return Array.isArray(data.keys) ? data.keys : [];
}

export default {
  async fetch(request: Request, env: RelayEnv): Promise<Response> {
    const cache = defaultCache();
    const deps: RelayDeps = {
      fetchFn: fetch,
      nowMs: () => Date.now(),
      verifyToken: async (token, projectId, nowSec) => {
        const jwks = await fetchJwksCached(cache);
        return verifyFirebaseIdToken(token, projectId, jwks, nowSec);
      },
      getAccessToken: async (workerEnv, nowSec) =>
        mintServiceAccountAccessToken(
          workerEnv.FIREBASE_CLIENT_EMAIL,
          workerEnv.FIREBASE_PRIVATE_KEY,
          fetch,
          nowSec
        ),
      checkAndMarkDedupe: async (eventId) => {
        if (!cache) return false;
        const key = new Request(`https://internal.clingy/dedupe/${encodeURIComponent(eventId)}`);
        const hit = await cache.match(key);
        if (hit) return true;
        await cache.put(
          key,
          new Response("1", { headers: { "Cache-Control": `public, max-age=${DEDUPE_TTL_SEC}` } })
        );
        return false;
      },
      checkRateLimit: async (uid, nowSec) => {
        if (!cache) return true;
        const bucket = Math.floor(nowSec / RATE_LIMIT_WINDOW_SEC);
        const key = new Request(`https://internal.clingy/rl/${encodeURIComponent(uid)}/${bucket}`);
        const hit = await cache.match(key);
        const count = hit ? Number(await hit.text()) || 0 : 0;
        if (count >= RATE_LIMIT_MAX_PER_WINDOW) return false;
        await cache.put(
          key,
          new Response(String(count + 1), {
            headers: { "Cache-Control": `public, max-age=${RATE_LIMIT_WINDOW_SEC}` }
          })
        );
        return true;
      },
      log: (entry) => console.log(JSON.stringify(entry))
    };

    return handleRelayRequest(request, env, deps);
  }
};
