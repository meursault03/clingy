import { appUpdate } from "./updates.ts";
import {
  buildSilentSyncPayload,
  deriveRecipient,
  extractFcmToken,
  extractMembers,
  type JwkKey,
  mintServiceAccountAccessTokenWithExpiry,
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
  getMembers?: (env: RelayEnv, accessToken: string, nowSec: number) => Promise<string[] | null>;
  checkAndMarkDedupe: (eventId: string) => Promise<boolean>;
  unmarkDedupe?: (eventId: string) => Promise<void>;
  checkRateLimit: (uid: string, nowSec: number) => Promise<boolean>;
  log: (entry: Record<string, unknown>) => void;
}

const JWK_ENDPOINT =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const RATE_LIMIT_WINDOW_SEC = 60;
const RATE_LIMIT_MAX_PER_WINDOW = 30;
const DEDUPE_TTL_SEC = 300;
const MEMBERS_CACHE_TTL_SEC = 60;
const MAX_NOTIFY_BODY_BYTES = 1024;
const MAX_ISOLATE_CACHE_ENTRIES = 5000;
const ALLOWED_KINDS = new Set(["agenda", "home", "gesture"]);

const SECURITY_HEADERS = {
  "X-Content-Type-Options": "nosniff",
  "Cache-Control": "private, no-store"
};

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...SECURITY_HEADERS
    }
  });
}

async function readUtf8BodyWithLimit(request: Request, maxBytes: number): Promise<string | null> {
  const contentLength = request.headers.get("Content-Length");
  if (contentLength !== null) {
    const declared = Number(contentLength);
    if (Number.isFinite(declared) && declared > maxBytes) return null;
  }
  if (!request.body) {
    const raw = await request.text();
    return new TextEncoder().encode(raw).byteLength <= maxBytes ? raw : null;
  }
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel().catch(() => {});
        return null;
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return new TextDecoder("utf-8", { fatal: true }).decode(merged);
}

export function createAccessTokenCache(
  mint: (
    clientEmail: string,
    privateKeyPem: string,
    fetchFn: typeof fetch,
    nowSec: number
  ) => Promise<{ token: string; expiresAtSec: number }> = mintServiceAccountAccessTokenWithExpiry
) {
  let cached: { key: string; token: string; expiresAtSec: number } | null = null;
  return async (env: RelayEnv, fetchFn: typeof fetch, nowSec: number): Promise<string> => {
    const key = `${env.FIREBASE_PROJECT_ID}|${env.FIREBASE_CLIENT_EMAIL}`;
    if (cached && cached.key === key && nowSec < cached.expiresAtSec) {
      return cached.token;
    }
    const minted = await mint(env.FIREBASE_CLIENT_EMAIL, env.FIREBASE_PRIVATE_KEY, fetchFn, nowSec);
    cached = { key, token: minted.token, expiresAtSec: minted.expiresAtSec };
    return minted.token;
  };
}

export function createMembersCache(ttlSec = MEMBERS_CACHE_TTL_SEC) {
  let cached: { projectId: string; members: string[]; expiresAtSec: number } | null = null;
  return async (
    env: RelayEnv,
    accessToken: string,
    fetchFn: typeof fetch,
    nowSec: number,
    log: (entry: Record<string, unknown>) => void
  ): Promise<{ members: string[] | null; lookupFailed: boolean }> => {
    if (cached && cached.projectId === env.FIREBASE_PROJECT_ID && nowSec < cached.expiresAtSec) {
      return { members: cached.members, lookupFailed: false };
    }
    const firestoreBase = `https://firestore.googleapis.com/v1/projects/${env.FIREBASE_PROJECT_ID}/databases/(default)/documents`;
    const accessRes = await fetchFn(`${firestoreBase}/shared/access`, {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    if (!accessRes.ok) {
      log({ event: "access_lookup_failed", status: accessRes.status });
      return { members: null, lookupFailed: true };
    }
    const members = extractMembers(await accessRes.json());
    if (members) {
      cached = { projectId: env.FIREBASE_PROJECT_ID, members, expiresAtSec: nowSec + ttlSec };
    }
    return { members, lookupFailed: false };
  };
}

export function createIsolateRateLimiter(
  windowSec = RATE_LIMIT_WINDOW_SEC,
  maxPerWindow = RATE_LIMIT_MAX_PER_WINDOW
) {
  const buckets = new Map<string, { bucket: number; count: number }>();
  return (uid: string, nowSec: number): boolean => {
    const bucket = Math.floor(nowSec / windowSec);
    const existing = buckets.get(uid);
    if (existing && existing.bucket === bucket) {
      if (existing.count >= maxPerWindow) return false;
      existing.count += 1;
      return true;
    }
    if (buckets.size >= MAX_ISOLATE_CACHE_ENTRIES) {
      for (const [key, entry] of buckets) {
        if (entry.bucket < bucket) buckets.delete(key);
      }
      if (buckets.size >= MAX_ISOLATE_CACHE_ENTRIES) buckets.clear();
    }
    buckets.set(uid, { bucket, count: 1 });
    return true;
  };
}

export function createIsolateDedupeStore(ttlSec = DEDUPE_TTL_SEC) {
  const seen = new Map<string, number>();
  return {
    checkAndMark(eventId: string, nowSec: number): boolean {
      const expiresAt = seen.get(eventId);
      if (expiresAt !== undefined && nowSec < expiresAt) return true;
      if (seen.size >= MAX_ISOLATE_CACHE_ENTRIES) {
        for (const [key, exp] of seen) {
          if (nowSec >= exp) seen.delete(key);
        }
        if (seen.size >= MAX_ISOLATE_CACHE_ENTRIES) seen.clear();
      }
      seen.set(eventId, nowSec + ttlSec);
      return false;
    },
    unmark(eventId: string): void {
      seen.delete(eventId);
    }
  };
}

export function createIsolateDedupe(ttlSec = DEDUPE_TTL_SEC) {
  const store = createIsolateDedupeStore(ttlSec);
  return (eventId: string, nowSec: number): boolean => store.checkAndMark(eventId, nowSec);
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
  let members: string[] | null;
  if (deps.getMembers) {
    try {
      members = await deps.getMembers(env, accessToken, nowSec);
    } catch {
      deps.log({ event: "access_lookup_failed", status: 502 });
      return json(502, { error: "access_lookup_failed" });
    }
  } else {
    const accessRes = await deps.fetchFn(`${firestoreBase}/shared/access`, {
      headers: { Authorization: `Bearer ${accessToken}` }
    });
    if (!accessRes.ok) {
      deps.log({ event: "access_lookup_failed", status: accessRes.status });
      return json(502, { error: "access_lookup_failed" });
    }
    members = extractMembers(await accessRes.json());
  }
  const recipientUid = members ? deriveRecipient(members, callerUid) : null;
  if (!recipientUid) {
    deps.log({ event: "unauthorized_member" });
    return json(403, { error: "forbidden" });
  }

  if (update) {
    try {
      return await appUpdate(url, env, deps.fetchFn, deps.log);
    } catch (err) {
      deps.log({ event: "update_error", detail: err instanceof Error ? err.message : "unknown" });
      return json(502, { error: "update_unavailable" });
    }
  }

  let body: { eventId?: unknown; kind?: unknown };
  try {
    const raw = await readUtf8BodyWithLimit(request, MAX_NOTIFY_BODY_BYTES);
    if (raw === null) return json(413, { error: "payload_too_large" });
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
    await deps.unmarkDedupe?.(eventId);
    deps.log({ event: "prefs_lookup_failed", status: prefRes.status });
    return json(502, { error: "prefs_lookup_failed" });
  }
  const prefs = await prefRes.json() as { fields?: { notifyAffection?: { booleanValue?: boolean } } };
  if (kind === "gesture" && prefs?.fields?.notifyAffection?.booleanValue === false) {
    return json(200, { status: "skipped" });
  }
  const fcmToken = extractFcmToken(prefs);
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
    if (fcmRes.status !== 404) {
      await deps.unmarkDedupe?.(eventId);
    }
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
  delete(req: Request): Promise<boolean>;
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
  const cacheControl = res.headers.get("Cache-Control") ?? "";
  const maxAgeMatch = /max-age=(\d+)/i.exec(cacheControl);
  const maxAgeSec = maxAgeMatch ? Math.max(60, Math.min(21600, Number(maxAgeMatch[1]))) : 3600;
  if (cache) {
    await cache.put(
      req,
      new Response(JSON.stringify(data), {
        headers: {
          "Content-Type": "application/json",
          "Cache-Control": `public, max-age=${maxAgeSec}`
        }
      })
    );
  }
  return Array.isArray(data.keys) ? data.keys : [];
}

const getCachedAccessToken = createAccessTokenCache();
const getCachedMembers = createMembersCache();
const isolateRateLimit = createIsolateRateLimiter();
const isolateDedupe = createIsolateDedupeStore();

export default {
  async fetch(request: Request, env: RelayEnv): Promise<Response> {
    const cache = defaultCache();
    const log = (entry: Record<string, unknown>) => console.log(JSON.stringify(entry));
    const deps: RelayDeps = {
      fetchFn: (input, init) => fetch(input, init),
      nowMs: () => Date.now(),
      verifyToken: async (token, projectId, nowSec) => {
        const jwks = await fetchJwksCached(cache);
        return verifyFirebaseIdToken(token, projectId, jwks, nowSec);
      },
      getAccessToken: (workerEnv, nowSec) => getCachedAccessToken(workerEnv, fetch, nowSec),
      getMembers: async (workerEnv, accessToken, nowSec) => {
        const result = await getCachedMembers(workerEnv, accessToken, fetch, nowSec, log);
        if (result.lookupFailed) throw new Error("access_lookup_failed");
        return result.members;
      },
      // Best-effort per-isolate + per-PoP cache (non-atomic across edge PoPs; free-tier safe).
      checkAndMarkDedupe: async (eventId) => {
        const nowSec = Math.floor(Date.now() / 1000);
        if (isolateDedupe.checkAndMark(eventId, nowSec)) return true;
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
      unmarkDedupe: async (eventId) => {
        isolateDedupe.unmark(eventId);
        if (cache) {
          const key = new Request(`https://internal.clingy/dedupe/${encodeURIComponent(eventId)}`);
          await cache.delete(key);
        }
      },
      checkRateLimit: async (uid, nowSec) => {
        if (!isolateRateLimit(uid, nowSec)) return false;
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
      log
    };

    return handleRelayRequest(request, env, deps);
  }
};
