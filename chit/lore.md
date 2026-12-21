## Required Behavior

- Schedule reminders locally because delivery must survive a disconnected server.
- Keep DirectSync and UnifiedPush usable without Google services; dynamically initialize Firebase from server push config only when FCM mode is selected.
- Key online profiles by `serverId|accountId` and verify cryptographic server identity (`POST /api/v1/identity/verify`) before changing the server domain.

## Background Access

- Serialize refresh and session replacement across foreground and background sync. Long polling must release the network mutex while waiting. Keep periodic work after the direct service stops.
- Encrypt staged images with a profile and file identifier as authenticated data. Persist upload mappings to keep mutation retries stable.
