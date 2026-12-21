## Required Behavior

- Schedule reminders locally because delivery must survive a disconnected server.
- Keep direct and UnifiedPush modes usable without Google services so transport selection remains meaningful.

## Background access

- Serialize refresh and session replacement across foreground and background sync. Long polling must release the network mutex while waiting. Keep periodic work after the direct service stops.
- Encrypt staged images with a profile and file identifier as authenticated data. Persist upload mappings to keep mutation retries stable.
