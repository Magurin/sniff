# Sniff adaptive launcher icon

For the Android stream to copy into `android/app/src/main/res/`:

| File | Destination |
|---|---|
| `ic_launcher_foreground.xml` | `res/drawable/ic_launcher_foreground.xml` |
| `ic_launcher_background.xml` | `res/drawable/ic_launcher_background.xml` |
| `ic_launcher_monochrome.xml` | `res/drawable/ic_launcher_monochrome.xml` (Android 13+ themed icons) |
| `ic_launcher.xml` | `res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` |

- Layers are 108×108 dp vector drawables; the mark stays inside the 66 dp safe zone.
- `ic_launcher_background.xml` uses an `aapt:attr` gradient (fine with `minSdk 26`).
- `*.svg` files here are previews of the same geometry, not used by the build.
- The template's existing launcher icons (and any `mipmap-*` PNGs) should be replaced or removed so they do not override these.
- Store icon (512×512 PNG) and banner (1200×600 PNG) are in `docs/brand/`.
- Regenerate everything with `docs/brand/generate.mjs` (instructions at its top).
