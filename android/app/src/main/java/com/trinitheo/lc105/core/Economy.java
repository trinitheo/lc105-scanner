package com.trinitheo.lc105.core;

/**
 * Fuel economy while connected: GPS distance over the estimated litres (the engine computer
 * reports no fuel rate and reads 0 km/h on P0500, so both come from the phone and the
 * estimate in {@link Pids#fuelRateLph}). Feeds the widget and the dashboard tile.
 *
 * Steps longer than {@link Summary#GAP_S} are gaps and add nothing, as in the drive summary.
 */
public final class Economy {
    /** Below this speed the "now" figure is meaningless (idling gives 0 km/L). */
    public static final double MIN_KMH_FOR_NOW = 5;
    /** km/L to US miles per gallon. */
    public static final double MPG_US_PER_KMPL = 2.352145;

    private double lastT = Double.NaN;
    private Double lastKmh, lastLph;
    private double km, litres;

    public synchronized void reset() {
        lastT = Double.NaN;
        lastKmh = null;
        lastLph = null;
        km = 0;
        litres = 0;
    }

    /** Add a reading taken at tSec (any clock in seconds); null values count as unknown. */
    public synchronized void add(double tSec, Double gpsKmh, Double fuelLph) {
        if (!Double.isNaN(lastT)) {
            double dt = tSec - lastT;
            if (dt > 0 && dt <= Summary.GAP_S) {
                if (lastKmh != null) {
                    km += lastKmh * dt / 3600;
                }
                if (lastLph != null) {
                    litres += lastLph * dt / 3600;
                }
            }
        }
        lastT = tSec;
        lastKmh = gpsKmh;
        lastLph = fuelLph;
    }

    public synchronized double km() {
        return km;
    }

    public synchronized double litres() {
        return litres;
    }

    /** km/L so far, or null until there is enough to say (half a km and 0.05 L). */
    public synchronized Double kmPerLitre() {
        return km >= 0.5 && litres >= 0.05 ? km / litres : null;
    }

    /** km/L right now, or null when stopped or crawling. On a fuel cut (0 L/h) it is "coasting". */
    public static Double now(Double gpsKmh, Double fuelLph) {
        if (gpsKmh == null || fuelLph == null || gpsKmh < MIN_KMH_FOR_NOW || fuelLph <= 0) {
            return null;
        }
        return gpsKmh / fuelLph;
    }

    public static double mpgUs(double kmPerLitre) {
        return kmPerLitre * MPG_US_PER_KMPL;
    }

    /** "5.1 km/L · 12.0 mpg" */
    public static String text(Double kmPerLitre) {
        if (kmPerLitre == null) {
            return "–";
        }
        return String.format(java.util.Locale.ROOT, "%.1f km/L · %.1f mpg", kmPerLitre, mpgUs(kmPerLitre));
    }
}
