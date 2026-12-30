<h1 align="center">PCRM</h1>

<p align="center">
  <b>A personal CRM for your phone.</b><br>
  It remembers who you were in contact with, when, and on which channel, and nudges you to reach out. Message text is never read or stored.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3ddc84" alt="Android, Kotlin and Compose">
  <img src="https://img.shields.io/badge/design-Material%203%20Expressive-6750a4" alt="Material 3 Expressive">
</p>

<p align="center">
  <img src="docs/images/home.png" width="230" alt="PCRM's Home screen: a missed call to call back and a birthday coming up">
  <img src="docs/images/tiers.png" width="230" alt="The Tiers screen: people sorted into Inner circle, Friends, Family and Colleagues, with days since you last spoke">
  <img src="docs/images/recent.png" width="230" alt="The Recent screen: calls and messages grouped by day, newest first">
</p>

<!-- TODO screenshots of the Pending list and the four home-screen widgets: docs/images/pending.png, widgets.png -->

A sideloaded Android app (built and tested for a Galaxy S25+) plus a small web app for your computer.

## Features

- **Tiers and queues.** Sort people into tiers with a cadence (daily to yearly, or custom). Who to contact next comes from the newest contact.
- **Automatic logging.** Calls and SMS from the phone's logs, and WhatsApp and Instagram messages and calls from their notifications.
- **Pending.** Birthdays and dates, call-back and text-back reminders, and "Did it happen?" for plans. Swipe to finish or snooze.
- **Plans and calendar.** Plan a call or hangout, sync it with your calendar and pick up your own events.
- **Four home-screen widgets:** Reach out, Pending, Tier queue and Quick log.
- **Sync with your computer** through a Syncthing folder, or through a private GitHub repository with end-to-end encryption.
- **Private.** An encrypted database and an app lock. Detection and matching run on the phone, and sync data is encrypted before it leaves a device.

## What's in the repo

| Folder | What it is |
|---|---|
| `android/` | The phone app (Kotlin, Jetpack Compose, Material 3 Expressive) |
| `desktop/` | The computer side: `pcrm_desktop.py` and its web page (no packages needed), plus `pcrm_control.py`, an on/off window in Qt Quick built with [material-3-expressive-qt](https://github.com/FarPrince/material-3-expressive-qt). Colours follow the desktop's accent colour. Contact photos come from the phone as small thumbnails inside the same sync. |
| `spike/` | A throwaway test app that recorded how WhatsApp and Instagram notifications look, and checked which Gemini Nano models apps may use (only basic speech-to-text was available, so the AI features were dropped) |
| `docs/feasibility.md` | The study and the accepted suggestions |
| `packaging/` | The Fedora RPM: a user service started at login, the PCRM window and its menu entry |

## Quick start

1. Download the newest `pcrm-v*.apk` from the repository's [Releases](https://github.com/FarPrince/pcrm/releases) page and install it with `adb install -r <file>` (USB debugging on, see below for the steps).
2. Open PCRM, go to Settings, allow contacts, calls and SMS, and turn on notification access.

Full steps, sync setup and the desktop app are below.

<details>
<summary><h2>What has and has not been checked</h2></summary>

Checked on an Android 16 emulator: contact, call and SMS import, tiers and queue rotation, Pending
including birthdays, the log sheet, all four widgets, the widget setup screen, the app lock, the
encrypted database, sync in both directions with the desktop app, and restoring everything from the
sync folder after the app's data was wiped.

Checked on the S25+ (version 0.1, with a testing log that has since been removed): WhatsApp and
Instagram messages (Instagram stories, posts and likes are skipped), WhatsApp and Instagram calls
you made and missed ones, matching senders to contacts and the "Who is this?" question, the note
prompt after a call, the **Logged automatically** check, calendar plans and **Did it happen?**, and
the overdue reminders.

Not checked on the phone yet:

- **App calls you answered** and **group calls** (the "who was on it" question). Version 0.2 made both
  more reliable from what the log showed, but neither has been seen working.
- **The "next time" line while someone rings**, the **morning summary** and **reminders you set**.
- **Calls and texts read in the background** from the phone's own call log and SMS store.
- **Syncthing itself.** Sync was tested by copying the folder between emulator and computer by hand.
- **GitHub sync against a real repository.** The encryption, the phone's GitHub calls (against a stand-in
  server) and the computer's git side (against a local repository) are covered by tests, and the phone
  was seen reaching GitHub and rejecting a made-up token. No real upload has been done yet.
- **Restoring a backup onto a freshly installed phone.** Backup and restore were tested on the emulator
  and on the computer, not by wiping the phone and restoring. The CSV export was not inspected.
- **Widget sizes on One UI's home screen grid.**
- The desktop page's autosave and keyboard shortcuts were not tried in a browser; the server side is tested.
  Its look (light and dark, a grey and a vivid accent, a phone-width window) was checked with made-up data.

</details>

## Install on the phone

1. On the phone: Settings > About phone > Software information, tap **Build number** seven times,
   then Settings > Developer options > **USB debugging** on.
2. Plug the phone into this computer and tap **Allow** on the phone.
3. Download the newest `pcrm-v*.apk` from the repository's Releases page on GitHub and install it
   with `adb install -r` and that file's path, or build it (below) and install the build:

```bash
~/Android/Sdk/platform-tools/adb install -r ~/Downloads/pcrm/android/app/build/outputs/apk/release/app-release.apk
```

4. Open PCRM, go to Settings (gear, top right), allow contacts, calls and SMS, and turn on
   notification access. Samsung may first ask you to allow restricted settings for the app
   (App info > the menu at top right) and to switch off Auto Blocker.

To rebuild after code changes:

```bash
cd ~/Downloads/pcrm/android && ./gradlew assembleRelease
```

The release build is about 9.5 MB: R8 strips unused code and resources and it carries only the
phone's arm64 library. The debug build (`assembleDebug`, about 50 MB) also runs on the x86_64
emulator; `./gradlew assembleRelease -Pabi=x86_64` makes a release build for the emulator. Both are
signed with this computer's debug key, so either installs over the other and keeps the app's data.
If the release build misbehaves where the debug build does not, R8 removed something used by name;
add a `-keep` line to `android/app/proguard-rules.pro`.

<details>
<summary><h2>Sync with this computer</h2></summary>

Syncthing stays a separate app; PCRM only reads and writes files in one folder.

1. Install **Syncthing-Fork** on the phone. On this computer Syncthing is already installed.
2. In Syncthing, pair the two devices and share one folder. On this computer use `~/Sync/pcrm`
   (the desktop app's default). On the phone it must be a folder of its own, for example
   `Documents/pcrm`; Android does not let apps pick the top of storage or `Download` itself.
3. In PCRM on the phone: Settings > Sync with your computer > **Choose**, and pick that folder.
4. On this computer:

```bash
python3 ~/Downloads/pcrm/desktop/pcrm_desktop.py
```

It opens `http://127.0.0.1:8765/` and only answers on this computer. Use `--folder` for a different
folder and `--port` for a different port.

How it works: each device appends its changes to its own file (`changes-phone-xxxx.jsonl`,
`changes-desktop.jsonl`) and reads the others. For each field the newest change wins. Two devices
never write the same file, so Syncthing has nothing to conflict on. The folder is also a backup:
a fresh install that is pointed at it gets tiers, notes and history back.

A change file only ever grows, so once one is over 512 KB and more than twice the size of the data it adds
up to, its device rewrites it as one snapshot, at most once a day. The first line of a rewritten file is
`{"epoch":"…"}`, which tells the other devices to read it again from the top; nothing is lost.

The phone syncs when the app opens, about a second after any change, and when widgets refresh
(roughly every half hour). The files in the Syncthing folder are plain text and not encrypted.

</details>

<details>
<summary><h2>Sync through GitHub (optional, encrypted)</h2></summary>

This works without Syncthing and when the phone is away from home. It can run next to the folder
sync or instead of it. Every change is encrypted with a passphrase before it leaves a device, so
GitHub holds files it cannot read; file names show only the device name and the time.

1. On github.com create a **private** repository (tick "Add a README").
2. Create a fine-grained access token: Settings > Developer settings > Fine-grained tokens,
   "Only select repositories" > that repository, permission **Contents: Read and write**.
3. In PCRM on the phone: Settings > Sync through GitHub > **Set up**. Enter `owner/name`, the token and
   a passphrase of your choosing. The token and the key are stored encrypted on the phone.
4. On this computer (git must be able to clone the repository; the `gh` login here already allows it):

```bash
python3 ~/Downloads/pcrm/desktop/pcrm_desktop.py --github OWNER/NAME
```

The computer's git never asks for a GitHub login: if the login on this computer has expired, sync stops
with git's error on the page (sign in again with `gh auth login`) instead of opening a login window.

It asks for the same passphrase once and keeps it in the desktop's password store if there is one
(`--forget-passphrase` removes it). The computer fetches once a minute and after each edit.

To start it with every login, without a terminal, install the RPM (Fedora). It runs the web app as a
user service that starts at login, and adds **PCRM** to the applications menu: a small window to turn it
on or off, choose whether it starts at login, set the GitHub repository or sync folder, and enter the
passphrase (in a terminal window, so only you type it; it then lives in KWallet).

```bash
packaging/build-rpm.sh
```

```bash
sudo dnf install packaging/out/noarch/pcrm-desktop-*.rpm
```

If you copied `desktop/systemd/pcrm-desktop.service` into `~/.config/systemd/user/` earlier, that copy hides
the installed one; the PCRM window offers "Use the installed version", which keeps its repository and moves
the old copy aside. The service's output is in `journalctl --user -u pcrm-desktop` (Show log in the window).

Worth knowing: a forgotten passphrase cannot be recovered (set up a new repository and both devices
upload everything again). The passphrase cannot be changed for an existing repository. The app now
has the internet permission, used only for this.

Nothing is lost if the passphrase is forgotten or the repository is deleted: the phone keeps the full
data in its own database, and the computer keeps its clone and its sync folder. GitHub is a relay.

Each sync adds a small file. When there are more than 200, the phone or the computer, whichever syncs
first, replaces them with a single file holding the same data and drops the old git history, so the
repository stays about the size of your data without any pruning by hand. The computer does this only
while its program runs with `--github`. The phone does it through GitHub's web API (the token needs
Contents write access, and the main branch must allow force updates); if that is refused it tries again
a day later and sync carries on. Nothing is changed if another device uploaded while it was preparing.

What the desktop can change: tiers, a person's tier and own cadence, Instagram username, notes and
"next time" (saved as you type), plans (make, Yes, No), logging contact or "I need to reply" (with Undo), Pending (done,
snooze, dismiss) and account matching. Press `?` on the page for its keyboard shortcuts. Names, numbers,
birthdays and dates come from the phone's contacts and are read-only there.

</details>

<details>
<summary><h2>Widgets</h2></summary>

Long-press the home screen > Widgets > PCRM. All four resize.

- **Reach out**: the first few people in the queues of the tiers you pick. Tap a person for the quick log sheet.
- **Pending**: from a count up to a scrolling list with call and message buttons.
- **Tier queue**: one tier; who is next and when you last spoke.
- **Quick log**: one tap to record contact that happened outside the app.

Reach out and Tier queue have a setup screen, reachable again from the widget's edit button.

</details>

<details>
<summary><h2>Behaviour worth knowing</h2></summary>

- **What counts as contacting someone**: a connected outgoing call, a call from them that you answered,
  a sent SMS, opening a WhatsApp or Instagram chat from PCRM (with Undo), or a manual log. It moves the
  person to the end of their tier's queue and clears Call back and Text back.
- **Queue position is derived** from the newest contact, so removing a logged entry puts the person back.
- **RCS chats are invisible.** Android only lets apps read classic SMS, so messages sent as RCS
  in Samsung or Google Messages do not appear. Log those by hand.
- **App lock** is on by default and uses the phone's fingerprint, face or screen lock. It relocks
  after a minute away. If the phone cannot show its unlock prompt at all, the app opens rather than
  locking you out. The quick log sheet from widgets is not behind the lock.
- **Birthdays and other dates** (anniversary, custom dates) come from the phone contact and appear in
  Pending from three days before. If the contact has a year, the age or number of years is shown
  ("Turns 32 tomorrow"). Add or change dates in the phone's Contacts app; PCRM has no editor for them.

- **Calls and SMS are read in the background**: when the phone's call log or SMS store changes, about
  once an hour, and when widgets refresh. Opening the app is no longer needed.
- **"I need to reply"**: on a contact's page, in the log sheet (also from the Quick log widget) and on
  the desktop. It lists the person under Text back until you next contact them. Use the "Next time"
  field in the same sheet for a note; it shows on Pending rows and widgets.
- **Reminders** (Settings > Reminders) are silent notifications and need the Notifications permission:
  a note prompt after a call with someone in a tier, your "next time" line while they ring (needs the
  Phone permission), and one notification at 8 in the morning. What it holds has three switches:
  birthdays and dates today (with Call when there is one), the summary of who to call or text back and plans
  to confirm (off by default), and who in a tier is most overdue (with Snooze overdue). It updates as you
  contact people and goes away when nothing is left. They show names and your own notes, never message text.
- **Tier cadence**: daily, every 2 or 3 days, weekly, 2 weeks, monthly, 2, 3 or 6 months, yearly, off, or
  Custom for any number of days. "Daily" means 24 hours after the last contact, not each calendar day.
- **Tier order and colours**: Tiers > Reorder tiers, then hold and drag or use the arrows. Each tier
  takes one of the theme's five colours, twelve more, or a custom hue; the shades follow light and dark mode.
- **Adding people to a tier** keeps the picker open: the search clears, a check names who was added,
  and they light up in the queue once you close it.
- **Nicknames** from your phone contacts are searched with names, and help match WhatsApp and Instagram names.
- **Pending swipes**: right is Done and left snoozes until tomorrow 9:00, with Undo. Both directions
  and how far you swipe are set in Settings > Swipe on Pending. Plans you're asked about swipe right for Yes, left for No.
- **Per person**: "Contact every" overrides the tier's cadence, and "Pause reminders" stops reach-out
  reminders for a week, a month or three months.
- **Someone new to a tier and never contacted** is due one cadence after joining, not immediately.
- **Suggested tier**: in "Sort into tiers", each person shows how often you are in touch (calls and
  messages either way, over the last year, once there are three such days) and the tier whose cadence is
  closest gets a tick and comes first. Tiers without a cadence are never suggested.
- **Matching accounts**: on Match accounts (phone and desktop) a WhatsApp or Instagram name is matched to
  contacts by plain rules: "hana_sato", "sato.hana", "Hana Sato 🌸" and "hanasato92" find Hana Sato,
  "hana.k" finds Hana Kim, "mcdonald.ann" finds Ann McDonald, and a bare first name (or one with a letter
  or two added, "hanaaa") offers people with it, those in a tier first. "Samsung" does not suggest Sam.
  Up to two suggestions are shown.
- **Skip**, in "Sort into tiers", takes someone out of the sorting list and out of reach-out and date
  reminders. They stay under People > Skipped.
- **Your usual rhythm**: PCRM works out how often you actually talk to each person (the typical gap
  between days with an outgoing contact or an answered call, over the last year, once there are at
  least four such days). It shows on their page. Under "Contact every" you can choose "Our usual
  rhythm", which reminds you a little after that gap (1.5×, at least 3 days) instead of the tier's cadence.
- **Typing in the log sheet**: the person field also understands short phrases such as "called Hana
  yesterday", "texted Sam 2 days ago", "need to reply to Mo" or "lunch with Hana friday 1pm". It offers
  one button per matching person. A phrase about the future becomes a plan. It is simple word
  matching on the phone, nothing is sent anywhere.
- **Detect messages** (Settings > Detection): off, only calls (phone, WhatsApp and Instagram) are logged
  by themselves; SMS and WhatsApp and Instagram messages are not.
- **"Who is this?"**: when a WhatsApp or Instagram sender who is not matched yet messages or calls, a
  notification offers up to two guessed contacts, Choose and Ignore. It asks once per sender. Linking an
  Instagram sender adds their username to the person in PCRM.
- **Merging duplicates** in PCRM syncs: the other devices merge the same people, with their numbers,
  history and plans. Your phone's contacts are never changed; PCRM only reads them.
- **Due soon** on Home: when more than three people are waiting, the three most pressing are shown as
  cards above the list. A flick or a drag past half a card moves one card.
- **Search** on People and on the desktop also looks in notes, "next time" and Instagram names, and
  shows the line that matched.

</details>

<details>
<summary><h2>Plans and the calendar</h2></summary>

On a contact's page: **Plan a call** or **Plan a hangout**, with a date and time. While a plan is open
the person is held out of Reach out. After the planned time, Pending asks **Did it happen?** for two
weeks: Yes logs the contact at the planned time, No closes it. A planned call closes itself if the
call log shows a call with them around that time. Plans also sync to the desktop, where they can be
made and answered too.

With calendar access (Settings > Calendar), PCRM also:

- adds each plan to the calendar you choose as "Call Hana" (30 min) or "Hang w/ Hana" (2 h), with a
  15-minute reminder, and removes it if you cancel;
- follows the event if you move or rename it in the calendar, and cancels the plan if you delete the event
  before you have answered **Did it happen?**; a notification already showing is corrected or taken away;
- with "Pick up my own events" on (default), turns events from the last two days and next two weeks
  into plans when it can tell who they are with: the title holds one contact's full name, or starts
  with "Call", "Hang w/", "Lunch with" and the like plus a first name only one contact has, or the only
  other guest is someone in a tier, and also everyone a title or description names ("Call Prithvi & Sarath",
  "Kap visit", "w/ Aditi, Sandhya" in the notes), by first name or nickname. "Not them" on the plan undoes a wrong guess.
- once such an event is over, sends **Did it happen?** with who it was with: Yes logs everyone, No logs no one,
  and Who came? lets you untick people or add someone. A name it cannot settle is asked about there instead
  of guessed: "Which Aditi: Gunnia or Purohit?" (the two are buttons), "Who's Abi?" (someone in a "w/" list
  who is not a contact) or "Was Yan there?" (a name written with "?").

WhatsApp and Instagram calls are read from their notifications and logged as calls: a call that rang first
(or that Android marks as incoming) is one you answered, one that did not is one you made, and "Missed voice call" is missed. Their length is how
long the call-in-progress notification showed. A group call's notification names only the group (or a group chat PCRM has seen), so when it
ends a notification asks who was on it; the people you pick are logged as calls of that length.

Everything else the app logs by itself (calls and SMS from the phone's logs, WhatsApp and Instagram messages from
their notifications) is listed in one quiet **Logged automatically** notification until you tap Looks right, or
Review to remove a wrong entry. Both can be turned off in Settings > Notifications. "Use an event already
  in my calendar" links one by hand.

This uses the phone's own calendar store (Google Calendar's events, through its sync on the
phone); PCRM makes no network calls for it. It reads only event titles, descriptions, times and guest emails.

</details>

<details>
<summary><h2>Tests</h2></summary>

```bash
cd ~/Downloads/pcrm/android && ./gradlew testDebugUnitTest
```

```bash
cd ~/Downloads/pcrm/desktop && python3 test_desktop.py
```

</details>

<details>
<summary><h2>The emulator</h2></summary>

An Android 16 emulator (AVD `pcrm`) was used for testing and has since been removed. To set it up
again, install the emulator and an Android 16 x86_64 system image with `sdkmanager`, create an AVD, and
start it in the one graphics mode that works on this machine (the default crashes):

```bash
~/Android/Sdk/emulator/emulator -avd pcrm -gpu swangle_indirect
```

</details>

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
