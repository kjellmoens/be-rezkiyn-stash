#!/bin/sh
# Makes the package of the addon: one zip for Chrome, Edge and Firefox, in extension/dist.
# The version is the one in manifest.json; raise it there before every upload to a store.
# Needs Node.js (npx downloads Mozilla's web-ext tool on first use).
set -e
cd "$(dirname "$0")"
npx --yes web-ext@8 lint --source-dir . --ignore-files package.sh sign-firefox.sh "dist/**" --warnings-as-errors=false
npx --yes web-ext@8 build --source-dir . --artifacts-dir dist --overwrite-dest \
    --ignore-files package.sh sign-firefox.sh "dist/**"
ls -l dist
