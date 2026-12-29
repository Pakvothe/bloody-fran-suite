# Bloody Alarm

Alarms, timers, stopwatch and world clock. About 360 KB on 64-bit phones, 490 KB on 32-bit ones. Nothing runs while nothing rings.

- **Alarms**: once or on chosen weekdays, with a label, any alarm sound or silence, vibration, volume that rises over 40 seconds and a snooze of 1 to 30 minutes. The list says how long until each one rings. A repeating alarm can skip just its next ring. Deleting can be undone.
- **Ringing**: a full screen over the lock screen (a banner while you are using the phone, gone while that screen is in front) with big Stop and Snooze buttons; the volume keys snooze. If nobody answers in 10 minutes it goes quiet and leaves a "missed alarm" notification. During a call it vibrates and plays softly. If the chosen sound cannot be played it uses the default one, and if that fails too it beeps. Things that ring together share one screen.
- **Timers**: several at once, presets from 1 to 60 minutes or your own hours, minutes and seconds, pause, +1 minute. The running ones are outlined. They show in a notification.
- **Stopwatch**: laps, with the best and the worst marked.
- **World clock**: cities from the system's time zones, searched with or without accents, with the difference from your time. The time here leads the screen.
- Alarms and running timers are put back after a restart (also before the first unlock), an update, or a change of time or time zone. One that fell due while the phone was off still rings if it is less than 30 minutes late; later than that it is reported as missed.
- Answers "set an alarm" and "set a timer" from assistants and other apps.
- English, Spanish and Portuguese.
- The settings button has the theme (automatic, light or dark), who made the app and a link to the code.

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
- The look (type, colors, sheets, tabs) is the suite's shared code in `../common`.
- `java/`: `Clockwork` registers alarms with the system, `RingService` and `RingActivity` ring, `Store` holds the state in one file in device-protected storage, and the `*Screen` classes and `Editor` are the screens.

## Measured

Version 0.1.0 on a Galaxy S24 Ultra (Android 17), with no alarm set:

| | |
|---|---|
| Cold start, median of 5 | 120 ms |
| Memory of its own | 15 MB |
| Screen buffers | 41 MB |
| Frames drawn while idle | 0 |
| Services and wake locks when nothing rings | 0 |
| Download, 64 / 32 bits | 362 / 490 KB |

The screen buffers depend on the phone, not on the app: this one has a 1440 x 3120 screen, and a small phone needs a fraction of that.

On a Nokia 1 (Android 10, 32 bits, 1 GB of memory, 480 x 854): cold start in 640 ms (median of 5), 17 MB of its own plus 4 MB of graphics, no frames while idle and no services after leaving.
