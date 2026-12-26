## Required Behavior

- Keep the release and dev application IDs separate for side-by-side installation and Firebase registration. Android isolates their profiles from each other and from the older `dev.hina` app.
- Schedule reminders locally because delivery must survive a disconnected server.
- Keep DirectSync and UnifiedPush usable without Google services; dynamically initialize Firebase from server push config only when FCM mode is selected.
- Key online profiles by `serverId|accountId` and verify cryptographic server identity (`POST /api/v1/identity/verify`) before changing the server domain.
- Keep CalDAV import strictly one-time and read-only; never persist CalDAV server URLs, usernames, or passwords.
- Model subtasks as full-fledged tasks linked via `parent`; subtasks default to their parent's project, priority, color, date, and recurrence on creation, may be moved to their own project without losing their parent link, and are never auto-split by inbox/date routing. Same-project descendants cascade on move/trash/restore.

## Background Access

- Serialize refresh and session replacement across foreground and background sync. Long polling must release the network mutex while waiting. Keep periodic work after the direct service stops.
- Encrypt staged images with a profile and file identifier as authenticated data. Persist upload mappings to keep mutation retries stable.

## Signing

- Dev APKs use a consistent signing key for updates within the dev application ID. The isolated `sign` job uses secrets `HINA_ANDROID_DEV_KEYSTORE` / `HINA_ANDROID_DEV_PASSWORD` (alias `hina-dev`, pinned cert SHA-256 `8c27677885a7b46d6a3a25a6936742fef0ec99b49fe4e013e6b87ee210dd1393`).
- Release APKs use separate secrets `HINA_ANDROID_RELEASE_KEYSTORE` / `HINA_ANDROID_RELEASE_PASSWORD` (alias `hina-release`, pinned cert SHA-256 `2efc4cea3d5d678185263ffc0375132b765ce8bcaeadaaf26d200944ccf17d48`).
- Keep migration sources available. Save new children with their parent, and reconcile permanent removal only from server acknowledgements. Never use a shared default for private recovery.
- Read the encrypted edit journal before using a profile. Clear the journal only in the same transaction as the replacement profile. Older builds cannot read uncheckpointed edits.
