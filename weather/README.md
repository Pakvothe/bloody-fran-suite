# Bloody Weather

**How it is now, and whether it will rain.** One screen, no account, no ads, and nothing running when you close it, unless you put its widget on the home screen.

[Download 0.2.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/weather-v0.2.0) · Android 10 or newer · 358 / 614 KB (64 / 32-bit) · [the whole suite](../README.md)

![Now, the week and the light theme](../docs/weather.webp)

## What it does

- Now: a large temperature, how it feels, the sky in words, today's high and low, and the next rain in words ("Rain from 5 pm", "No rain today").
- Wind and gusts in large figures, with where it blows from. Made with riders in mind.
- The next 24 hours in a strip: temperature, chance and amount of rain, wind, gusts and direction.
- Seven days with their high and low on a shared bar. Touch a day for its hours, wind, rain, UV, sunrise and sunset.
- Humidity, UV index, sunrise and sunset, including the days when the sun does not rise or set.
- An optional [widget](#the-widget) with the place chosen in the app.
- Several places: search by name, switch with the chips or by swiping the temperature, move and remove them.
- "My location", optional.
- °C or °F; km/h, mph or m/s; mm or inches. The first choice follows the country of the phone. 12 or 24 hours follow the phone, and times are those of the place.
- Without connection it shows the last forecast it saved and says how old it is.
- Light, dark or automatic. English, Spanish and Portuguese.

## The widget

![The widget in dark, in light and in a single row](../docs/weather-widget.webp)

Optional, and for home screens that take widgets (Bloody Launcher does not). Tall it shows the place, the temperature, the sky, the next rain and today's high and low; in a single row the same, side by side. It follows the theme and the units of the app, and touching it opens the app.

## Internet and privacy

Without the widget, the forecast is asked only while the app is open: when the saved one is older than 30 minutes, or with the refresh button. Nothing in the background, no notifications.

With the widget, the system also runs one short job about once an hour, when it suits the phone: it asks for the forecast (about 3 KB) and draws it. While the phone sleeps it waits. Without connection the widget goes on with the hours it had saved, and past two hours says how old they are. The job exists only while a widget does: it is removed with the last one.

What leaves the phone, over HTTPS, to Open-Meteo: the coordinates of the place rounded to two decimals (about a kilometre), or the name of the city you type and the language of the results. Nothing else identifies you: the request carries a generic browser name instead of the phone's model. As with any request, the server sees your IP address.

Weather data by [Open-Meteo.com](https://open-meteo.com/), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The free service is for non-commercial use.

## Permissions

- **Internet**: the forecast and the search.
- **Approximate location**: only if you touch "Use my location". One position per visit, while the app is on screen; never in the background: the widget uses the last one the app found. Say no and search your city.

No Google services: the position comes from Android itself. On phones older than Android 12 it needs the system's network location; without it, search your city.

## Code

- `core/weather.blood`: reads the forecast and the search answers, converts units, groups hours by day, works out the next rain, and checks the saved places. The operations of `bloody_call` are listed at the top. `core/testdata/` holds real answers of Open-Meteo used by the tests.
- `java/`: the screen and its sheets (`MainActivity`), the drawings (`Glyphs`, `HourStrip`, `DayRow`), the network (`Net`), the position (`Locator`) the saved files (`Store`), the words both share (`Say`) and the widget with its hourly job (`Widget`).
- If the clocks of a place change within the week, its time zone is applied to each hour; the grouping of hours into days follows the service's days.

## Known limits

- A forecast holds seven days; once they are past, only the last temperature is left until there is connection.
- Up to 20 places.
- Changing language or theme redraws the screen and closes the open sheet; a city half typed in the search comes back.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 497 ms | 106 ms |
| Memory: its own + the screen's images | 17 + 3 MB | 15 + 59 MB |
| Services and wake locks after leaving, without the widget | 0 | 0 |
| Late frames while scrolling | 2.2% | not measured |

Measured with 0.1.0. The Nokia had one city saved. An update takes about 3 KB of data. Battery over a whole day has not been measured yet.
