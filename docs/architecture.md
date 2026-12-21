# Hina Mobile · Android design

This document defines a planned Kotlin and Jetpack Compose client. Follow the [shared planner rules](https://github.com/yrmuq/hina-server/blob/main/docs/planner.md), [replication contract](https://github.com/yrmuq/hina-server/blob/main/docs/sync.md) and [acceptance examples](https://github.com/yrmuq/hina-server/blob/main/docs/examples.json).

## Interaction

Use Planify as a reference for list hierarchy and fast capture. Phones use a navigation drawer, primary list and focused detail screen. Tablets use a persistent sidebar and adaptive list/detail layout. Preserve navigation, scroll and selection across rotation, process recreation and split screen. Keep list actions reachable with TalkBack, large fonts and touch targets.

Offer Inbox, Today with Overdue first, Tomorrow, Next starting tomorrow, Recurring, Completed, nested projects, tags, search, trash and settings. Hide bound containers. Show one due control with optional time and multiple reminder offsets. Show a missed-count badge, not a row per missed day. Keep ordinary shared completions struck through in the member color with a text identity. Route completed occurrences directly to Completed. Show pending changes and let users resolve overlapping edits explicitly.

Provide a list widget, launcher quick capture, Android Sharesheet target, camera, photo picker and notification actions. Validate incoming intents and content lengths. Copy temporary URI grants to private staging before acknowledging offline saves. Confirm destination before sending shared content to a shared project. Open resource references only after user action using an authorized content URI or supported external handler. Never assume a Linux mount exists on Android.

## Data boundary

Run a first prototype against the [Rust crate in hina-desktop](https://github.com/yrmuq/hina-desktop/blob/main/docs/architecture.md). Pin generated UniFFI bindings and native libraries to the same revision. Measure real device cold start, frame timing, payload copying, memory and package size against a native batch baseline. If the bridge fails the [performance gates](https://github.com/yrmuq/hina-server/blob/main/docs/delivery.md), keep Compose independent of the replacement adapter.

Expose immutable view state from ViewModels through lifecycle-aware flows. Use stable list keys and paged snapshots. Cancel subscriptions on profile change. Keep disk, network, FFI and bitmap decoding off the main thread. Use a single database owner shared by widgets, screens and workers. A command commits local state and an outbox entry together. Reopen after process death without losing either. Defer network work until credentials and connectivity are available.

Use native invitation redemption, password and TOTP screens. Wrap local keys with Android Keystore and isolate profiles. Exclude secrets, staged uploads and the encrypted database from automatic cross-device backup. Handle key loss explicitly before resetting any local data. Use generic lock screen content by default. Check the account and current rights again before processing notification actions. Keep administration out of the app.

## Delivery choices

Select one remote transport per device. On change, register the new route, retire the previous one and deduplicate by account and event ID during overlap. The server outbox is authoritative. All transports wake the same authorized pull path.

| Mode | Behavior and fallback |
|---|---|
| Firebase Cloud Messaging | Opt in when configured and available. Handle token rotation. Do not require Google services for other modes |
| UnifiedPush | User selects an installed distributor such as ntfy. Handle endpoint renewal, removal and unavailable distributors |
| Direct | Maintain a connection while allowed. Use bounded reconnect backoff. Respect user-visible service and OS limits. Resume with scheduled sync and on foreground entry |

Do not promise a permanently running socket. Account for [Android foreground service time limits](https://developer.android.com/develop/background-work/services/fgs/timeout). Show transport health and last successful sync. Keep push payloads minimal. WorkManager retries durable uploads and pulls. Treat push as a hint and recover missed events by cursor.

Local reminders do not depend on push. Schedule the next eligible alarm with a stable task, occurrence and offset identity. Reconcile after reboot, time or zone changes, completion, edits and permission changes. Respect notification and exact-alarm permissions. Explain degraded timing when unavailable. Never apply a stale completion action to a later occurrence.

## Localization and acceptance

Bundle English and Russian Android resources with English fallback, manual choice and automatic system locale. Apply light, dark and automatic theme live. Version the same complete Unicode Emoji dataset as desktop through Renovate, testing fallback rendering of new sequences. Keep transport, theme, language and file mappings local.

Exercise real devices with and without Google services, denied permissions, battery saver, reboot, process kill during a camera import, an expired grant, a changed server hostname and offline completion on two devices. Verify no duplicate reminders after transport switching, no cross-profile widget data, correct Next overlap, and successful recovery of a staged upload after restart. Measure phones and tablets with both languages and enlarged fonts.
