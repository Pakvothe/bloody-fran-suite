# Bloody Alarm

Alarms, timers, stopwatch and world clock. About 280 KB on 64-bit phones, 410 KB on 32-bit ones. Nothing runs while nothing rings.

- **Alarms**: once or on chosen weekdays, with a label, any alarm sound or silence, vibration, volume that rises over 40 seconds and a snooze of 1 to 30 minutes. The list says how long until each one rings. A repeating alarm can skip just its next ring. Deleting can be undone.
- **Ringing**: a full screen over the lock screen (a banner while you are using the phone) with big Stop and Snooze buttons; the volume keys snooze. If nobody answers in 10 minutes it goes quiet and leaves a "missed alarm" notification. During a call it vibrates and plays softly. If the chosen sound cannot be played it uses the default one, and if that fails too it beeps. Things that ring together share one screen.
- **Timers**: several at once, presets or hours, minutes and seconds, pause, +1 minute. They show in a notification.
- **Stopwatch**: laps, with the best and the worst marked.
- **World clock**: cities from the system's time zones, searched with or without accents, with the difference from your time.
- Alarms and running timers are put back after a restart (also before the first unlock), an update, or a change of time or time zone. One that fell due while the phone was off still rings if it is less than 30 minutes late; later than that it is reported as missed.
- Answers "set an alarm" and "set a timer" from assistants and other apps.
- English, Spanish and Portuguese. Light and dark.
- "ⓘ" says who made it and links to the code.

With daylight saving, a time the clock jumps over rings an hour later, and a time that happens twice rings the first time.

## Permissions

| Permission | Why |
|---|---|
| Exact alarms (`USE_EXACT_ALARM`; `SCHEDULE_EXACT_ALARM` on Android 12) | Ring at the minute |
| Run at startup | Put alarms back after a restart |
| Keep awake, foreground service | Only while ringing |
| Vibration | Only while ringing |
| Notifications | The ringing, timer, stopwatch and missed-alarm notifications. Asked the first time you set something |
| Full screen | Show the alarm over the lock screen |

No internet, storage, contacts or phone permissions. The app warns on screen, with a button to fix it, when notifications, exact alarms or full screen are off or the alarm volume is at zero.

## Code

- `core/alarm.blood`: the saved file, the date of the next ring, countdown and stopwatch arithmetic, lap statistics and city search. The ops are listed at the top.
- `java/`: `Clockwork` registers alarms with the system, `RingService` and `RingActivity` ring, `Store` holds the state in one file in device-protected storage, and the `*Screen` classes and `Editor` are the screens.

Sizes are of the builds signed with a debug key.
