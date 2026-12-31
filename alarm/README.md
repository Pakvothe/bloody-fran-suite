# Bloody Alarm

**Alarms, timers, stopwatch and world clock in one light app, with alarms you cannot turn off asleep.** Nothing runs until something has to ring.

[Download 0.1.5](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/alarm-v0.1.5) · Android 10 or newer · 378 / 510 KB (64 / 32-bit) · [the whole suite](../README.md)

![Alarms, one ringing while Stop is held, a timer, and the options of an alarm in the light theme](../docs/alarm.webp)

## What it does

- **Alarms**: once or on chosen weekdays, with a label, any alarm sound or silence, vibration, volume that rises over 40 seconds and a snooze of 1 to 30 minutes. The list says how long until each one rings. A repeating alarm can skip just its next ring. Deleting can be undone.
- **Hard to turn off asleep**: Stop and Snooze have to be held for 3 seconds and fill up meanwhile; letting go starts over. The volume keys do nothing, and lowering the alarm volume from anywhere else is undone. The power button turns the screen off, not the alarm. Each alarm can go back to plain taps.
- **Ringing**: a full screen over the lock screen (a banner while you are using the phone, gone while that screen is in front) with big Stop and Snooze buttons. The notification has them too, unless they have to be held: then a tap on it opens the screen. If nobody answers in 10 minutes it goes quiet and leaves a "missed alarm" notification. During a call it vibrates and plays softly. If the chosen sound cannot be played it uses the default one, and if that fails too it beeps. Things that ring together share one screen.
- **Timers**: several at once, presets from 1 to 60 minutes or your own hours, minutes and seconds, pause, +1 minute. The running ones are outlined. They show in a notification.
- **Stopwatch**: laps, with the best and the worst marked.
- **World clock**: cities from the system's time zones, searched with or without accents, with the difference from your time. The time here leads the screen.
- Alarms and running timers are put back after a restart (also before the first unlock), an update, or a change of time or time zone. One that fell due while the phone was off still rings if it is less than 30 minutes late; later than that it is reported as missed.
- Answers "set an alarm" and "set a timer" from assistants and other apps.
- English, Spanish and Portuguese.
- The settings button has the theme (automatic, light or dark), the language, who made the app and a link to the code.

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
- `java/`: `Clockwork` registers alarms with the system, `RingService` and `RingActivity` ring, `Hold` is the long press of their buttons, `Store` holds the state in one file in device-protected storage, and the `*Screen` classes and `Editor` are the screens.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 640 ms | 120 ms |
| Memory: its own + the screen's images | 17 + 4 MB | 15 + 41 MB |
| Frames drawn while idle | 0 | 0 |
| Services left after leaving | 0 | 0 |

With no alarm set. The picture on the screen adds memory that depends on the phone more than on the app.
