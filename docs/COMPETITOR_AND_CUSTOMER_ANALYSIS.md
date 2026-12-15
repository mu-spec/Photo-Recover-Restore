# COMPETITOR AND CUSTOMER ANALYSIS

> **Evidence rule:** *Advertised* = what the store listing claims. *Verified* = what an
> independent source (the listing’s own data-safety figures, its own caveats, or a
> reproduced behaviour) proves. Nothing below fabricates reviews, ratings or capabilities.
> Listings were inspected on **2026-12-14** via Google Play. DiskDigger's listing was
> **re-inspected the same day for the expansion amendment** (figures consistent: 2.9★,
> ~0.51M reviews, 100M+ downloads, explicit All-Files + limited-non-root caveats —
> see §1.1 refresh note). **No competitor app was
> installed or executed in Phase 0** (owner-reserved device work — see validation plan).
> Ratings/download figures are the listing’s own displayed figures on that date and will drift.

---

## 1. Competitor snapshots (listing facts, 2026-12-14)

### 1.1 DiskDigger photo/file recovery — `com.defianttech.diskdigger` (Defiant Technologies, LLC)
- **Listing figures:** 100M+ downloads; rating displayed as **2.9★ with 518K reviews**
  (rating-breakdown header on the same page showed 506K — figures are live and inconsistent within the page; treat as ≈0.51M). Everyone. Tools category. 18 screenshots. Updated 21 Aug 2026.
- **Advertised:** Undelete/recover photos, videos, documents and other files from internal
  memory or external card; upload to Drive/Dropbox/email or save locally.
- **Listing’s own caveats (verified from its text):**
  - Requires **“Access all files”** permission to search all locations effectively.
  - Non-rooted = **“limited” search** of existing internal storage, thumbnail caches, databases.
  - Rooted = search “all of your device’s memory”.
  - Extra features: experimental “Clean up”, “Wipe free space”.
- **Data safety (listing-declared):** No data shared with third parties; **no data collected**; data encrypted in transit (in-transit claim sits oddly with “no data collected” — noted, not resolved here).
- **Review pattern visible on the listing itself (anecdotal, sampled):** top reviews include
  “shows the photos that are already on my phone 2–3 times repeatedly… didn’t get back a
  single deleted photo… shows ads”, a 3★ “lovely app that *ought* to work… have to have a
  ‘booted’ [rooted] device for full functionality”, and a 1★ warning that the app deleted
  un-albumed photos (unverified user claim — recorded as a *perception/trust* signal, not a proven behaviour).
- **Independent corroboration of limits:** third-party 2024–2026 reviews consistently describe
  the non-root mode as low-resolution thumbnails and repeated existing files, with full
  recovery gated behind root and the Pro tier. (Developer FAQ behaviour matches the listing caveats.)

### 1.2 Photo Recovery, File Restore — `com.gopix.recoveryallfiles` (GoPix Studio)
- **Listing figures:** 100K+ downloads; **5.0★ from only 5 reviews** (statistically meaningless);
  Contains ads + In-app purchases; Everyone; 6 screenshots; updated 7 Dec 2026.
- **Advertised scope (very broad):** JPG/PNG/GIF/HEIC/RAW images **plus** MP4/MOV/MKV video,
  MP3/M4A/WAV audio, PDF/DOCX/XLSX/PPT/TXT documents; duplicate-file review; filters by
  type/date/size; **WhatsApp message-text capture via Notification Access** (captures text
  from *future* notifications; explicitly does not open chats/databases).
- **Honest caveats in its own listing (verified):** “Recovery is not guaranteed… overwritten,
  permanently deleted, stored only online, restricted by Android, or protected by another app.”
  Local processing claim.
- **Data safety (listing-declared) — materially worse than rivals:** *may share* Photos/videos,
  Audio and Files/docs with third parties; *may collect* Location, App activity and 2 others.
  For a photo-recovery utility this is a serious trust/Play-policy exposure.
- **Assessment:** Breadth-first positioning (every file type + unrelated notification feature),
  ad/IAP monetisation, thin review base (5 reviews at 5.0★ proves nothing), and data-sharing
  declarations that contradict the category’s privacy expectations. Its *honest caveat paragraph*
  is the strongest part of the listing — and still leaves the core question (“which results are
  genuinely deleted vs merely existing?”) unaddressed.

### 1.3 Photos Recovery: Restore Image — `com.unlose.app` (Mulhimfy)
- **Listing figures:** 5K+ downloads; **no star-rating aggregate displayed** (effectively
  unrated/early at inspection); Everyone; **35 screenshots**; updated 9 Dec 2026.
  Declared: Free, no ads, no IAP, no account, “no internet permission”, no data collected/shared.
- **Advertised (unusually detailed and unusually honest in places):**
  - Looks in phone trash, gallery/file-manager recycle bins (with days-left), thumbnail caches,
    hidden copies from chat/social apps, memory cards.
  - **Shizuku** (no root) to read caches Telegram/gallery/browsers keep in `Android/data`.
  - “Deep scan rebuilds whole images packed inside cache files.”
  - **“SD card recovery through a USB card reader”** for camera/drone/phone cards, even after format.
  - Cloud bins: “open the Google Photos bin, Drive, OneDrive and other trash folders in one place.”
  - Also: video/audio/document recovery, a passcode **photo vault**, bulk restore, themes.
  - Its own honesty paragraph: *“On the phone’s own storage, once a file is gone from every bin
    and cache, Android erases its space and no app can bring it back.”*
- **Verified vs advertised:** The honesty paragraph is technically correct and matches §7 of the
  PRD. Everything beyond it is **advertised only** in Phase 0:
  - *Shizuku reading `Android/data`* — plausible for that app (Shizuku is a privileged helper),
    but it is **outside our locked spec** (no Shizuku) and outside normal Play-app sandboxing; we will not copy it.
  - *USB card-reader sector recovery* — mechanism unexplained in the listing. **Corrected assessment (Phase 1):** sector-level reading of a *removable* card via authorised **USB Host mass-storage communication** (app-implemented BOT/SCSI + FAT parser) is conditionally feasible and is a legitimate technique class (T-25, our Phase 16). It must not be confused with internal block-device access. Whether *this app* actually does raw-cluster carving remains **unverified** — file-level scanning of a mounted reader volume would also match weaker wording.
  - *“Open the Google Photos bin”* — there is no public API for another app’s Google Photos trash; at best this is screening/deep-links per provider. **Unverified as worded.**
  - *“All files access is used only to read bins, caches and hidden folders”* — still requires a Play All-Files declaration to publish with that permission (compatibility doc); the listing does not show how approval is handled.
- **Assessment:** The most technically literate rival listing, and the closest to our honesty
  position — wrapped around scope we deliberately exclude (video/audio/docs/vault, Shizuku,
  cloud-bin aggregation) and two claims (USB raw recovery, Google Photos bin) that need
  mechanism proof before anyone repeats them. Small audience (5K+) means little field evidence either way.

## 2. Advertised vs verified — summary matrix

| Claim pattern across rivals | Status | Our position |
|---|---|---|
| “Recover deleted photos” from trash/bins/caches on a non-rooted phone | **Verified feasible** for MediaStore trash + surviving copies (T-01–T-06, T-15) | Core product — with evidence labels |
| Non-root scans return mostly thumbnails/existing files | **Verified** (DiskDigger’s own caveat + reviews + Android model) | Solved by active-exclusion + thumbnail labelling, not by bigger numbers |
| Root/Shizuku unlocks “full” internal recovery | Advertised; true only in the sense of privileged block/file access — **excluded by our spec** and risky for users (rooting can wipe data) | Never offered; Recovery Assistant explicitly advises against rooting/flashing as a recovery step |
| USB card-reader recovery of formatted cards | **Conditionally feasible technique** via USB Host mass storage (T-25); Unlose’s actual mechanism **unverified**; file-level card scanning feasible (T-04) | v1: file-level only. Raw removable-card clusters = Phase-16 conditional spike (T-25) |
| Cloud-bin aggregation (Google Photos/Drive/OneDrive trash) | **Unverified as API**, feasible only as per-provider guidance/deep-links | Guidance only, labelled as such |
| Video/audio/documents “recovery” | Advertised by all three | **Out of scope** — photo-only focus is a deliberate quality/trust position |
| “Recover everything / guaranteed” | None of the three listings quite say this in inspected text (GoPix/Unlose explicitly disclaim) | We also never say it — deceptive-behaviour policy + ethics |

## 3. Customer problems — evidence mapping

| # | Customer problem (from owner brief) | Evidence it hurts users today | Our countermeasure (PRD/architecture ref) |
|---|---|---|---|
| C1 | Existing gallery photos falsely shown as deleted | DiskDigger listing’s own top review: same photos shown 2–3×, zero truly deleted returned | Active-gallery exclusion by construction (T-19); E1 tier requires IS_TRASHED proof (T-21) |
| C2 | Unsuccessful / misleading recovery | 2.9★ across ~0.5M DiskDigger reviews; “ought to work” 3★ pattern | Honest terminal states (Partial/Failed named per-source); validated-only presentation |
| C3 | Duplicate photographs | Same review pattern; GoPix markets “duplicate review” as a feature | SHA-256 grouping with counts (T-18); similarity grouping without deletion (T-20) |
| C4 | Irrelevant icons, stickers, ads | Chaotic mixed lists reported in multiple DiskDigger reviews; APK/cache asset images are abundant | Relevance filter with transparent hidden-counts (architecture §6.2) |
| C5 | Low-res thumbnails passed off as originals | Recurring DiskDigger complaint; structurally invited by non-root scan design | True dimensions on every card; thumbnail-class labelling (T-07/T-08/T-22) |
| C6 | Slow / incomplete / endless scanning | Common review theme in category; no rival publishes scan-accounting | Coordinator with per-source outcomes + cancellation + 2–5 s first-results / 10–15 s typical targets, never silent truncation |
| C7 | Corrupted recovered photographs | Truncated carves presented as photos (category-typical) | Structural decode gate; byte-identical restore or reported failure (T-09–T-14, T-24) |
| C8 | Failed restoration | Restore-by-re-encode / wrong-destination bugs | Dual restore paths + SHA-256 verify + collision-safe publish (T-24) |
| C9 | Excessive memory/battery/storage | Full-res in-memory scans in naive implementations | Streaming pipeline, bounded concurrency, sampled probes (architecture §11) |
| C10 | Confusing UI, unnecessary permissions | GoPix notification-access + location/data-sharing scope creep; DiskDigger All-Files framing | One action, in-context permissions, no network permission, seven domains, honest badges |

## 4. Positioning

- **Vs DiskDigger (scale incumbent, 100M+, 2.9★):** we do not compete on “deepest scan” rhetoric
  (its depth needs root). We compete on *trustworthy results*: confirmed-vs-copy-vs-thumbnail
  labelling, zero existing-photo presentations, and a premium, calm UX. Its review base proves
  the market’s #1 pain is fake success, not missing features.
- **Vs GoPix (broad-scope, ads/IAP, 5-review 5.0★):** photo-only focus, no ads, no data sharing,
  no unrelated notification features. Its data-safety declaration is the anti-brand for our privacy stance.
- **Vs Unlose (honest-but-expansive, 5K+):** adopt its candour about internal-storage limits;
  reject Shizuku, vault, multi-media scope and unverified USB/cloud-bin claims. It proves a
  *no-ads/no-account/no-internet* recovery app is publishable and comprehensible — and leaves
  the premium-design + evidence-labelling gap open (35 screenshots of feature sprawl vs one clear job).

## 5. What we will NOT copy
1. Presenting existing files as recovered; inflating counts. 2. Root/Shizuku paths.
3. All-media scope creep. 4. Ads/IAP pressure during a distressed moment. 5. Notification/
location/data-sharing extras. 6. Mechanism-free claims (USB sectors, cloud bins).
7. “Wipe free space / clean up” destructive extras anywhere near a recovery flow.

## 6. Risks this analysis surfaces for us
- **Rival honesty raising the bar:** Unlose’s candour means “we’re honest” alone won’t differentiate — labelling *mechanics* (evidence tiers, dimensions, per-source accounting) must be visibly superior.
- **All-Files expectations:** DiskDigger/Unlose train users to expect a big permission toggle. Our baseline-without-it must explain itself in one plain sentence and still feel complete.
- **Small-sample traps:** GoPix’s 5.0★/5 and Unlose’s unrated listing warn against reading competitor “quality” from stars — our validation (not store ratings) is the quality gate.

## 7. Sources (inspected 2026-12-14)
- Play listings: `com.defianttech.diskdigger`, `com.gopix.recoveryallfiles`, `com.unlose.app`
  (including each listing’s data-safety declarations and, for DiskDigger, the reviews rendered on its page).
- DiskDigger third-party reviews (2024–2026) corroborating the non-root thumbnail/existing-file limits.
- Android developer documentation on MediaStore trash, scoped storage and All-Files Access (see compatibility doc §10).
