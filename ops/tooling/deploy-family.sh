#!/usr/bin/env bash
# Puts the family server on a hosted Supabase project. Run it by hand, never from CI. The person running it signs in
# first with `supabase login`. It needs no database password and never links this checkout to the project.
set -euo pipefail
umask 077
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
source "$root/ops/tooling/backend-versions.env"
if [[ $# != 2 || ! "$1" =~ ^(check|deploy)$ || ! "$2" =~ ^[a-z]{20}$ ]]; then
  echo 'Usage: bash ops/tooling/deploy-family.sh {check|deploy} PROJECT_REF' >&2
  exit 1
fi
action="$1" project="$2"
cli="$root/.tools/backend/supabase-$SUPABASE_VERSION/supabase"
[[ -x "$cli" || -x "$cli.exe" ]] || { echo "Supabase CLI $SUPABASE_VERSION is missing. See ops/runbooks/hosted-family.md." >&2; exit 1; }
export SUPABASE_TELEMETRY_DISABLED=1 DO_NOT_TRACK=1
cd "$root"

echo 'Database changes that are not on the server yet:'
"$cli" db push --remote="$project" --dry-run
if [[ "$action" == check ]]; then exit 0; fi

if [[ -n "$(git status --porcelain -- supabase)" ]]; then
  echo 'supabase/ has changes that are not committed. Commit them first, so the server matches a known version.' >&2
  exit 1
fi
"$cli" db push --remote="$project" --yes

# Made once and never shown or kept here. Replacing it would stop every unused invite code from working.
names="$("$cli" secrets list --remote="$project" --output-format json)"
if ! grep -q '"INVITE_CODE_KEY"' <<<"$names"; then
  secret="$(mktemp)"
  trap 'rm -f -- "$secret"' EXIT
  key="$(openssl rand -hex 32)"
  [[ "$key" =~ ^[0-9a-f]{64}$ ]] || { echo 'Could not make a random key.' >&2; exit 1; }
  printf 'INVITE_CODE_KEY=%s\n' "$key" > "$secret"
  said="$("$cli" secrets set --remote="$project" --env-file "$secret" --yes 2>&1)" || {
    echo "${said//$key/HIDDEN}" >&2; exit 1;
  }
  echo 'Made the key for invite codes.'
fi

"$cli" functions deploy api --remote="$project" --use-api --no-verify-jwt --yes

base="https://$project.supabase.co/functions/v1/api/v1"
answer() { curl --silent --output /dev/null --max-time 20 --retry 3 --write-out '%{http_code}' "$base/$1"; }
release="$(answer release)" me="$(answer me)"
[[ "$release" == 200 && "$me" == 401 ]] || {
  echo "The server is there but does not answer as expected: release $release, me $me." >&2; exit 1;
}
echo 'The server answers, and refuses anyone who is not signed in.'
