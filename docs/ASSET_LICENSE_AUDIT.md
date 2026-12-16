# Asset & License Audit — Phase 14

**Scope:** source inventory and provenance notes only; no independent legal clearance or asset download/license verification performed in this phase.

## Bundled artwork

`pubspec.yaml` declares one local hero artwork: `assets/hero/hero_artwork.jpg`. `assets/hero/SOURCES.md` describes it as a locally composited image using three photographs attributed to Unsplash/Picsum:

- Steve Carter / Unsplash photo URL `https://unsplash.com/photos/Ixp4YhCKZkI` (Picsum identifier `id/1044`) — valley backdrop.
- Christian Joudrey / Unsplash photo URL `https://unsplash.com/photos/mWRR1xj95hg` (Picsum identifier `id/1043`) — Yosemite framed image.
- Go Wild / Unsplash photo URL `https://unsplash.com/photos/V0yAek6BgGk` (Picsum identifier `id/29`) — mountain image.

The source note records Unsplash License and commercial use permission as the rationale, with no attribution required under that license. These facts are recorded from project documentation, not independently confirmed in Phase 14. Preserve source URLs, original asset acquisition evidence, license version/date, any attribution terms, modifications, and rights holder records. Do not treat the source note alone as a warranty.

## Other assets and dependencies

The repository also contains `assets/brand/app_recovery_mark.svg`, its Android adaptive-icon vector counterpart `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, and density launcher PNGs under `android/app/src/main/res/mipmap-*`. `assets/brand/SOURCES.md` describes the mark as hand-authored/original; this is a project provenance statement, not independent authorship or trademark clearance. The mark SVG is not listed in the current `pubspec.yaml` Flutter asset bundle, while the launcher resources are Android app resources.

No other custom bundled hero files are declared in the inspected pubspec excerpt; Flutter Material icons and transitive package assets still require inventory. No resolved dependency graph, package license report, font inventory, screenshot rights review, trademark clearance, store listing asset audit, or native library license audit was completed.

## Before distribution

- [ ] Re-verify each image URL and applicable license/terms as of release; save lawful provenance records.
- [ ] Confirm composite modifications and commercial distribution rights; retain source project/attribution if required.
- [ ] Inventory all artwork, fonts, icons, screenshots, logos and package-provided media included in release.
- [ ] Review trademark/name conflicts and Google Play creative asset requirements.
- [ ] Generate dependency license inventory from the resolved release graph; review notices/obligations.
- [ ] Owner or counsel signs off. No legal clearance is asserted here.
