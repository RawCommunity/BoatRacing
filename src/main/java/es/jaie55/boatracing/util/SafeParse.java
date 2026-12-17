package es.jaie55.boatracing.util;

/**
 * Strict, bounded parsers for user-supplied command/GUI numbers. Rejects overflow,
 * non-finite doubles (NaN/Infinity) and values outside sensible coordinate limits.
 */
public final class SafeParse {
    public static final double MAX_COORD = 30_000_000.0;

    private SafeParse() {
    }

    public static Integer intInRange(String raw, int min, int max) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || !s.matches("[+-]?\\d+")) return null;
        try {
            long value = Long.parseLong(s);
            if (value < min || value > max) return null;
            return (int) value;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Long longInRange(String raw, long min, long max) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || !s.matches("[+-]?\\d+")) return null;
        try {
            long value = Long.parseLong(s);
            return value >= min && value <= max ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Double finiteDoubleInRange(String raw, double min, double max) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        try {
            double value = Double.parseDouble(s);
            if (!Double.isFinite(value) || value < min || value > max) return null;
            return value;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static double clampFinite(double value, double min, double max, double fallback) {
        if (!Double.isFinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }

    public static long clampFinite(long value, long min, long max, long fallback) {
        if (value == Long.MIN_VALUE || value == Long.MAX_VALUE) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
