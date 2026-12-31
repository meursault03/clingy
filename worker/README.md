# clingy sync relay (Cloudflare Worker Free)

Silent data-only FCM relay for ADR 03. Never receives or logs activity titles, names, emails, or FCM tokens.

## Required secrets (never commit)
- `FIREBASE_CLIENT_EMAIL` — Service Account email with Firestore read + FCM send roles only.
- `FIREBASE_PRIVATE_KEY` — Service Account PKCS#8 private key (PEM).

## Local test
```sh
node --test worker/test/worker.test.mjs
```

## Deploy (requires authorization)
```sh
cd worker
npx wrangler secret put FIREBASE_CLIENT_EMAIL
npx wrangler secret put FIREBASE_PRIVATE_KEY
npx wrangler deploy
```

Then pass the deployed URL when building Android:
```sh
CLINGY_SYNC_WORKER_URL=https://clingy-sync-relay.<subdomain>.workers.dev ./gradlew assembleDebug
```

## Private Android updates

The same Worker serves authenticated GET requests to `/updates` and
`/updates/apk?sha256=…`. Both require a Firebase ID token and membership in
the configured couple. The repository stays private.

1. Set the Worker variable `GITHUB_REPOSITORY` to the repository in owner/repo format.
2. Store a fine-grained GitHub token as the Worker secret `GITHUB_RELEASE_TOKEN`.
   Restrict it to this repository and Contents read-only. Never put it in Gradle,
   the APK, GitHub Actions logs or version control.
3. Set the GitHub Actions repository variable `CLINGY_SYNC_WORKER_URL` to the HTTPS
   Worker origin. Configure Firebase and the existing Android signing secrets for
   release builds. Keep the same signing key. Deploy only with owner approval.
4. Increase the Gradle version before releasing. The tag `vX.Y.Z` must match it.
   Publish the signed asset `clingy-X.Y.Z-release.apk` with GitHub's SHA-256 digest.
   The Worker checks the latest 100 releases and accepts numeric 0.x prereleases.
   Drafts, debug APKs and unsigned build artifacts are excluded.
5. Install the first updater-enabled signed build manually. Subsequent releases can
   be checked and downloaded in Settings. Android requires permission to install
   from clingy and confirmation for each update. A debug installation has a
   different package ID and is not upgraded by this channel.

If the token expires, rotate only the Worker secret. Revoking it disables
downloads without affecting agenda synchronization.
