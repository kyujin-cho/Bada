# `fdroid` distribution flavor source set

Overlay for the `fdroid` product flavor of `:app` (the `distribution` flavor dimension, see `app/build.gradle.kts`). It is merged on top of `src/main/` for every `fdroid*` variant only, and is the place for code and resources that must exist in the F-Droid build and not in the other one.

Layout, created on first use:

- `kotlin/` for flavor-only classes.
- `res/` for resource overrides (a resource here replaces the same-named one in `src/main/res`).
- `AndroidManifest.xml` for flavor-only manifest entries, merged into `src/main/AndroidManifest.xml`.

JVM unit tests that only hold for this flavor live in `src/testFdroid/`. Prefer reading a `BuildConfig` flag (`DISTRIBUTION`, `AUTO_UPDATE_CHECK_DEFAULT`, `IN_APP_UPDATE_INSTALL_ENABLED`) from shared code over duplicating a class per flavor.

## Bundled brand font (#336)

`res/font/brand_sans.xml` defines the app-wide `@font/brand_sans` over three bundled Roboto Flex static instances (`roboto_flex_regular.ttf` wght 400, `roboto_flex_medium.ttf` wght 500, `roboto_flex_bold.ttf` wght 700), replacing the github flavor's Google Sans Flex downloadable font so the F-Droid build never references the GMS font provider. `scripts/generate-roboto-flex-statics.sh` regenerates them byte for byte from the official release `https://github.com/googlefonts/roboto-flex/releases/download/3.200/roboto-flex-fonts.zip` (SHA-256 `6b2b14e11308c7d3e8388b623cf740c46b872e7519198e0cff8062e52b75239b`; variable font SHA-256 `a55c1e67f6dcf27f2bb71dc3e4c03d3abcbc5054411aac943b2f94985195825e`). License: SIL Open Font License 1.1, in `licenses/RobotoFlex-OFL.txt` at the repository root.
