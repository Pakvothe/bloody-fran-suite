package ar.fran.bloody.weather;

public final class ForecastTest {
    public static void main(String[] args) {
        Forecast f = Forecast.parse("W -10800 America/Argentina/Buenos_Aires\nN 26 29 71 4 5 1 6 345 0 35 0.3\nR 1 1798596000\n"
                + "T 30 20 90 1798533000 1798585700 0\nH 1798585200 0 1 26 - 0 4 1 6 345 0 35\n"
                + "D 1798513200 30 20 4 5 80 1.2 20 45 200 4 95 1798533000 1798585700 0\n");
        assert f != null && f.zone.equals("America/Argentina/Buenos_Aires") && f.offset == -10800;
        assert f.temp == 26 && f.gust == 35 && f.water.equals("0.3");
        assert f.rain == 1 && f.rainTime == 1798596000L;
        assert f.today.uv == 9 && f.today.high == 30;
        assert f.hours.size() == 1 && f.hours.get(0).next && f.hours.get(0).chance == Forecast.NONE;
        assert f.days.size() == 1 && f.days.get(0).uv == 10 && f.days.get(0).water.equals("1.2");
        assert Forecast.parse(null) == null && Forecast.parse("") == null && Forecast.parse("N 1 2\n") == null;

        java.util.List<Place> saved = Place.parse("-34.61\t-58.38\t0\tBuenos Aires\tArgentina\n1.00\t2.00\t1\tGPS\t\n");
        assert saved.size() == 2 && saved.get(1).gps && saved.get(1).key().equals("gps");
        assert Place.lines(saved).equals("-34.61\t-58.38\t0\tBuenos Aires\tArgentina\n1.00\t2.00\t1\tGPS\t\n");
        assert Place.results("-31.41\t-64.19\tCórdoba\tArgentina\n").get(0).key().equals("-31.41_-64.19");
        assert Place.coordinate(-34.6131).equals("-34.61");
        System.out.println("ForecastTest ok");
    }
}
