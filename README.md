<div align="center">

<img src="assets/logo.webp" alt="Hina" width="128">

# Hina Mobile

</div>

---

> [!NOTE]
> Active development on `dev`. Back up local profiles before upgrading.

---

Hina Mobile is an Android client for the Hina task planner built with Kotlin and Jetpack Compose. It provides Planify-style navigation with tablet layout adaptation, encrypted offline SQLite storage, delta sync with [Hina Server](https://github.com/yrmuq/hina-server), and three selectable push wake transports.

---

## Features

- **Planify-style adaptive UI** — navigation drawer on phones and permanent sidebar on tablets with Inbox, Today (Overdue + Today), Tomorrow, Next, Recurring, Completed, collapsible project tree, tags, Trash, and inline quick capture.
- **Full recurrence & reminders** — scheduled and after-completion rules (custom interval, weekdays, last day of month, end date, max count), overdue missed badges (`×N`), Days/Hours/Minutes local reminders, and direct "Complete" actions inside notifications.
- **Rich task details** — Markdown preview, subtasks, immutable comments, priorities (P1–P4), task & project colors, emoji picker, clickable web and file/SMB/NFS links, gallery & full-resolution camera attachments, ICS import.
- **Three push transports** — Firebase Cloud Messaging (dynamically configured from server), UnifiedPush (including ntfy), and DirectSync foreground long polling, alongside periodic WorkManager sync.
- **Android integrations** — home screen Today widget, Share menu (`ACTION_SEND`) quick task creation, Light/Dark/System themes, Auto/English/Русский switching, cryptographic `serverId` domain-change verification, session and n8n/MCP token management.

---

## Installation & Usage

Development APK builds are produced on `dev` via GitHub Actions. See [docs/errors.md](docs/errors.md) for error codes.

---

## License & Attribution

[GNU General Public License v3.0](LICENSE)
