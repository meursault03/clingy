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
