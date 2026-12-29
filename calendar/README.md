# Bloody Calendar

A light view of the calendars already on the phone. Accounts, syncing and invitations stay with the system: the app has no account and no network. The APK is 423 KB on 64-bit phones and 579 KB on 32-bit ones.

- Agenda (scrolls on without end), day, week and month. Swipe to change period, "Today" to come back, tap the title to jump to a date. On wide screens the month and its list are side by side.
- An event shows its time, place (opens in maps), description with links, calendar, guests and reminders, with a "Join" button for Meet, Zoom and Teams links. Invitations can be answered.
- Create, edit and delete events: all day, time zone, repetition (daily, weekly on chosen days, monthly, yearly; until a date or a number of times), reminders, calendar. Repeating events ask: only this one, this and the following, or all.
- Search by title, place or description, from a year ago to two years ahead, ignoring accents.
- Home-screen widget with today's and the next events.
- Reminders as notifications, with snooze. Off by default, because the phone's own calendar may already notify.
- Calendars grouped by account, each with its color and a switch. Showing and hiding is stored in the phone, so other apps and the sync see it too; showing a calendar that was never downloaded also turns its sync on.
- First day of the week: the phone's, or one chosen in settings. In Argentina that is Monday, also on Android versions whose data says Sunday.
- English, Spanish and Portuguese. Light and dark.

## Google and other accounts

The app signs in nowhere and has no `INTERNET` permission. Android keeps the accounts and syncs them; the app reads and writes the phone's calendar provider, and what it changes is sent by the system's sync.

- **Add Google account** opens Android's own screen. **Refresh now** asks the system for one sync; there is no periodic work of the app's own. Recent Android versions ignore that request until you pick the account once in the system's own dialog, which the app opens.
- Google calendars need "Google Calendar Sync" (`com.google.android.syncadapters.calendar`), a package apart from the Google Calendar app, which can be removed. If it is missing or disabled, or automatic sync is off, the app says so.
- If you turn on reminders here, turn off the notifications of any other calendar app, or each one arrives twice.
- New events go to the last calendar used, at first the primary calendar of the first Google account. Read-only calendars offer no editing.

## Limits

- Repetitions the editor cannot express, such as "the second Tuesday", are shown as custom and kept as they are.
- "Only this one" is offered once the event has synced with its server (events in local calendars always have it).
- It does not create calendars or accounts: with none on the phone, add an account.
- A snoozed reminder is lost if the phone restarts.

## Permissions

- **Calendar (read)**: asked on first start, to show events. **(write)**: asked at the first change, including showing or hiding a calendar.
- **Sync settings (read)**: granted on install; only to say that automatic sync is off.
- **Notifications** (Android 13+): only if reminders are switched on.

## Battery

Closed, the app does nothing. With the widget, the system wakes it when the calendar changes, and one alarm that does not wake the phone redraws it at the end of the next event or at midnight. Reminders wake it only if switched on.

## Measured

Version 0.1.0 on a Galaxy S24 Ultra (Android 17), with a full Google calendar:

| | |
|---|---|
| Cold start, median of 5 | 176 ms |
| Memory of its own | 21 MB |
| Screen buffers | 78 MB |
| Scrolling the agenda | 1 late frame in 234 |
| Frames drawn while idle | 0 |
| Services at rest | 0 |
| Download, 64 / 32 bits | 423 / 579 KB |

The screen buffers depend on the phone, not on the app: this one has a 1440 x 3120 screen, and a small phone needs a fraction of that.

It also runs on a Nokia 1 (Android 10, 32 bits, 1 GB of memory), but only its permission request has been tried there, so it has not been measured.

## Code

- `core/`: month grid, side-by-side layout of overlapping events, rows of all-day bars, events by day, repetition rules (read, write, split, count), video-call links, search. The operations are listed at the top of `core/calendar.blood`.
- `java/`: the screens, the widget, reminders, and in `Store` and `Writer` everything that touches the phone's calendar provider.

Writing exceptions to a repeating event needs the event to have a sync id, or the provider loses the whole series. Local calendars have no server, so `Writer` gives their events one.
