<div align="center">

<img src="assets/logo.webp" alt="Hina" width="128">

# Hina Mobile

</div>

---

> [!NOTE]
> Active development on `dev`. Back up local profiles before upgrading.

---

Hina Mobile is an Android client for the Hina task planner built with Kotlin and Jetpack Compose. Its phone and tablet layouts share a task list and editor. It supports encrypted offline SQLite storage, delta sync with [Hina Server](https://github.com/yrmuq/hina-server), and three selectable push wake transports.

<table align="center"><tr><td align="center"><img src="assets/screenshot-dark.webp" alt="Dark Theme" width="320"><br>Dark Theme</td><td align="center"><img src="assets/screenshot-light.webp" alt="Light Theme" width="320"><br>Light Theme</td></tr></table>

---

## Features

- **Adaptive layout** — a navigation drawer on phones and a resizable sidebar on tablets. Browse Inbox, Today, Upcoming, Completed, All tasks and Labels. Project rings show completion progress. Reschedule overdue tasks together and undo the move.
- **Full recurrence & reminders** — scheduled and after-completion rules (custom interval, weekdays, last day of month, end date, max count), overdue missed badges (`×N`), Days/Hours/Minutes local reminders, and direct "Complete" actions inside notifications.
- **Rich task details** — Markdown preview, subtasks, immutable comments, priorities (P1–P4), task & project colors, emoji picker, clickable web and file/SMB/NFS links, gallery & full-resolution camera attachments, ICS import.
- **Three push transports** — Firebase Cloud Messaging (dynamically configured from server), UnifiedPush (including ntfy), and DirectSync foreground long polling, alongside periodic WorkManager sync.
- **Android integrations** — home screen Today widget, Share menu (`ACTION_SEND`) quick task creation, Light/Dark/System themes, Auto/English/Русский switching, cryptographic `serverId` domain-change verification, session and n8n/MCP token management.

---

<details>
<summary><h2>Controls & Shortcuts</h2></summary>

| Input | Action |
|---|---|
| Panel button | Show or hide navigation. Drag the divider on a tablet to change the width. |
| Navigation menu | Open settings, Tomorrow, Recurring or Trash, or reorder projects. |
| Sort menu | Change sorting, expand or collapse subtasks, or enter manual reorder mode. |
| Task title or + | Edit a task or add one. Use the calendar, attachment, label, priority, reminder, repeat and link buttons for more options. |
| Checkbox | Complete a task. Use Undo to reverse the last action. |
| Reschedule | Choose a date and confirm how many overdue tasks to move. |

Rescheduling preserves times and repeat rules. A conflicting date, project or permission change cancels the local batch.

</details>

---

## Installation & Usage

Development APK builds are produced on `dev` via GitHub Actions. See [docs/errors.md](docs/errors.md) for error codes.

Hina and Hina dev install side by side and keep separate local data. Neither updates the old `dev.hina` app. Keep that app installed until you have synced your tasks and checked them in the new app. Local-only tasks stay in the old installation.

For Firebase Cloud Messaging, register both Android apps in the same Firebase project. Copy each Firebase App ID into the corresponding field of the server's `firebase.json`.

| App | Android package name | Firebase App ID field |
|---|---|---|
| Hina | `io.github.yrmuq.hina.mobile` | `app_id` |
| Hina dev | `io.github.yrmuq.hina.mobile.dev` | `dev_app_id` |

---

## License & Attribution

[GNU General Public License v3.0](LICENSE) · [Bundled notices](src/main/assets/NOTICE)

| Component | Upstream | License | Integration details |
|---|---|---|---|
| Cantarell | [GNOME/cantarell-fonts](https://gitlab.gnome.org/GNOME/cantarell-fonts) | OFL-1.1 | Regular and bold typefaces |
| Symbolic icons | [skyarse/Planlet](https://github.com/skyarse/Planlet) | GPL-3.0 | Navigation and toolbar vectors |
| Lucide | [lucide-icons/lucide](https://github.com/lucide-icons/lucide) | ISC and MIT | Vector controls |
