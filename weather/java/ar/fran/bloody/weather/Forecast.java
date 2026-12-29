package ar.fran.bloody.weather;

import java.util.ArrayList;
import java.util.List;

/** What the core's op 1 answers, as objects. A number the service did not give is {@link #NONE}. */
final class Forecast {
    static final int NONE = Integer.MIN_VALUE;

    static final class Hour {
        long time;
        int day, temp, chance, icon, isDay, wind, direction, point, gust;
        boolean next;
        String water;
    }

    static final class Day {
        long time, sunrise, sunset;
        int high, low, icon, words, chance, wind, gust, direction, point, uv, polar;
        String water;
    }

    String zone = "-";
    int offset;
    /** Now: temperature, feels like, humidity, icon, words, is day, wind, direction, point, gust. */
    int temp = NONE, feels, humidity, icon, words, isDay, wind, direction, point, gust;
    String water = "0";
    int rain;
    long rainTime;
    /** Today; null when the whole forecast is past. */
    Day today;
    final List<Hour> hours = new ArrayList<>();
    final List<Day> days = new ArrayList<>();

    private static int number(String s) {
        return s.equals("-") ? NONE : (int) Long.parseLong(s);
    }

    private static long time(String s) {
        return s.equals("-") ? 0 : Long.parseLong(s);
    }

    /** UV comes in tenths; the rest are whole numbers. */
    static int uv(int tenths) { return tenths == NONE ? NONE : (tenths + 5) / 10; }

    /** Null when the text is not what the core writes. */
    static Forecast parse(String view) {
        if (view == null) return null;
        Forecast f = new Forecast();
        try {
            for (String line : view.split("\n")) {
                String[] w = line.split(" ");
                switch (w[0]) {
                    case "W":
                        f.offset = number(w[1]);
                        f.zone = w[2];
                        break;
                    case "N":
                        f.temp = number(w[1]);
                        f.feels = number(w[2]);
                        f.humidity = number(w[3]);
                        f.icon = number(w[4]);
                        f.words = number(w[5]);
                        f.isDay = number(w[6]);
                        f.wind = number(w[7]);
                        f.direction = number(w[8]);
                        f.point = number(w[9]);
                        f.gust = number(w[10]);
                        f.water = w[11];
                        break;
                    case "R":
                        f.rain = number(w[1]);
                        f.rainTime = time(w[2]);
                        break;
                    case "T": {
                        Day d = new Day();
                        d.high = number(w[1]);
                        d.low = number(w[2]);
                        d.uv = uv(number(w[3]));
                        d.sunrise = time(w[4]);
                        d.sunset = time(w[5]);
                        d.polar = number(w[6]);
                        f.today = d;
                        break;
                    }
                    case "H": {
                        Hour h = new Hour();
                        h.time = time(w[1]);
                        h.day = number(w[2]);
                        h.next = w[3].equals("1");
                        h.temp = number(w[4]);
                        h.chance = number(w[5]);
                        h.water = w[6];
                        h.icon = number(w[7]);
                        h.isDay = number(w[8]);
                        h.wind = number(w[9]);
                        h.direction = number(w[10]);
                        h.point = number(w[11]);
                        h.gust = number(w[12]);
                        f.hours.add(h);
                        break;
                    }
                    case "D": {
                        Day d = new Day();
                        d.time = time(w[1]);
                        d.high = number(w[2]);
                        d.low = number(w[3]);
                        d.icon = number(w[4]);
                        d.words = number(w[5]);
                        d.chance = number(w[6]);
                        d.water = w[7];
                        d.wind = number(w[8]);
                        d.gust = number(w[9]);
                        d.direction = number(w[10]);
                        d.point = number(w[11]);
                        d.uv = uv(number(w[12]));
                        d.sunrise = time(w[13]);
                        d.sunset = time(w[14]);
                        d.polar = number(w[15]);
                        f.days.add(d);
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
        return f.temp == NONE && f.days.isEmpty() ? null : f;
    }
}
