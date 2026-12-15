# Phase 12 — Artwork & Visual-Review Inventory

**Review state: source/asset inspection only. No rendered UI, Android launcher, splash, emulator or device has been visually reviewed or owner-approved.** No fabricated screenshot or static mockup is presented as a production capture.

| Use | Actual asset/source | Dimensions / source size | Phase 12 treatment | Provenance / review status |
|---|---|---:|---|---|
| Home photographic hero | `assets/hero/hero_artwork.jpg` | 1600 × 833 px; 383,029 bytes | Retained unchanged and bundled offline. Home crops to a wider presentation ratio; universal-file message is supplied by adjacent copy and real category actions, not added floating symbols | `assets/hero/SOURCES.md` records the composite as three Unsplash/Picsum photographs and says it is under the Unsplash License. The URLs/license and permissions were not independently revalidated in Phase 11 or 12; no owner approval is implied. The visible composition remains photo-first and is a known universal-file branding limitation pending owner review |
| Authored recovery-mark source | `assets/brand/app_recovery_mark.svg` | 108 × 108 viewBox; 758 bytes | No asset file change. Flutter’s `AppLogoMark` now draws the same file, fold, line and recovery arrow in a local `CustomPainter` | Original local vector, documented in `assets/brand/SOURCES.md`; no external font/image dependency. Source-level correspondence only; rendered consistency not verified |
| Android adaptive foreground | `android/app/src/main/res/drawable/ic_launcher_foreground.xml` | 108 × 108 dp viewport; 38 lines | Reused by the Android 12+ splash; launcher foreground unchanged | Original hand-authored local vector. Foreground is inset toward the center for adaptive-mask/splash safe area; actual OEM masks were not visually checked |
| Adaptive launcher declarations | `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` | 4 lines each | Both point at charcoal background and same vector foreground; no artwork change | Source XML parsed successfully before final commit; this does not establish Android resource compilation or device rendering |
| Standard/round density launcher images | `android/app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher*.png` | mdpi 48×48 (1,479 B); hdpi 72×72 (2,250 B); xhdpi 96×96 (3,083 B); xxhdpi 144×144 (4,534 B); xxxhdpi 192×192 (5,955 B) per standard or round file | Existing Phase 11 images reused; no raster changes in Phase 12. `ic_launcher_round.png` remains alongside each standard density | Original local recovery mark, generated in Phase 11 from vector composition. The actual small-size clarity and round-mask crop remain unverified visually |
| Android launch field, API 24–30 | `android/app/src/main/res/drawable/launch_background.xml`, `drawable-v21/launch_background.xml` | XML only; 12 lines each after update | Brief charcoal field now centers the same recovery vector; system removes it when Flutter renders its first frame | Local vector; no added bitmap or delay. Resource behavior is unverified on devices |
| Android system splash, API 31+ | `android/app/src/main/res/values-v31/styles.xml`, `values-night-v31/styles.xml` | XML only; 17 lines each | Uses charcoal background, same recovery vector and `NormalTheme` handoff; system-controlled duration, no artificial timer | Native Android resource declarations; XML syntax parsed only, not compiled/rendered |
| In-app brand mark | `lib/components/app_components.dart` (`AppLogoMark`, `_RecoveryMarkPainter`) | Flutter custom painter; no new asset bytes | Replaces previous gold Material glyph with shapes/colors corresponding to the local vector and launcher mark | Source-level shape/color match only. Pixel-level parity is not confirmed |

## Asset changes in Phase 12

- No new photos, illustrations, fonts, external network assets or AI-generated image assets were introduced.
- `assets/hero/hero_artwork.jpg`, the Phase 11 SVG, launcher foreground XML and launcher density PNGs are unchanged in content during Phase 12.
- Splash resources changed from a flat charcoal backdrop to a local vector mark treatment; only XML resource files were added/edited. The adaptive icon references were reused.
- No screenshots or store assets were generated.

## Required owner visual-review checklist (deferred)

1. Review the existing photo-led hero for universal file recovery relevance; decide whether to retain or replace with a legitimately licensed multi-category composition. Do not add random floating file icons.
2. View the Home first fold at 320dp/standard/large phones, landscape and tablet widths; verify the primary action, image crop and permission/category balance.
3. View launcher icon under Android adaptive masks, round and legacy icon launchers; inspect recognizability at the actual smallest rendered sizes.
4. View native splash on API 24–30 and 31+; confirm no delay, white flash, clipping or identity mismatch.
5. Review photo/video result grid, large text/list fallback, long filename details, settings and diagnostics at 200% scaling and with screen reader.
6. Review low-light contrast, focus/pressed/disabled/busy states and reduced-motion behavior on a rendered device.

Until those steps occur, the visual state is **not approved**. Source-level implementation is not evidence of rendered quality or final art direction.
