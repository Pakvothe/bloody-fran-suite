# Bloody Calendar

A light view of the calendars already on the phone. Accounts, syncing and invitations stay with the system: the app has no account and no network. APKSIZE

- Agenda (scrolls on without end), day, week and month. Swipe to change period, "Today" to come back, tap the title to jump to a date. On wide screens the month and its list are side by side.
- An event shows its time, place (opens in maps), description with links, calendar, guests and reminders, with a "Join" button for Meet, Zoom and Teams links. Invitations can be answered.
- Create, edit and delete events: all day, time zone, repetition (daily, weekly on chosen days, monthly, yearly; until a date or a number of times), reminders, calendar. Repeating events ask: only this one, this and the following, or all.
- Search by title, place or description, from a year ago to two years ahead, ignoring accents.
- Home-screen widget with today's and the next events.
- Reminders as notifications, with snooze. Off by default, because the phone's own calendar may already notify.
- Choose which calendars this app shows, and the first day of the week. The phone's own settings are not changed.
- English, Spanish and Portuguese. Light and dark.

## Limits

- Repetitions the editor cannot express, such as "the second Tuesday", are shown as custom and kept as they are.
- "Only this one" is offered once the event has synced with its server (events in local calendars always have it).
- It does not create calendars or accounts: with none on the phone, there is nowhere to write.
- A snoozed reminder is lost if the phone restarts.

## Permissions

- **Calendar (read)**: asked on first start, to show events. **(write)**: asked at the first change.
- **Notifications** (Android 13+): only if reminders are switched on.

## Battery

Closed, the app does nothing. With the widget, the system wakes it when the calendar changes, and one alarm that does not wake the phone redraws it at the end of the next event or at midnight. Reminders wake it only if switched on.

## Code

- `core/`: month grid, side-by-side layout of overlapping events, rows of all-day bars, events by day, repetition rules (read, write, split, count), video-call links, search. The operations are listed at the top of `core/calendar.blood`.
- `java/`: the screens, the widget, reminders, and in `Store` and `Writer` everything that touches the phone's calendar provider.

Writing exceptions to a repeating event needs the event to have a sync id, or the provider loses the whole series. Local calendars have no server, so `Writer` gives their events one.
