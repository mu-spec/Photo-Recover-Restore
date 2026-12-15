# Phase 11 — Ultra-Premium Design System and Visual Identity

**Implementation status: DESIGN FOUNDATION AND REPRESENTATIVE SOURCE
INTEGRATION PREPARED.** This is source-level evidence only. No Flutter
analysis/tests/build, rendered screenshot review, device accessibility audit,
owner visual sign-off on this phase's rendered output, or production release
verification was performed. The Phase 1 photographic artwork remains the
existing asset; no new/unreviewed artwork is represented as approved.

## 1. Scope, product identity and boundary

Phase 11 implements a reusable visual foundation for **All File Recovery &
Restore** in Flutter and integrates it into representative Home, recovery
results, Settings and restoration actions. It preserves the Phase 10 recovery
engine, independent candidate identity, per-candidate evidence, selection,
permission requests, scan scopes, preview generation and restoration callbacks.

This is not the comprehensive Phase 12 screen-by-screen redesign. Diagnostics
remains an engineering destination reached through Settings. The current home
uses one prominent **Recover All Files** action and quieter independent category
entries. UI wording describes accessible/searchable files, not guaranteed
recovery. Photos, videos, audio, documents and supported archives retain
separate category identities; the UI adds no unsupported format or source.

## 2. Existing design audit: retained, refined and deferred

Audit was by source inspection of `lib/theme/`, `lib/components/`, all current
`lib/features/` screens, `lib/main.dart`, `pubspec.yaml`, tests and hero asset
provenance. This is not a rendered-screen review.

| Area | Existing state observed | Phase 11 treatment |
|---|---|---|
| Identity and theme | Charcoal/emerald/gold tokens and Material 3 dark theme already existed; several disabled/focus/responsive states were not first-class | Retained and expanded the token authority, ThemeExtension and component theme states; no palette replacement |
| Typography | Platform sans fallback and initial role styles existed; Inter was not locally bundled | Retained offline platform sans; added explicit section/file/metadata/numeric roles and tabular figures. No remote font/runtime dependency |
| Header / brand | Compact header, Settings action and gold mark existed | Kept restrained header and replaced photo-only mark glyph with a universal restore-page mark; made the 48dp gear a reusable accessible icon action |
| Artwork | Single high-resolution photographic hero with documented Unsplash source/license; local asset; no network dependency | Preserved unchanged as the best existing legitimate asset; it is decorative and is not substituted for file previews |
| Surfaces | Flat hairline information panels, status pills, empty/error states existed | Kept these high-quality components; added permission, navigation and recovery-evidence components instead of adding more card layers |
| Buttons | Primary, outlined secondary and text actions existed | Refined loading/disabled/focus semantics; added a clearly destructive Stop control; made restore action primary within the result flow |
| Recovery categories | Category actions existed, but icon assignments were local and brand/header wording was photo-first | Added one category-to-icon map and universal copy; retained independent scan callbacks |
| Result truth | Existing rows showed genuine previews and recovery-class labels, but status treatment was split between feature-local code | Centralized badge semantics: only E1 MediaStore-trash evidence gets verified-deletion success styling; surviving copies are neutral; cache/thumbnail are warning; inconsistent verified-deletion metadata is visibly unverified |
| Restoration | Per-item outcome methods and eligibility rules already existed | Preserved callbacks/method-specific wording; made ineligible rows explicit and uses warning, not success, when a restored state lacks verified integrity |
| Layout | Home already used lazy slivers and 560dp max width; settings/diagnostics used narrower fixed constraints; many local spacing literals remained | Added adaptive gutters/content widths and reusable content frame. Home, Settings and Diagnostics use responsive constraints. Remaining literals are listed for Phase 12 migration |
| Icon family | Primarily Material outlined icons; several direct per-screen usages | Kept the installed Material icon font; centralized supported-category and recovery-semantic lookups. No new icon package or emoji |
| Responsive/accessibility | Existing tests already cover 320dp/200%, button wrapping/48dp, reduced motion, modal scrolling, long filenames and real preview behavior | Preserved existing tests and prepared added theme/contrast/evidence/selection/frame tests; all execution is deferred |
| Visual density | A few results rows reserved a wide trailing status pill; home used repeated feature-local access markup | Moved evidence labels into the flexible result text column, leaving only selection at the trailing edge; replaced duplicated permission-row structure |

### Known design debt discovered

There are still feature-local spacing literals and local icon choices in parts
of `recovery_screen.dart` and `diagnostics_screen.dart`; the engineering screen
is intentionally data-dense. Some legacy content/error wording and modal
spacing need a complete consistency sweep. The 720dp tablet maximum is a
comfortable single-column foundation, not a two-pane tablet redesign. These
are explicit Phase 12 items, not evidence of visual validation or a claim that
every existing screen is now token-clean.

## 3. Permanent visual identity and design principles

- Main background `#0F1115`; primary surface `#171A20`; elevated surface
  `#1E232B`.
- Emerald `#1FA971` is the one primary interactive/recovery action; pressed
  emerald `#178A5C`; near-black-green button foreground `#06110D`.
- Soft mint `#7ED9B2` is restrained supporting/in-progress emphasis, not a
  success synonym. Champagne gold `#D6B36A` is sparse brand emphasis only.
- Primary text `#F5F2EA`; secondary text `#A8AFB8`; border `#2B313A`.
- Success `#34C759`, warning `#F4B740`, error `#E56B6F` are always paired
  with clear copy/icons; color alone never communicates truth.
- Disabled foreground `#8A94A3`, disabled surface `#242932`, focus `#7ED9B2`,
  selected emerald, restrained press overlay and black image scrim are named
  state tokens.
- Flat charcoal layering, hairlines and compact content hierarchy remain
  preferred over shadows, full-screen gradients, glass, decorative cards or
  glowing edges. Gold is never used as body text or a second CTA color.

Authoritative code: `lib/theme/design_tokens.dart` (`AppColors`,
`AppSemanticColors`, `AppSpacing`, `AppRadius`, `AppStroke`, `AppSize`,
`AppOpacity`, `AppElevation`, `AppIconSize`, `AppLayout`, `AppMotion`), and
`lib/theme/app_theme.dart` (`buildAppTheme`, `AppSystemBars`). `AppSemanticColors`
is a `ThemeExtension` for semantic surface, focus, disabled and outcome colors.
Material 3 component themes provide consistent target size, shape, focus and
pressed feedback.

### Contrast check (source-level calculation, not test/device verification)

Relative-luminance contrast ratios computed from the actual token RGB values:

| Foreground on background | Ratio | AA small text threshold |
|---|---:|---:|
| `#F5F2EA` on `#0F1115` | 16.89:1 | Pass by source calculation |
| `#A8AFB8` on `#171A20` | 7.87:1 | Pass by source calculation |
| `#8A94A3` on `#171A20` | 5.68:1 | Pass by source calculation |
| `#06110D` on primary emerald `#1FA971` | 6.37:1 | Pass by source calculation |
| `#040D09` on pressed emerald `#178A5C` | 4.53:1 | Pass by source calculation |
| `#8A94A3` on disabled surface `#242932` | 4.76:1 | Pass by source calculation |
| `#34C759` on `#171A20` | 7.85:1 | Pass by source calculation |
| `#F4B740` on `#171A20` | 9.70:1 | Pass by source calculation |
| `#E56B6F` on `#171A20` | 5.53:1 | Pass by source calculation |

Added regression helper in `test/ui/design_system_test.dart` checks the core
text/action/semantic pairings. These tests were **not run**. Translucent surfaces,
focus visibility, motion, text scaling, system contrast settings and real
screen-reader behavior still require owner-authorized testing.

## 4. Typography and numerals

`AppText` is the sole shared type-role family: `display`, `title`,
`sectionTitle`, `sectionHeader`, `body`, `bodySmall`, `secondary`, `caption`,
`fileName`, `metadata`, `button`, `buttonSecondary`, `numeric` and `technical`.

System sans is used consistently because no licensed local Inter font was
found in the repository. No font was downloaded, bundled, or loaded remotely.
Line-height and weight are explicit; body/file names remain readable; caption
roles remain reserved for non-critical detail. `numeric` and `technical` use
`FontFeature.tabularFigures()` for stable counts, bytes, durations and
engineering values. Flutter system text scaling is not disabled or clamped.
Filename widgets allow two lines/ellipsis in a constrained row, with the full
name retained for details and semantic labels.

## 5. Spacing, dimensions, shape and responsive behavior

`AppSpacing` provides a canonical 4dp base scale: 4, 8, 12, 16, 20, 24 and
32dp plus stable screen/component aliases. Button and touch-target constants
are at least 48dp. `AppRadius` supplies 4/8/12/16dp and pill geometry;
`AppStroke` names hairline/emphasized/focus widths; `AppSize` names the brand,
permission glyph, preview and state illustration extents. `AppElevation` keeps
ordinary surfaces flat and reserves elevation for overlays.

`AppLayout` defines a narrow-phone gutter (16dp below 360dp), regular gutter
(20dp), phone max width 560dp, tablet max width 640dp, wide-layout max width 720dp and 600/840dp layout
breakpoints. `AppContentFrame` constrains Settings/Diagnostics line length;
Home uses `LayoutBuilder`-compatible sliver constraints and responsive gutters.
Scrolling remains owned by each screen; no essential content receives a fixed
height. Tests for narrow/200% and tablets are prepared, not executed. Landscape,
windowing and extreme display-size behavior remain Phase 12/device work.

## 6. Reusable production component inventory

All components live in `lib/components/app_components.dart` and consume the
shared tokens. Already high-quality components were retained and made more
consistent rather than replaced wholesale.

| Component | Role / state contract |
|---|---|
| `AppHeader`, `AppLogoMark`, `IconActionButton` | Compact brand header; one 48dp labelled Settings affordance |
| `AppContentFrame` | Responsive maximum-width wrapper; caller owns gutters and scroll |
| `SectionHeader`, `SurfacePanel`, `InfoRow`, `hairlineDivider` | Consistent content hierarchy and restrained surfaces |
| `PrimaryButton` | Dominant emerald action, enabled/pressed/focused/disabled/busy states; busy copy is visible and semantic |
| `SecondaryButton`, `TextActionButton`, `DestructiveButton` | Quiet supporting, inline, and stop/destructive actions |
| `AppNavigationRow` | Accessible Settings navigation row with icon/title/summary |
| `PermissionAccessRow` | Plain-language scope/access explanation plus only a real available action |
| `RecoveryCategoryIcons`, `RecoveryIcons` | Shared outlined category and recovery-semantic Material icon mapping |
| `RecoveryEvidenceBadge`, `RecoveryIntegrityNote` | Truthful recovery class, integrity state and missing-eligibility explanation |
| `CandidateSelectionControl` | 48dp checked/unchecked accessible checkbox semantics; reduced-motion-aware selection |
| `StatusPill`, `ErrorBanner`, `EmptyState`, `ScanProgressBar` | Retained reusable status/error/empty and real indeterminate progress states |

`lib/features/settings/settings_screen.dart` uses `AppContentFrame` and
`AppNavigationRow`; `lib/features/diagnostics/diagnostics_screen.dart` uses the
responsive frame and edge-safe body. Diagnostics remains a technical view, not
a customer-facing home dashboard.

## 7. Iconography and artwork / provenance

The single family is Flutter's bundled Material icon font, using outlined
variants wherever available. Category mappings live in `RecoveryCategoryIcons`
(photo, video, audio, document, archive and generic other-file). `RecoveryIcons`
centralizes scan, restore, trash, cache, thumbnail, embedded item, removable
storage, folder, permission, settings, filter, selection, preview, share, open,
security, information, warning, error and success meanings. No emoji, new icon
package, internet fetch or runtime asset was added. The icon font is bundled by
the existing `uses-material-design: true` declaration.

The existing `assets/hero/hero_artwork.jpg` is kept unchanged (1600×833,
383,029 bytes as measured from the workspace). It is the existing local
photographic composite with framed photo art and an emerald recovery symbol;
`assets/hero/SOURCES.md` records three Unsplash source references and license
provenance. Phase 11 did not independently audit the source URLs/license,
modify artwork, produce new imagery or claim owner approval of the current
composite. Keep the recorded provenance with the asset and perform final
brand/legal/owner review before store publication. It is purely decorative;
actual result previews continue to use the candidate's own bytes or an honest
unavailable/format tile.

## 8. Recovery-result visual semantics

`RecoveryEvidenceBadge.presentation` in `app_components.dart` maps actual
candidate classifications:

- `verifiedDeleted` receives **Confirmed in Trash** and success styling only
  when its evidence tier is `e1MediaStoreTrashed`.
- A verified-deleted classification paired with non-E1 evidence is downgraded
  to **Trash status unverified** with warning styling.
- `possibleSurvivingCopy` is **Copy found**, neutral, never green.
- Cached artifacts become **Thumbnail copy** (measured thumbnail quality) or
  **Cache copy**, warning + distinct icon.
- Existing media is neutral **Existing file**; invalid/unvalidated evidence is
  red **Not validated**.

Result rows retain real preview generation and measured metadata. `fileName`
and metadata roles wrap/ellipsis instead of pushing the trailing selection
control offscreen. `CandidateSelectionControl` preserves candidate-ID-based
selection. Ineligible/access-revoked/removed-storage/encrypted/embedded/thumbnail
items receive a plain-language restoration note, not a fake restore-success
state. Restored outcomes retain method-specific copy; if final integrity is not
verified, the row explicitly says integrity is not verified and uses warning
rather than success color. E3/E4 remain visually different from E1.

## 9. Scan, permission, error and restoration components

- Scan progress remains indeterminate because real totals are unknown;
  `ScanProgressBar` respects `MediaQuery.disableAnimations` and removes the
  indicator when the source screen is no longer active. Real source counts and
  the explicit Stop action are unchanged. No percentage, estimate, or engine
  scheduling change was introduced.
- `PermissionAccessRow` provides icon, actual state title, explanatory meaning,
  and a real action only when one is currently available. It does not suggest
  all-files/root/private access or guarantee a result.
- Existing `ErrorBanner` and `EmptyState` remain restrained, actionable and
  non-alarming. Home copy is updated to all-file wording.
- The restoration action in a result flow uses the primary action style while
  Home retains its own primary scan action. Individual row outcomes keep exact
  method wording; verified success and unverified state do not share a green
  confirmation treatment.
- Existing detail sheets, genuine preview placeholders, user-initiated audio,
  open/share affordances and operation cancellation remain in place. No new
  capability or destination behavior was added.

## 10. Accessibility and motion foundations

`ThemeData` sets padded Material tap targets, minimum icon-button targets,
focus/pressed colors and system sans. Header/section headings expose heading
semantics. Permission icons are decorative because the state text explains
meaning. Candidate evidence labels expose text independent of color. Selection
controls expose checked state, label and tap action. Primary actions expose
button/busy/disabled semantics; navigation and icon actions have labels/tooltips.

`AppMotion.durationFor(context, …)` returns zero when platform animations are
disabled. Candidate selection transitions use this helper; scan progress already
uses the platform reduced-motion signal. Progress remains genuine and
indeterminate; no decorative loop was added. Existing result sheets/buttons
continue to support dynamic text scaling and scrolling. Prepared tests cover
color contrast, semantics, disabled primary action, long filename at 320dp / 200%,
category mapping, classification truth and content-width breakpoints. Existing
`test/ui/app_screens_test.dart` already contains prepared coverage for 320dp / 200%,
button wrapping/targets, reduced motion, modal scrolling, selection, long names,
truthful outcome/classification and preview placeholders. None were run in this
phase.

## 11. Representative UI integration

- `lib/features/recovery/recovery_screen.dart`: universal All File Recovery
  subtitle; responsive Home and result widths/gutters; `PermissionAccessRow`;
  canonical category icon map; real scan status; honest result badge and
  eligibility note; semantic selection; a primary restoration action; truthful
  warning treatment for restored-but-unverified outcomes. Existing native
  callback routing and scan orchestration are preserved.
- `lib/features/settings/settings_screen.dart`: adaptive `AppContentFrame`,
  `SafeArea`, and shared Settings navigation row; existing SAF/permission actions
  remain unchanged.
- `lib/features/diagnostics/diagnostics_screen.dart`: adaptive content frame and
  safe bottom inset. Engineering metrics remain isolated from ordinary Home.
- `lib/main.dart`: no routing, app ID, bridge, runtime or controller behavior
  changed; existing Material theme is the source of visual defaults.
- `pubspec.yaml`: unchanged; no font, asset or dependency was added.

## 12. Regression suite prepared (NOT EXECUTED)

New `test/ui/design_system_test.dart` prepares checks for required palette and
ThemeExtension, core AA contrast ratios, supported category icon mapping, E1 vs
E3 evidence labels, inconsistent evidence downgrade, selection semantics,
disabled primary-button semantics, verified vs unverified/mismatched restoration
integrity styling, narrow 320dp / 200% long filename layout and phone/tablet
responsive content breakpoints. The existing UI suite is preserved; related busy
button expectation reflects the visible “Starting…” state. These are prepared
assertions only, not passing tests.

## 13. Modified files and asset-size accounting

Production source:
- `lib/theme/design_tokens.dart`
- `lib/theme/app_theme.dart`
- `lib/components/app_components.dart`
- `lib/features/recovery/recovery_screen.dart`
- `lib/features/settings/settings_screen.dart`
- `lib/features/diagnostics/diagnostics_screen.dart`

Prepared test:
- `test/ui/design_system_test.dart`

Design documentation:
- `docs/PHASE_11_DESIGN_SYSTEM.md`
- `docs/DESIGN_AND_UX_STANDARDS.md`
- `docs/PHASE_11_FINAL_REPORT.md`

Asset size: existing hero is 383,029 bytes and was unchanged; no image/font
assets were added or removed. No binary or dependency size comparison was
measured because no build was performed.

## 14. Limitations and Phase 12 integration requirements

1. Apply the token system and semantic components to every customer-facing
   screen and sheet; migrate remaining feature-local spacing/color/icon literals.
2. Review every row/filter/dialog/permission state at 320dp, standard/tall phone,
   landscape, large text (including 200%), display-size changes and tablet; resolve
   any overflow/clipping/scroll traps from rendered tests.
3. Complete a visual hierarchy and interaction review for home, scan, category
   filters, selection, file details, archive/document/audio/video previews,
   partial scans, cancellations, permission changes and each restore outcome.
4. Verify actual screen-reader order/actions, contrast/focus at every state,
   reduced-motion behavior and accessible semantics on supported Android.
5. Review the existing photographic hero's artwork/source/license with the
   owner before release; do not claim the visual asset is approved by this phase.
6. Preserve the Phase 10 anti-fake accuracy/evidence gates, Phase 14 legacy
   restore compatibility blocker, offline-first policy and no-unsupported-claims
   standard. No root/all-files/private storage implication.
7. ZIP64 support remains subject to reconciliation/verification; no UI wording
   should imply it is proven. No backup/OEM/RAR/7Z/video/audio carving or
   permanently deleted recovery guarantee is introduced.
8. Keep every Phase 10 ledger item outstanding until owner-reported execution
   evidence exists. Do not treat visual foundation or these unrun tests as
   release verification.

## 15. Execution, repository and stop confirmation

No `flutter analyze`, `flutter test`, Kotlin tests, Gradle, APK/AAB, CI,
emulator, physical-device, benchmark, or screenshot rendering was performed.
No visual approval or app compile is claimed. Source inspection and static
color calculations are not runtime/rendering verification. The existing
Phase 10 commits remain intact; Phase 11 is committed locally and not pushed.
No GitHub credentials requested. **Phase 12 has not started.**
