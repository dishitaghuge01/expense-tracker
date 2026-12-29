# Hosted family server

The family server runs on a Supabase project that belongs to the owner: Free plan, **test use only**. It is in Tokyo
(`ap-northeast-1`), not in Mumbai as planned, and a project cannot be moved. The launch project must be a new one in
Mumbai (`ap-south-1`). This one holds made-up or the owner's own test data until the gates below are done. Its address is not in this public
repository.

## Settings on the project

- Authentication: Google is on, with the Web client ID first and then the Android ones. Nonce checks stay on. Turn the
  Email provider off, because nothing uses it.
- The signing key must be ES256. `https://PROJECT.supabase.co/auth/v1/.well-known/jwks.json` shows it.
- The Data API stays on, because the function reaches the database through it. Only `service_role` may call `family_*`.

## Putting a version online

1. Get Supabase CLI 3.0.0 into `.tools/backend/supabase-3.0.0/`. On Linux, `bash ops/tooling/install-backend.sh` does
   this. On Windows, unzip `supabase_3.0.0_windows_amd64.zip` from the
   [official release](https://github.com/supabase/cli/releases/tag/v3.0.0) there after checking its SHA-256:
   `1a52dc682cd60e52170da0860ff3001d7cc06a507dd80843fbaef0a29919b141`.
2. The owner signs in with `supabase login`. No database password is needed.
3. Look first, then deploy from a commit whose backend workflow passed:

```sh
bash ops/tooling/deploy-family.sh check PROJECT_REF
bash ops/tooling/deploy-family.sh deploy PROJECT_REF
```

The script applies new migrations, makes `INVITE_CODE_KEY` the first time, uploads the `api` function and checks that it
answers and refuses a request without a sign-in. It never changes a migration that is already there, never sends seed
data and never applies `supabase/config.toml` to the project. Migrations that are online must not be edited; add a new one.

## The app

Copy `android/family.properties.example` to `android/family.properties` and fill it in. Git ignores the copy, so it has to
be made once on each system. Without it the app builds with family sharing left out, as in CI.

Google checks the app's signing key. Every key needs its own Android client in the Google project: the Windows debug key,
the Arch debug key and, later, the Play signing key.

## Before anyone outside the family uses it

- A plan that is not paused after a week without use and has daily backups. Free has neither.
- An address of our own in front of it. In February 2026 some Indian providers blocked `supabase.co` for about a week.
- Google's check of the app name and a privacy policy page.
- The open points under “Family sharing” in [buildplan.md](../../buildplan.md).
