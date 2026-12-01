# `fdroid` distribution flavor source set

Overlay for the `fdroid` product flavor of `:app` (the `distribution` flavor dimension, see `app/build.gradle.kts`). It is merged on top of `src/main/` for every `fdroid*` variant only, and is the place for code and resources that must exist in the F-Droid build and not in the other one.

Layout, created on first use:

- `kotlin/` for flavor-only classes.
- `res/` for resource overrides (a resource here replaces the same-named one in `src/main/res`).
- `AndroidManifest.xml` for flavor-only manifest entries, merged into `src/main/AndroidManifest.xml`.

JVM unit tests that only hold for this flavor live in `src/testFdroid/`. Prefer reading a `BuildConfig` flag (`DISTRIBUTION`, `AUTO_UPDATE_CHECK_DEFAULT`, `IN_APP_UPDATE_INSTALL_ENABLED`) from shared code over duplicating a class per flavor.
