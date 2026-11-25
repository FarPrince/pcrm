# Personal CRM for Galaxy S25+: feasibility study and accepted suggestions

Status: suggestions accepted 14 Nov 2026; mockup accepted 15 Nov 2026. The app (`android/`) and desktop side (`desktop/`) are built and were tested on an emulator on 15 Nov 2026; see `README.md` for what is and is not checked. The device spike in `spike/` was later run on the S25+, and WhatsApp and Instagram messages and calls have since been checked there (see `README.md`). One limit found during the build that this study missed: RCS chats are not readable, only classic SMS.

## Verdict

Feasible as a sideloaded personal app, with one structural limit: Android can see incoming WhatsApp and Instagram notifications, but it cannot see messages you send in those apps or read past chat history. Everything else is either fully supported or has a workable substitute.

## Decisions

| Topic | Choice |
|---|---|
| Detecting your outbound WhatsApp/Instagram contact | Opening a chat from the CRM counts as contact, with one-tap undo |
| Desktop | Browse and edit on this computer, two-way sync, no cloud |
| Message text | Metadata only (who, when, channel); no text stored |
| Widgets | Yes, resizable |
| On-device AI | Skipped for now: no Gemini Nano, no Gemma. Rules only |

## Feasibility by requirement

| Requirement | Rating | How | Limits |
|---|---|---|---|
| Read contacts, full contact data | Full | `READ_CONTACTS` | None |
| Calls and SMS, both directions, with history | Full | `READ_CALL_LOG`, `READ_SMS` | Play Store forbids these for most apps; fine for a sideloaded personal app |
| Incoming WhatsApp/Instagram activity | Partial | Notification listener service | Only from install day onward; nothing when a chat is muted or already open; Android 15+ sometimes hides the sender name on messages it thinks contain codes |
| Outgoing WhatsApp/Instagram activity | Not available | Substitute: tap-through from the CRM, plus quick manual log | Chats started directly in those apps are missed unless logged |
| Match WhatsApp notification to a contact | Good | WhatsApp shows your saved contact name; match on name, fall back to number | Group chats need separate handling; exact notification fields need a test on the phone |
| Match Instagram notification to a contact | Manual | Notification gives a display name; you link it to a contact once, then it sticks | You type the Instagram username once per person so the chat link works |
| Open WhatsApp chat directly | Full | `https://wa.me/<number>` | None |
| Open Instagram DM directly | Good | `https://ig.me/m/<username>` (documented by Meta) | Needs the username; needs a test on the phone |
| Tiers, queue rotation, tier board | Full | App logic over a local database | None |
| Pending view (call back, text back, reach out) | Good | Missed calls, unanswered SMS, unanswered incoming notifications, overdue tier members | "Unanswered" for WhatsApp/Instagram clears on tap-through or manual dismiss, since replies sent elsewhere are invisible |
| Sync to this computer | Full | Syncthing (installed here at `/usr/bin/syncthing`) plus Syncthing-Fork on the phone | Syncs when both devices are on and reachable |
| Resizable widgets | Full | Jetpack Glance with responsive sizes | Widgets cannot use Expressive motion; they refresh on data change, not continuously |
| Material 3 Expressive | Full | Compose Material3 1.5.0 (release candidate as of 4 Nov 2026) | `LoadingIndicator` and `MaterialShapes` still experimental |
| Installing on the phone | Full for now | `adb install` from this computer | Android SDK is not installed here yet. Google's developer verification goes global in 2027; a free limited-distribution account (up to 20 devices, no ID) covers this. Whether adb installs are exempt is not confirmed |

Not yet tested on a device: the exact fields in WhatsApp and Instagram notifications, and the Instagram DM link. Both need a one-day spike on the phone before the build commits to them.

## On-device AI (deferred)

No AI model ships in the first version. What was found, for when this is revisited:

- **Gemini Nano (built in):** Google lists the S25+ for Summarization, Proofreading, Rewriting and Image Description, but not for the Prompt API, so free-form questions such as "does this need a reply?" are not available. Requires a locked bootloader.
- **Gemma (bundled download):** runs through LiteRT-LM with custom prompts. About 0.6 GB for Gemma 3 1B, about 3 GB for Gemma 3n E2B (approximate, not re-checked).
- **Effect of metadata-only storage:** there is no stored text to summarise later, so a model could only run once, in memory, when a notification arrives.

## Accepted suggestions

**Core behaviour**
- **S1. What rotates the queue.** An outgoing call that connects, an incoming call you answer (added 17 Nov 2026), a sent SMS, a tap-through to WhatsApp/Instagram, or a manual "contacted" log moves the person to the end of their tier. Incoming messages do not rotate; they create a pending item.
- **S2. One tier per person, with an optional cadence per tier** (for example every 2 weeks). People past their cadence are marked overdue and feed the "Reach out" part of Pending.
- **S3. Pending actions.** Each item has Done, Snooze (later today, tomorrow, next week) and Dismiss. Three groups: Call back, Text back, Reach out.
- **S4. Groups ignored by default.** WhatsApp/Instagram group chats do not count as interaction with anyone, with a per-group override.
- **S5. Unmatched inbox.** Notifications that match no contact land in a "Match accounts" queue; one tap links a display name to a contact permanently.
- **S6. Private notes and a "next time" line per person**, plus birthdays pulled from contacts into Pending a few days ahead.

**Data and sync**
- **S7. Sync design.** Each device writes its own append-only change file into a Syncthing-shared folder and merges the other's. Neither device edits the same file, so there are no sync conflicts. The desktop side is a small local web app.
- **S8. Protection.** Encrypted database on the phone, biometric lock on open, and a plain export (CSV/JSON).

**Rules in place of AI**
- **S9. No AI models for now.** Pending uses rules: reactions and short acknowledgements are skipped where the notification makes them recognisable, and items clear on tap-through. Nano or Gemma can be added later without changing the data model.
- **S10. Rule-based helpers.** Suggest a tier for new contacts from call/SMS frequency; suggest Instagram matches by name similarity. The model-based ideas (pending reason line, voice note to tidy note) are deferred with S9.

**Widgets (all resizable)**
- **S11. Pending widget.** From a count chip at 2×1 up to a scrollable list with call/message buttons at 4×3 and larger.
- **S12. Tier queue widget.** One tier you pick; shows who is next and when you last spoke. Small sizes show the next person only.
- **S13. Quick log widget.** 1×1 or 2×1 button to record "I just contacted…" for chats started outside the CRM.
- **S16. Reach out widget (added 14 Nov 2026).** You pick several tiers and how many people per tier (1 to 5); the widget shows the first people in each chosen tier's queue with when you last contacted them. Tapping a person opens a quick log sheet: contact them now (logged on tap), or record that you already did, how (call, SMS, WhatsApp, Instagram, in person, other) and when; "Not yet" leaves the queue unchanged. Dense layout: 2×2 shows the next person from up to four tiers, 4×2 shows three tiers of five, 4×4 shows four tiers of five.

**Build approach**
- **S14. Native Kotlin and Jetpack Compose**, sideloaded over adb, no Play Store listing.
- **S15. Start with a one-day device spike** on notification fields and deep links before building screens around them.

## Sources

- https://developers.google.com/ml-kit/genai
- https://developer.android.com/developer-verification/guides
- https://developer.android.com/jetpack/androidx/releases/compose-material3
- https://www.autoresponder.ai/post/sensitive-notification-content-hidden-since-android-15
- https://developers.facebook.com/docs/messenger-platform/instagram/features/ig-me-links
- https://developer.android.com/reference/android/service/notification/NotificationListenerService
