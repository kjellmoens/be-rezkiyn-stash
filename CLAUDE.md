# Stash

Stash is my own read-it-later app: the server with its web page, the browser addon in `extension/` and the Android app in `android/`.

The version numbers and the BMad update follow the global instructions ("Version numbers and BMad").

The paths for this project:

- BMad PRD: `_bmad-output/initiative-mvp1/prd-mvp1/prd-mvp1.md`.

- BMad initiative file: `_bmad-output/initiative-mvp1/initiative-mvp1.md`.

- The number the app shows: `src/main/resources/public/version.txt`; the web page shows it under *Tools*.

The parts keep their own numbers next to the product version:

- The container image goes by date, in `pom.xml`.

- The Android app goes by date, `versionName` in `android/app/build.gradle.kts`, and `versionCode` goes up by one with every build that is handed out.

- The browser addon has `version` in `extension/manifest.json`.

The manifests and deploy scripts are in the `wildfire` repository, in `documents/stash/`.

The address is `https://stash.wildfire.thebaseline.be`.

The remote is `origin`, the public GitHub repository `kjellmoens/be-rezkiyn-stash`; push every version and its tag there.

The repository is public: never commit a password, a token or a key.
