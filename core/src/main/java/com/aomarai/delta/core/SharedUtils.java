package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Shared utilities (M14, #249): colour-space conversions
 * (RGB ↔ Lab, OkLab), sprite scaling (2×/3×/rotated), an
 * i18n localization loader, config annotation-driven widget
 * metadata, and a region helper.
 */
@NullMarked
public final class SharedUtils {

    private SharedUtils() {}

    /** Colour: RGB ↔ Lab and OkLab conversions. */
    public static final class Color {

        private Color() {}

        /** An RGB colour. */
        public record Rgb(double r, double g, double b) {}

        /** A CIE Lab colour. */
        public record Lab(double l, double a, double b) {}

        /** An OkLab colour. */
        public record Oklab(double l, double a, double b) {}

        /** RGB → Lab. */
        public static Lab toLab(Rgb rgb) {
            double r = linearize(rgb.r());
            double g = linearize(rgb.g());
            double b = linearize(rgb.b());
            double x = r * 0.4124564 + g * 0.3575761 + b * 0.1804372;
            double y = r * 0.2126729 + g * 0.7151522 + b * 0.0721750;
            double z = r * 0.0193339 + g * 0.1191920 + b * 0.9503041;
            double fx = labF(x / 0.9505);
            double fy = labF(y / 1.0);
            double fz = labF(z / 1.0891);
            return new Lab(116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz));
        }

        /** Lab → RGB. */
        public static Rgb fromLab(Lab lab) {
            double fy = (lab.l() + 16) / 116;
            double fx = fy + lab.a() / 500;
            double fz = fy - lab.b() / 200;
            double x = 0.9505 * labFInv(fx);
            double y = labFInv(fy);
            double z = 1.0891 * labFInv(fz);
            double r = x * 3.2409803 + y * -1.5372385 + z * -0.4987108;
            double g = x * -0.9692436 + y * 1.8759900 + z * 0.0415577;
            double b = x * 0.0556466 + y * -0.2040410 + z * 1.0573111;
            return new Rgb(delinearize(r), delinearize(g), delinearize(b));
        }

        /** RGB → OkLab. */
        public static Oklab toOklab(Rgb rgb) {
            double r = linearize(rgb.r());
            double g = linearize(rgb.g());
            double b = linearize(rgb.b());
            double l = 0.4124567 * r + 0.3575761 * g + 0.1804501 * b;
            double m = 0.2126730 * r + 0.7151522 * g + 0.0721747 * b;
            double s = 0.0196334 * r + 0.1191893 * g + 0.9502272 * b;
            double l_ = Math.cbrt(l);
            double m_ = Math.cbrt(m);
            double s_ = Math.cbrt(s);
            return new Oklab(
                    0.2104542553 * l_ + 0.7936279091 * m_ - 0.0040723378 * s_,
                    1.9779985001 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
                    0.0259040371 * l_ + 0.7827717662 * m_ - 0.8084425267 * s_);
        }

        private static double linearize(double c) {
            return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
        }

        private static double delinearize(double c) {
            return c <= 0.0031308 ? c * 12.92 : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
        }

        private static double labF(double t) {
            double delta = 6.0 / 29.0;
            return t > delta * delta * delta ? Math.cbrt(t) : t / (3 * delta * delta) + 4.0 / 29.0;
        }

        private static double labFInv(double t) {
            double delta = 6.0 / 29.0;
            return t > delta ? t * t * t : 3 * delta * delta * (t - 4.0 / 29.0);
        }
    }

    /** Sprite scaling: nearest-neighbour 2×/3× and rotated resample. */
    public static final class SpriteScaling {

        private SpriteScaling() {}

        /** Scale a grayscale sprite by an integer factor. */
        public static int[][] scale(int[][] src, int factor) {
            if (factor < 1) {
                throw new IllegalArgumentException("factor must be >= 1");
            }
            int[][] out = new int[src.length * factor][src[0].length * factor];
            for (int y = 0; y < src.length; y++) {
                for (int x = 0; x < src[0].length; x++) {
                    for (int dy = 0; dy < factor; dy++) {
                        for (int dx = 0; dx < factor; dx++) {
                            out[y * factor + dy][x * factor + dx] = src[y][x];
                        }
                    }
                }
            }
            return out;
        }

        /** Rotate a sprite by quarter turns. */
        public static int[][] rotate(int[][] src, int quarterTurns) {
            int[][] out = src;
            int turns = ((quarterTurns % 4) + 4) % 4;
            for (int i = 0; i < turns; i++) {
                int h = out.length;
                int w = out[0].length;
                int[][] next = new int[w][h];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        next[x][h - 1 - y] = out[y][x];
                    }
                }
                out = next;
            }
            return out;
        }
    }

    /** i18n localization loader: key → text per locale. */
    public static final class I18n {

        private I18n() {}

        /** A locale table; missing keys fall back to the key itself. */
        public static final class Table {
            private final java.util.Map<String, String> entries = new java.util.HashMap<>();

            /** Parse {@code key=value} lines. */
            public void load(String text) {
                for (String line : text.split("\\R")) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                        continue;
                    }
                    int eq = trimmed.indexOf('=');
                    if (eq > 0) {
                        entries.put(trimmed.substring(0, eq).trim(),
                                trimmed.substring(eq + 1).trim());
                    }
                }
            }

            public String get(String key) {
                return entries.getOrDefault(key, key);
            }
        }
    }

    /** Config annotation-driven widgets: field metadata → widget kind. */
    public static final class ConfigWidgets {

        private ConfigWidgets() {}

        /** Widget kinds derived from field type. */
        public enum Kind {
            NUMBER, BOOLEAN, TEXT, ENUM
        }

        /** Widget kind for a Java type. */
        public static Kind kindFor(Class<?> type) {
            if (type == boolean.class || type == Boolean.class) {
                return Kind.BOOLEAN;
            }
            if (type == int.class || type == long.class || type == double.class
                    || type == float.class || Number.class.isAssignableFrom(type)) {
                return Kind.NUMBER;
            }
            if (type == String.class) {
                return Kind.TEXT;
            }
            if (type.isEnum()) {
                return Kind.ENUM;
            }
            return Kind.TEXT;
        }

        /** Migrate a legacy config key to its current name. */
        public static String migrateKey(String key, java.util.Map<String, String> legacy) {
            return legacy.getOrDefault(key, key);
        }
    }

    /** Region helper: bounds and offsets over chunked regions. */
    public static final class RegionHelper {

        private RegionHelper() {}

        /** The chunk index of a coordinate in a 16-block grid. */
        public static int chunkIndex(long coordinate) {
            return (int) Math.floorDiv(coordinate, 16);
        }

        /** The local offset of a coordinate within its chunk. */
        public static int localOffset(long coordinate) {
            return (int) Math.floorMod(coordinate, 16);
        }
    }
}
