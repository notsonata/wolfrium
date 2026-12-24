package org.wolfnative.sample;

import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/**
 * The app's own language: English unless the player picks another one in Settings
 * (SharedPreferences "display", key "language"). It does not follow the system language.
 */
public final class AppLanguage {
    public static final String KEY = "language";
    public static final String DEFAULT = "en";

    private AppLanguage() {}

    public static String get(Context c) {
        return c.getSharedPreferences("display", Context.MODE_PRIVATE).getString(KEY, DEFAULT);
    }

    public static void set(Context c, String language) {
        c.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putString(KEY, language).commit();
    }

    /** Set on a thread whose texts are written in English whatever the language (GameCheck's report). */
    static final ThreadLocal<Boolean> ENGLISH = new ThreadLocal<>();

    /** Whether the current language (set by {@link #wrap}) is Spanish. */
    public static boolean es() { return "es".equals(Locale.getDefault().getLanguage()) && ENGLISH.get() == null; }

    /** The Spanish or English text for the current language. */
    public static String tr(String es, String en) { return es() ? es : en; }

    /** Wraps an activity's base context so its resources and Locale.getDefault() use the chosen language. */
    public static Context wrap(Context base) {
        Locale locale = new Locale(get(base));
        Locale.setDefault(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        return base.createConfigurationContext(config);
    }
}
