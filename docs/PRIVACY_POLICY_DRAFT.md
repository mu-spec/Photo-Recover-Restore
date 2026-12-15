# Privacy Policy — Draft for Owner and Legal Review

> **Not publishable as-is.** This document contains unresolved operator/contact/URL fields. It is not legal advice and does not identify the developer or establish compliance. The owner must review actual release behavior and supply their legal details through an appropriate secure publishing process, not chat.

**Effective date:** [OWNER TO SET]
**App:** All File Recovery
**Operator:** [OWNER LEGAL NAME / ENTITY AND JURISDICTION]
**Contact:** [OWNER PRIVACY / SUPPORT CONTACT]
**Public policy URL:** [OWNER-HOSTED HTTPS URL]

## What the app does

All File Recovery is intended to process files locally on your Android device, within the access you grant Android and the app. It may inspect selected media or user-authorized folders, validate candidate content, show previews derived from that content, and copy eligible items when you explicitly request restoration. Recovery depends on data that remains accessible; permanently deleted items and protected/manufacturer locations may not be recoverable. A preview or surviving copy is not proof of an original deleted file.

## Information processed

Depending on your actions and Android permissions, the app may process file bytes, names, content URIs or paths, format, size, timestamps, hashes, preview data, scan results, permission state and restoration transaction state. The source design intends this processing to occur on-device. Android itself and other apps/providers may separately process data under their own policies.

The app does not intend to require an account or include advertising, analytics, cloud processing or automatic diagnostics. These statements must be confirmed against the exact release build and all third-party libraries before publication. If that audit finds any collection or transmission, revise this policy and the Play Data Safety answers before release.

## Permissions and choices

Android may ask for category-specific photo, video or audio access when you start a related operation. You can deny or limit access; other supported categories may remain available. You may authorize selected folders through Android's system picker. Access is limited to what Android grants and can be revoked in Android settings. The app does not claim to access other apps' private data, Android/data, Android/obb, Secure Folder, another profile, or unrestricted storage.

## Storage, retention and deletion

Scan and restore state may be held temporarily in app-private storage. A local restoration journal is used to track incomplete operations and prevent unsafe cleanup; source changes explicitly exclude this journal from cloud backup and device transfer. Publicly restored files remain in the location chosen/used by Android and are under your control. Uninstalling the app or clearing app data may remove app-private state, but does not necessarily remove restored public files. Exact retention, cache cleanup and backup behavior require release verification and must be updated here if different.

## Sharing and network

The app does not intend to upload your files or share them with the operator. If you explicitly choose an Android open/share action for an authorized restored file, Android may provide temporary read access to the chosen target app. Do not share content unless you trust the recipient. Verify the release build and dependencies for network activity before making a definitive no-transmission claim.

## Security and limitations

The app aims to preserve originals, validate copied output, avoid overwriting existing files, and fail closed when a safe destination is unavailable. Some Android versions/filesystems or document providers may not support a safe restore path. No recovery, availability, security, or compatibility guarantee is made. This section must match verified release behavior.

## Children and changes

[OWNER: supply age/children policy if applicable.] This draft does not establish an age rating. The owner will update the policy and effective date if app features, dependencies or data practices change.

## Contact and rights

Questions or privacy requests: [OWNER CONTACT / PROCESS]. Jurisdiction-specific rights, controller identity, retention, lawful bases, complaint authority, and response periods require owner/legal review and completion before publication.

---

## Owner publication checklist

- [ ] Confirm exact app/release identity, operator and jurisdiction.
- [ ] Audit release binary, all SDKs, logs, network, backup, permissions, sharing and data lifecycle.
- [ ] Complete legal disclosures and user-rights process appropriate to supported territories.
- [ ] Host this policy at a stable publicly accessible HTTPS URL, link it in-app and in Play Console.
- [ ] Synchronize policy, Play Data Safety and listing. Do not publish placeholders.
