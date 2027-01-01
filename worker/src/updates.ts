import type { RelayEnv } from "./index.ts";

type Asset = { id: number; size: number; name: string; digest: string; state: string };
type Release = { tag_name: string; draft: boolean; prerelease: boolean; assets: Asset[] };

// The release workflow marks every 0.x tag as a prerelease.
function candidate(release: Release) {
  const match = /^v(0|[1-9]\d{0,2})\.(0|[1-9]\d?)\.(0|[1-9]\d?)$/.exec(release.tag_name);
  if (!match || release.draft || (release.prerelease && match[1] !== "0")) return null;
  const version = release.tag_name.slice(1);
  const asset = release.assets.find(a => a.name === `clingy-${version}-release.apk` && a.state === "uploaded");
  if (!asset || !Number.isSafeInteger(asset.id) || !Number.isSafeInteger(asset.size) ||
      asset.size <= 0 || asset.size > 150 * 1024 * 1024 || !/^sha256:[0-9a-f]{64}$/.test(asset.digest)) return null;
  const code = Number(match[1]) * 1000000 + Number(match[2]) * 10000 + Number(match[3]) * 100;
  return { id: asset.id, version, code, size: asset.size, sha256: asset.digest.slice(7) };
}

export async function appUpdate(
  url: URL,
  env: RelayEnv,
  fetchFn: typeof fetch,
  log: (entry: Record<string, unknown>) => void = () => {}
): Promise<Response> {
  const repo = env.GITHUB_REPOSITORY;
  const token = env.GITHUB_RELEASE_TOKEN;
  if (!token || !repo || !/^[\w.-]+\/[\w.-]+$/.test(repo)) {
    log({ event: "update_unconfigured", hasToken: Boolean(token), hasRepo: Boolean(repo) });
    return new Response(null, { status: 503 });
  }
  const api = `https://api.github.com/repos/${repo}/releases`;
  const github = (path: string, accept: string) => fetchFn(api + path, {
    redirect: "manual",
    headers: { Authorization: `Bearer ${token}`, "User-Agent": "clingy-updates", Accept: accept }
  });
  const list = await github("?per_page=100", "application/vnd.github+json");
  if (!list.ok) {
    log({ event: "update_github_list_failed", status: list.status });
    return new Response(null, { status: 502 });
  }
  const releases = await list.json() as Release[];
  const latest = releases.map(candidate).filter(item => item !== null).sort((a, b) => b.code - a.code)[0];
  const headers = {
    "Cache-Control": "private, no-store",
    "X-Content-Type-Options": "nosniff"
  };
  if (!latest) return new Response(null, { status: 204, headers });
  if (url.pathname === "/updates") return Response.json(latest, { headers });
  if (url.searchParams.get("sha256") !== latest.sha256) return new Response(null, { status: 409, headers });

  let apk = await github(`/assets/${latest.id}`, "application/octet-stream");
  if (apk.status === 302) {
    const target = new URL(apk.headers.get("location") ?? "");
    const validHost = target.hostname.endsWith(".githubusercontent.com");
    const validPort = target.port === "" || target.port === "443";
    if (target.protocol !== "https:" || !validHost || !validPort || target.username || target.password) {
      log({ event: "update_bad_redirect" });
      return new Response(null, { status: 502, headers });
    }
    // Signed storage URLs must never receive the repository token.
    apk = await fetchFn(target, { redirect: "error" });
  }
  if (apk.status !== 200 || !apk.body) {
    log({ event: "update_github_asset_failed", status: apk.status });
    return new Response(null, { status: 502, headers });
  }
  return new Response(apk.body, {
    headers: { ...headers, "Content-Type": "application/vnd.android.package-archive" }
  });
}
