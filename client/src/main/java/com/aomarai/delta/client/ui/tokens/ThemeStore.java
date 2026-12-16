package com.aomarai.delta.client.ui.tokens;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The current theme plus the bundled theme set (§32.5 "dark default,
 * light and high-contrast themes share token names"; §32.13).
 *
 * <p>Loading is validate-on-entry: a theme that does not compile
 * ({@link TokenThemeCodec}) or violates the §32.13 checks
 * ({@link ThemeValidation}) never becomes current — that is also the
 * contract the dev hot-reload path relies on (§32.5 "hot reload in
 * development"): parse + validate first, swap only on green.
 */
public final class ThemeStore {

    /** Classpath root of the bundled token data files. */
    public static final String BUNDLED_DIR = "/assets/delta/ui/themes/";

    /** The bundled set; file names double as theme names. */
    public static final List<String> BUNDLED_THEMES =
            List.of("dark", "light", "high-contrast");

    /** §32.13/§32.5: dark is the default. */
    public static final String DEFAULT_THEME = "dark";

    private static volatile TokenTheme current;

    private ThemeStore() {}

    /** The theme every panel renders against (lazily the bundled default). */
    public static TokenTheme current() {
        TokenTheme c = current;
        if (c == null) {
            c = loadBundled(DEFAULT_THEME);
            current = c;
        }
        return c;
    }

    /** Load, compile and validate one bundled theme by name. */
    public static TokenTheme loadBundled(String name) {
        String resource = BUNDLED_DIR + name + ".json";
        try (InputStream in = ThemeStore.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new DeltaException(ErrorCode.E_INTERNAL,
                        "bundled theme not found on the classpath: " + resource);
            }
            return parseTheme(new String(in.readAllBytes(), StandardCharsets.UTF_8), name);
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_INTERNAL,
                    "reading bundled theme " + name + " failed: " + e);
        }
    }

    /**
     * Compile + validate one theme document. Throws {@link DeltaException}
     * (E_MALFORMED) when the schema or any §32.13 check fails, so callers
     * (hot reload included) can treat a throw as "keep the current theme".
     */
    public static TokenTheme parseTheme(String json, String origin) {
        TokenTheme theme = TokenThemeCodec.parse(json, origin);
        List<String> violations = ThemeValidation.violations(theme);
        if (!violations.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "theme '" + origin + "' violates §32.13: "
                            + String.join("; ", violations));
        }
        return theme;
    }

    /** Dev hot-reload swap: only ever called with an already-validated theme. */
    public static void useDevTheme(TokenTheme theme) {
        current = theme;
    }
}
