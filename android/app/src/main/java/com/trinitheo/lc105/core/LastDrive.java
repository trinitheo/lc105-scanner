package com.trinitheo.lc105.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The last saved drive, kept for the home-screen widget. Stored as one short string. */
public final class LastDrive {
    public long endedAtMs;
    public double minutes;
    public Double km;
    public double litres;
    public Double kmPerLitre;

    public static LastDrive of(Summary s, long endedAtMs) {
        LastDrive d = new LastDrive();
        d.endedAtMs = endedAtMs;
        d.minutes = s.loggedMin;
        d.km = s.distanceKmGps;
        d.litres = s.fuelUsedL;
        d.kmPerLitre = s.kmPerLitre;
        return d;
    }

    private static String num(Double v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static Double parse(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return Double.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "v1|ended|minutes|km|litres|kmPerLitre" */
    public String encode() {
        return "v1|" + endedAtMs + "|" + minutes + "|" + num(km) + "|" + litres + "|" + num(kmPerLitre);
    }

    /** Null for anything that isn't a stored drive. */
    public static LastDrive decode(String s) {
        if (s == null) {
            return null;
        }
        String[] f = s.split("\\|", -1);
        if (f.length != 6 || !"v1".equals(f[0])) {
            return null;
        }
        try {
            LastDrive d = new LastDrive();
            d.endedAtMs = Long.parseLong(f[1]);
            d.minutes = Double.parseDouble(f[2]);
            d.km = parse(f[3]);
            d.litres = Double.parseDouble(f[4]);
            d.kmPerLitre = parse(f[5]);
            return d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "14 Dec 18:37 · 9.4 km · 5.5 km/L · 12.9 mpg" */
    public String line(Locale locale) {
        StringBuilder sb = new StringBuilder(new SimpleDateFormat("d MMM HH:mm", locale).format(new Date(endedAtMs)));
        if (km != null) {
            sb.append(String.format(Locale.ROOT, " · %.1f km", km));
        } else {
            sb.append(String.format(Locale.ROOT, " · %.0f min", minutes));
        }
        if (kmPerLitre != null) {
            sb.append(" · ").append(Economy.text(kmPerLitre));
        } else {
            sb.append(String.format(Locale.ROOT, " · %.1f L", litres));
        }
        return sb.toString();
    }
}
