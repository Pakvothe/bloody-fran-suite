# Bloody Calendar

**Your week at a glance, without another account.** It shows the calendars already on your phone, Google included, and lets the system do the syncing.

[Download 0.1.2](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calendar-v0.1.2) · Android 10 or newer · 439 / 595 KB (64 / 32-bit) · [the whole suite](../README.md)

![Week, month and agenda](../docs/calendar.webp)

## What it does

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
- **Exact alarms**: granted on install; so a snoozed reminder comes back on time.
- **Sync settings (read)**: granted on install; only to say that automatic sync is off.
- **Notifications** (Android 13+): only if reminders are switched on.

## Battery

Closed, the app does nothing. With the widget, the system wakes it when the calendar changes, and one alarm that does not wake the phone redraws it at the end of the next event or at midnight. Reminders wake it only if switched on.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 540 ms | 176 ms |
| Memory: its own + the screen's images | 17 + 3 MB | 21 + 78 MB |
| Frames drawn while idle | 0 | 0 |
| Services left after leaving | 0 | 0 |

The S24 Ultra had a full Google calendar and showed 1 late frame in 234 while scrolling the agenda. The Nokia had no events. The picture on the screen adds memory that depends on the phone more than on the app.

## Code

- `core/`: month grid, side-by-side layout of overlapping events, rows of all-day bars, events by day, repetition rules (read, write, split, count), video-call links, search. The operations are listed at the top of `core/calendar.blood`.
- `java/`: the screens, the widget, reminders, and in `Store` and `Writer` everything that touches the phone's calendar provider.

Writing exceptions to a repeating event needs the event to have a sync id, or the provider loses the whole series. Local calendars have no server, so `Writer` gives their events one.
