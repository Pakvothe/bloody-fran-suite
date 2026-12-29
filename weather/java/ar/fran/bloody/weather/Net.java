package ar.fran.bloody.weather;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * The only two things that leave the phone: coordinates rounded to two decimals for a forecast, and the typed name for
 * a search. HTTPS to Open-Meteo, compressed (the system asks for gzip and unpacks it), with a generic User-Agent
 * instead of the phone's, which names its model.
 */
final class Net {
    private static final int MOST = 1 << 19;

    /** The answer could not be had; {@code offline}: there was no way to reach the service at all. */
    static final class Failed extends Exception {
        final boolean offline;

        Failed(boolean offline) { this.offline = offline; }
    }

    private Net() {}

    static String forecastUrl(Place p) {
        return "https://api.open-meteo.com/v1/forecast?latitude=" + p.lat + "&longitude=" + p.lon
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m,"
                + "wind_direction_10m,wind_gusts_10m,precipitation"
                + "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,wind_speed_10m,"
                + "wind_direction_10m,wind_gusts_10m,is_day"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max,precipitation_sum,"
                + "precipitation_probability_max,wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant"
                + "&timezone=auto&forecast_days=7&timeformat=unixtime";
    }

    static String searchUrl(String name, String language) {
        try {
            return "https://geocoding-api.open-meteo.com/v1/search?count=10&format=json&language=" + language
                    + "&name=" + URLEncoder.encode(name, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    static byte[] get(String url) throws Failed {
        HttpURLConnection c = null;
        boolean answered = false;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            int status = c.getResponseCode();
            answered = true;
            if (status != 200) throw new Failed(false);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
                byte[] b = new byte[8192];
                // A slow trickle must not keep the screen waiting forever.
                long until = System.nanoTime() + 30_000_000_000L;
                for (int n; (n = in.read(b)) > 0; ) {
                    if (out.size() + n > MOST || System.nanoTime() > until) throw new Failed(false);
                    out.write(b, 0, n);
                }
                return out.toByteArray();
            }
        } catch (IOException e) {
            throw new Failed(!answered);
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
