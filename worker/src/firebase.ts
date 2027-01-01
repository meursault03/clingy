// Pure Web Crypto helpers for Firebase ID token verification and Google Service Account OAuth2.

export interface JwkKey {
  kid: string;
  n: string;
  e: string;
  kty: string;
  alg?: string;
}

export interface FirebaseIdTokenClaims {
  aud: string;
  iss: string;
  sub: string;
  exp: number;
  iat: number;
  firebase?: { sign_in_provider?: string };
}

function base64UrlToBytes(input: string): Uint8Array {
  const padded = input.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(input.length / 4) * 4, "=");
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function textToBase64Url(text: string): string {
  return bytesToBase64Url(new TextEncoder().encode(text));
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const cleaned = pem
    .replace(/\\n/g, "\n")
    .replace(/-----BEGIN [A-Z ]+-----/g, "")
    .replace(/-----END [A-Z ]+-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(cleaned);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}

export function validateIdTokenClaims(
  claims: FirebaseIdTokenClaims,
  projectId: string,
  nowSec: number
): string | null {
  if (!claims || typeof claims !== "object") return null;
  if (claims.aud !== projectId) return null;
  if (claims.iss !== `https://securetoken.google.com/${projectId}`) return null;
  if (typeof claims.sub !== "string" || claims.sub.trim().length === 0) return null;
  if (typeof claims.exp !== "number" || claims.exp <= nowSec) return null;
  if (typeof claims.iat !== "number" || claims.iat > nowSec + 60) return null;
  if (claims.firebase?.sign_in_provider === "anonymous") return null;
  return claims.sub;
}

export async function verifyFirebaseIdToken(
  token: string,
  projectId: string,
  jwks: JwkKey[],
  nowSec: number
): Promise<string | null> {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  const [headerB64, payloadB64, sigB64] = parts;
  let header: { alg?: string; kid?: string };
  let claims: FirebaseIdTokenClaims;
  try {
    header = JSON.parse(new TextDecoder().decode(base64UrlToBytes(headerB64)));
    claims = JSON.parse(new TextDecoder().decode(base64UrlToBytes(payloadB64)));
  } catch {
    return null;
  }
  if (header.alg !== "RS256" || typeof header.kid !== "string") return null;
  const jwk = jwks.find((k) => k.kid === header.kid);
  if (!jwk) return null;

  try {
    const key = await crypto.subtle.importKey(
      "jwk",
      { kty: jwk.kty, n: jwk.n, e: jwk.e, alg: "RS256", ext: true },
      { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
      false,
      ["verify"]
    );
    const data = new TextEncoder().encode(`${headerB64}.${payloadB64}`);
    const sig = base64UrlToBytes(sigB64);
    const valid = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, sig, data);
    if (!valid) return null;
  } catch {
    return null;
  }

  return validateIdTokenClaims(claims, projectId, nowSec);
}

export async function mintServiceAccountAccessTokenWithExpiry(
  clientEmail: string,
  privateKeyPem: string,
  fetchFn: typeof fetch,
  nowSec: number
): Promise<{ token: string; expiresAtSec: number }> {
  const header = textToBase64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claimSet = textToBase64Url(
    JSON.stringify({
      iss: clientEmail,
      scope: "https://www.googleapis.com/auth/datastore https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      iat: nowSec,
      exp: nowSec + 3600
    })
  );
  const signingInput = `${header}.${claimSet}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(privateKeyPem),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(signingInput)
  );
  const assertion = `${signingInput}.${bytesToBase64Url(new Uint8Array(signature))}`;

  const response = await fetchFn("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${encodeURIComponent(assertion)}`
  });
  if (!response.ok) {
    throw new Error(`oauth_exchange_failed_${response.status}`);
  }
  const body = (await response.json()) as { access_token?: string; expires_in?: number };
  if (!body.access_token) throw new Error("oauth_token_missing");
  const rawExpiresIn = typeof body.expires_in === "number" && Number.isFinite(body.expires_in)
    ? body.expires_in
    : 3600;
  const ttlSec = Math.max(60, Math.min(3300, Math.floor(rawExpiresIn) - 300));
  return { token: body.access_token, expiresAtSec: nowSec + ttlSec };
}

export async function mintServiceAccountAccessToken(
  clientEmail: string,
  privateKeyPem: string,
  fetchFn: typeof fetch,
  nowSec: number
): Promise<string> {
  const { token } = await mintServiceAccountAccessTokenWithExpiry(clientEmail, privateKeyPem, fetchFn, nowSec);
  return token;
}

export function extractMembers(firestoreDoc: unknown): string[] | null {
  const fields = (firestoreDoc as { fields?: { members?: { arrayValue?: { values?: Array<{ stringValue?: string }> } } } })?.fields;
  const values = fields?.members?.arrayValue?.values;
  if (!Array.isArray(values)) return null;
  const members = values.map((v) => v?.stringValue).filter((v): v is string => typeof v === "string" && v.length > 0);
  const unique = [...new Set(members)];
  return unique.length === 2 ? unique : null;
}

export function extractFcmToken(firestoreDoc: unknown): string | null {
  const fields = (firestoreDoc as { fields?: { fcmToken?: { stringValue?: string | null } } })?.fields;
  const token = fields?.fcmToken?.stringValue;
  return typeof token === "string" && token.trim().length > 0 ? token.trim() : null;
}

export function deriveRecipient(members: string[], callerUid: string): string | null {
  if (members.length !== 2 || !members.includes(callerUid)) return null;
  return members.find((m) => m !== callerUid) ?? null;
}

export function buildSilentSyncPayload(fcmToken: string, eventId: string, kind: string, sentAtMs: number) {
  return {
    message: {
      token: fcmToken,
      android: {
        priority: kind === "gesture" ? "HIGH" : "NORMAL"
      },
      data: {
        type: "sync",
        eventId,
        kind,
        sentAt: String(sentAtMs)
      }
    }
  };
}
