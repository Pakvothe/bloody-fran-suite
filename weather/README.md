# Bloody Weather

**How it is now, and whether it will rain.** One screen, no account, no ads, and nothing running when you close it.

Android 10 or newer · [the whole suite](../README.md)

## What it does

- Now: a large temperature, how it feels, the sky in words, today's high and low, and the next rain in words ("Rain from 5 pm", "No rain today").
- Wind and gusts in large figures, with where it blows from. Made with riders in mind.
- The next 24 hours in a strip: temperature, chance and amount of rain, wind, gusts and direction.
- Seven days with their high and low on a shared bar. Touch a day for its hours, wind, rain, UV, sunrise and sunset.
- Humidity, UV index, sunrise and sunset, including the days when the sun does not rise or set.
- Several places: search by name, switch with the chips or by swiping the temperature, move and remove them.
- "My location", optional.
- °C or °F; km/h, mph or m/s; mm or inches. The first choice follows the country of the phone. 12 or 24 hours follow the phone, and times are those of the place.
- Without connection it shows the last forecast it saved and says how old it is.
- Light, dark or automatic. English, Spanish and Portuguese.

## Internet and privacy

The forecast is asked only while the app is open: when the saved one is older than 30 minutes, or with the refresh button. Nothing in the background, no widget, no notifications.

What leaves the phone, over HTTPS, to Open-Meteo: the coordinates of the place rounded to two decimals (about a kilometre), or the name of the city you type and the language of the results. Nothing else identifies you: the request carries a generic browser name instead of the phone's model. As with any request, the server sees your IP address.

Weather data by [Open-Meteo.com](https://open-meteo.com/), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The free service is for non-commercial use.

## Permissions

- **Internet**: the forecast and the search.
- **Approximate location**: only if you touch "Use my location". One position per visit, while the app is on screen; never in the background. Say no and search your city.

No Google services: the position comes from Android itself. On phones older than Android 12 it needs the system's network location; without it, search your city.

## Code

- `core/weather.blood`: reads the forecast and the search answers, converts units, groups hours by day, works out the next rain, and checks the saved places. The operations of `bloody_call` are listed at the top. `core/testdata/` holds real answers of Open-Meteo used by the tests.
- `java/`: the screen and its sheets (`MainActivity`), the drawings (`Glyphs`, `HourStrip`, `DayRow`), the network (`Net`), the position (`Locator`) and the saved files (`Store`).
- If the clocks of a place change within the week, its time zone is applied to each hour; the grouping of hours into days follows the service's days.

## Known limits

- A forecast holds seven days; once they are past, only the last temperature is left until there is connection.
- Up to 20 places.
- Changing language or theme redraws the screen and closes the open sheet; a city half typed in the search comes back.

## Measured

Not measured yet.
