# Google Play Photo/Video Permission Declaration — Owner Review Draft

**Not a submission and not an assertion of eligibility or approval.** Current Play policy and Console questions must be checked at submission. Complete only with the actual release artifact, operator and demonstration available.

## Candidate declaration text (subject to product/policy review)

**Core user-facing function:** The app helps a user inspect media and other files that Android exposes to the app, validate potential remnants/copies, preview selected candidate bytes and restore eligible items through documented Android mechanisms. It does not guarantee recovery of permanently deleted data and cannot bypass Android protections.

**Why photo/video library access may be requested:** Photo and video categories are first-class, separately selected user workflows. When a user starts a relevant scan, the app requests only the corresponding category permissions and recomputes state from Android. On supported Android versions it represents selected visual-media access separately from full access. The intended user benefit is searching the media scope the user authorized, not collecting or uploading their library.

**Why a system picker alone may not meet the claimed workflow:** A one-item picker grant would not provide the intended scan over the user's authorized photo/video collection. This argument must be verified against current Play policy and the actual functionality/reviewer guidance; if the policy does not permit broad access for this use case, use permitted picker-based scope or narrow/remove the affected feature and permissions.

**Data handling claim, conditional:** App source is designed for offline/on-device processing with no account, ads, analytics or cloud feature. Before submitting, inspect merged release manifest, resolved/transitive SDKs, network code and artifact; do not rely on source comments or this draft as evidence.

## Permission inventory to reconcile with built manifest

- `READ_MEDIA_IMAGES` — declared; photo scope.
- `READ_MEDIA_VIDEO` — declared; video scope.
- `READ_MEDIA_VISUAL_USER_SELECTED` — declared; API 34+ selected visual access.
- `READ_MEDIA_AUDIO` — declared separately; confirm current Play policy, core need and required disclosures.
- `READ_EXTERNAL_STORAGE` max API 32; `WRITE_EXTERNAL_STORAGE` max API 28 — legacy access/public restore source, verify necessity and behavior by API.
- No `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, location, contacts, SMS, accessibility-service, or unrelated permission intended.

## Evidence needed before owner submission

- [ ] Final AAB and exact version/build; merged release manifest, SDK list and permission report.
- [ ] Screen recording showing user-initiated feature, context, granular request, denial/selected access, and truthful partial-result behavior.
- [ ] Explanation and evidence for why system photo picker/SAF is inadequate for each permission retained.
- [ ] Verify effective API 36 targeting rule/current Play Console declaration form.
- [ ] Owner fills app name, developer identity, support contact, URLs and any Play-only reviewer information securely in Play Console. Do not place legal details or credentials in source/chat.
- [ ] Remove permissions/features if Play eligibility cannot be substantiated.

**State:** draft only; no submission, review or approval has occurred.
