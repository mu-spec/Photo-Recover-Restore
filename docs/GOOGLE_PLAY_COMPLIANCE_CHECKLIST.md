# Google Play Compliance Checklist — Draft, Not Submitted

**Decision status: NOT READY FOR SUBMISSION.** A source target of API 36 is not policy approval. Recheck current requirements in Play Console and official policy pages immediately before submission. Policy changes and account-specific review may apply.

## App and release configuration

- [ ] Confirm permanent ID `app.photorecovery.photo_recovery` and owner-controlled Play listing/operator details.
- [ ] Reconcile target API 36 against current new-app/update rule and effective date in Play Console.
- [ ] Build signed release AAB only after separate authorization; verify release variant, signing owner workflow, version code/name, ABI contents (`arm64-v8a`, `x86_64`), min API 24 and target API.
- [ ] Remove debug signing from production release. Configure owner-managed signing outside this repository/chat; never commit or request signing secrets.
- [ ] Inspect final merged release manifest and all SDK permissions/components/queries/network endpoints.
- [ ] Verify 16 KB page-size compatibility of every native library in the produced artifact; source `useLegacyPackaging=false` is not proof.
- [ ] Review resolved dependency inventory, licenses, provenance, known vulnerabilities and privacy behavior.

## Permissions and core functionality

- [ ] Define each permission by user-facing core feature and category; explain why system picker/SAF is insufficient for the claimed workflow.
- [ ] Complete Play Photo/Video Permissions declaration if broad `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` remain. Attach accurate demo video/test credentials only if requested by Play and applicable.
- [ ] Review `READ_MEDIA_AUDIO` necessity and user-facing disclosure; no unrelated permission.
- [ ] Verify contextual permission requests, separate category behavior, selected-media-only state, denial/resume/revocation, Android 14+ reselection, and no coercion.
- [ ] Confirm no `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, hidden APIs, root or unauthorized protected-folder access.
- [ ] Validate all restoration mechanisms and accurately label unsupported destinations/lanes; no recovery guarantee.

## Privacy, Data Safety and user data

- [ ] Finalize owner-approved privacy policy and publicly hosted HTTPS URL; operator identity/contact and effective date must be supplied by owner outside chat.
- [ ] Audit runtime data flows, app storage, system shares, SDKs, crash reporting, logs, backup, transfer and retention against policy and Data Safety.
- [ ] Confirm journal exclusion rules on eligible Android versions/device-transfer paths.
- [ ] Submit Data Safety only after inspecting exact resolved release dependencies and their behavior. Ensure form matches collection/sharing/ephemeral processing, security and deletion practices.
- [ ] Publish in-app privacy policy access and store listing URL; provide account deletion only if accounts/data are actually introduced (currently none intended).

## Listing, content and assets

- [ ] Use truthful description: recovery is limited by accessible remnants/permissions; no promise of permanent-deletion recovery or protected/OEM bin access.
- [ ] Remove any claim that ZIP64, manufacturer bins, backup formats, broad device coverage, or performance are verified unless supported by evidence.
- [ ] Complete App Content, content rating, target audience, ads declaration (no ads intended), app access and privacy declarations accurately.
- [ ] Verify screenshots, icon, feature graphic, trademarks and bundled hero artwork licenses/credits; clear rights for commercial distribution.
- [ ] Add support/contact, territory/availability, localization, title and legal notices from owner-approved sources.

## Current evidence ledger

| Item | Current source observation | Status |
|---|---|---|
| Application ID / min API / target API / ABI filters | Gradle source says ID fixed, min 24, target/compile 36, arm64-v8a and x86_64 | Source only |
| Production INTERNET permission | Not in inspected main manifest; debug/profile declare it | Merged manifest uninspected |
| Release signing | Debug signing assignment removed; no owner-managed release signing config supplied | **Release blocker** |
| Photo/video permission review | Broad media permissions declared in source | Play declaration not submitted/reviewed |
| Backup rules | Backup disabled; root/files/database/shared-preference/external domains excluded in legacy and Android 12+ cloud/device-transfer rules | Runtime behavior unverified |
| Privacy/Data Safety | Drafts only | Owner + dependency audit required |
| 16 KB / artifact / ABI | No AAB/APK built | Not verified |
| API 24–28 restore | Local system external-storage SAF picker source; no WRITE_EXTERNAL_STORAGE prompt or direct-write restoration path | Provider/lifecycle verification outstanding; no compatibility claim |
| Play approval | No forms submitted | Not approved |
