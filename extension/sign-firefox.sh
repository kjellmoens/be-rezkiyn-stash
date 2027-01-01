#!/bin/sh
# Has Mozilla sign the addon, so Firefox keeps it after a restart. The signed file (.xpi) comes in extension/dist.
# Needs an account at addons.mozilla.org and its API key: https://addons.mozilla.org/developers/addon/api/key/
#     AMO_JWT_ISSUER=user:12345:67  AMO_JWT_SECRET=...  ./sign-firefox.sh
# "unlisted" means: signed for your own distribution, not shown in the addon store.
# Every signed version needs a new "version" in manifest.json.
set -e
cd "$(dirname "$0")"
if [ -z "$AMO_JWT_ISSUER" ] || [ -z "$AMO_JWT_SECRET" ]; then
  echo "Set AMO_JWT_ISSUER and AMO_JWT_SECRET (see the top of this script)." >&2
  exit 1
fi
npx --yes web-ext@8 sign --source-dir . --artifacts-dir dist --channel unlisted \
    --api-key "$AMO_JWT_ISSUER" --api-secret "$AMO_JWT_SECRET" \
    --ignore-files package.sh sign-firefox.sh "dist/**"
ls -l dist
