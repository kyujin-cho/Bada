# `github` distribution flavor source set

Overlay for the `github` product flavor of `:app` (the `distribution` flavor dimension, see `app/build.gradle.kts`). It is merged on top of `src/main/` for every `github*` variant only, and is the place for code and resources that must exist in the GitHub build and not in the other one.

Layout, created on first use:

- `kotlin/` for flavor-only classes.
- `res/` for resource overrides (a resource here replaces the same-named one in `src/main/res`).
- `AndroidManifest.xml` for flavor-only manifest entries, merged into `src/main/AndroidManifest.xml`.

JVM unit tests that only hold for this flavor live in `src/testGithub/`. Prefer reading a `BuildConfig` flag (`DISTRIBUTION`, `AUTO_UPDATE_CHECK_DEFAULT`, `IN_APP_UPDATE_INSTALL_ENABLED`) from shared code over duplicating a class per flavor.

## Brand font (#336)

`res/font/brand_sans.xml` resolves the app-wide `@font/brand_sans` to Google Sans Flex through GMS Downloadable Fonts. Its provider certificates (`res/values/font_certs.xml`), preload list (`res/values/preloaded_fonts.xml`) and the `preloaded_fonts` meta-data (`AndroidManifest.xml`) live here, not in `src/main/`, so the fdroid flavor's merged output never contains them.
