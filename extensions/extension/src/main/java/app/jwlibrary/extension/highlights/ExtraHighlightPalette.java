package app.jwlibrary.extension.highlights;

/**
 * Defines the 6 additional highlight colors (IDs 7..12) layered on top of JW Library's
 * 6 built-in colors (1=Yellow, 2=Green, 3=Blue, 4=Pink, 5=Orange, 6=Purple).
 *
 * Each extra color maps to a closest built-in fallback color (1..6) for SQLite storage so
 * UserMark.ColorIndex stays 100% valid for JW Library's native database, notes, and backups.
 */
public final class ExtraHighlightPalette {

    public static final int FIRST_EXTRA_COLOR_ID = 7;
    public static final int LAST_EXTRA_COLOR_ID = 12;
    public static final int FIRST_UNDERLINE_COLOR_ID = 13;
    public static final int LAST_UNDERLINE_COLOR_ID = 18;

    public static final class ColorSpec {
        public final int id;
        public final String name;
        public final String cssKey;
        public final int fallbackBaseColor;
        public final int swatchLightArgb;
        public final int swatchDarkArgb;

        ColorSpec(
            int id,
            String name,
            String cssKey,
            int fallbackBaseColor,
            int swatchLightArgb,
            int swatchDarkArgb
        ) {
            this.id = id;
            this.name = name;
            this.cssKey = cssKey;
            this.fallbackBaseColor = fallbackBaseColor;
            this.swatchLightArgb = swatchLightArgb;
            this.swatchDarkArgb = swatchDarkArgb;
        }
    }

    public static final ColorSpec[] EXTRA_COLORS = new ColorSpec[] {
        new ColorSpec(7, "Red", "red", 4, 0xFFF47C7C, 0xFFE05252),
        new ColorSpec(8, "Teal", "teal", 2, 0xFF52C4B8, 0xFF2CA89B),
        new ColorSpec(9, "Cyan", "cyan", 3, 0xFF4CC9F0, 0xFF26B0D9),
        new ColorSpec(10, "Lime", "lime", 2, 0xFFB7DE4F, 0xFF97C429),
        new ColorSpec(11, "Indigo", "indigo", 6, 0xFF7E8CE0, 0xFF6070CC),
        new ColorSpec(12, "Brown", "brown", 5, 0xFFC29B7B, 0xFFA37A5B),
    };

    public static final String[] DEFAULT_CUSTOM_HEX = new String[] {
        "#E54D4D", "#2DB4A8", "#26C6DA", "#A8D636", "#6C7DD6", "#A68062"
    };

    private ExtraHighlightPalette() {
    }

    public static boolean isExtraColor(int colorId) {
        return colorId >= FIRST_EXTRA_COLOR_ID && colorId <= LAST_UNDERLINE_COLOR_ID;
    }

    public static boolean isUnderlineColor(int colorId) {
        return colorId >= FIRST_UNDERLINE_COLOR_ID && colorId <= LAST_UNDERLINE_COLOR_ID;
    }

    public static ColorSpec findById(int colorId) {
        int lookup = isUnderlineColor(colorId) ? (colorId - 6) : colorId;
        for (ColorSpec spec : EXTRA_COLORS) {
            if (spec.id == lookup) {
                return spec;
            }
        }
        return null;
    }

    public static int fallbackBaseColor(int colorId) {
        ColorSpec spec = findById(colorId);
        return spec != null ? spec.fallbackBaseColor : 1;
    }
}
