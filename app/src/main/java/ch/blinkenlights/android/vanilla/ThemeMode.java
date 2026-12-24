/*
 * Copyright (C) 2026 Vanilla Music AIO contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package ch.blinkenlights.android.vanilla;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * The four-mode theme picker (Follow system / Light / Dark / AMOLED) and the
 * colour palette shared by the redesigned Now Playing page and the library
 * bottom-sheet drawer.
 *
 * The chosen mode is persisted in the existing {@link PrefKeys#SELECTED_THEME}
 * preference as one of the legacy theme ids ("system", "0" = Standard light,
 * "1" = Standard dark, "10" = Pitch Black / AMOLED) so the rest of the app
 * (themes, dialogs, notification colours, existing Settings entries) keeps
 * working without further changes.
 */
public final class ThemeMode {

	private ThemeMode() {}

	public static final int MODE_SYSTEM = 0;
	public static final int MODE_LIGHT = 1;
	public static final int MODE_DARK = 2;
	public static final int MODE_AMOLED = 3;

	public static final int ACCENT = 0xFF26A69A;

	// Palette: light
	private static final int LIGHT_BG = 0xFFFAFAFA;
	private static final int LIGHT_BAR = 0xFFFFFFFF;
	private static final int LIGHT_DRAWER = 0xFFFFFFFF;
	private static final int LIGHT_DIVIDER = 0xFFE2E2E2;
	private static final int LIGHT_PRIMARY = 0xFF1A1A1A;
	private static final int LIGHT_SECONDARY = 0xFF6E6E6E;
	private static final int LIGHT_MUTED = 0xFF9A9A9A;
	private static final int LIGHT_CARD = 0xFFF1F1F1;
	private static final int LIGHT_ICON = 0xFF7A7A7A;
	private static final int LIGHT_TRACK = 0xFFDADADA;

	// Palette: dark
	private static final int DARK_BG = 0xFF181818;
	private static final int DARK_BAR = 0xFF1F1F1F;
	private static final int DARK_DRAWER = 0xFF222222;
	private static final int DARK_DIVIDER = 0xFF333333;
	private static final int DARK_PRIMARY = 0xFFFFFFFF;
	private static final int DARK_SECONDARY = 0xFFA8A8A8;
	private static final int DARK_MUTED = 0xFF7C7C7C;
	private static final int DARK_CARD = 0xFF222222;
	private static final int DARK_ICON = 0xFF8C8C8C;
	private static final int DARK_TRACK = 0xFF3A3A3A;

	// Palette: AMOLED
	private static final int AMOLED_BG = 0xFF000000;
	private static final int AMOLED_BAR = 0xFF0A0A0A;
	private static final int AMOLED_DRAWER = 0xFF111111;
	private static final int AMOLED_DIVIDER = 0xFF242424;
	private static final int AMOLED_PRIMARY = 0xFFFFFFFF;
	private static final int AMOLED_SECONDARY = 0xFFA0A0A0;
	private static final int AMOLED_MUTED = 0xFF757575;
	private static final int AMOLED_CARD = 0xFF0E0E0E;
	private static final int AMOLED_ICON = 0xFF808080;
	private static final int AMOLED_TRACK = 0xFF2A2A2A;

	/** Currently stored theme mode (resolved from the persisted theme id). */
	public static int getMode(Context ctx) {
		String pref = SharedPrefHelper.getSettings(ctx).getString(PrefKeys.SELECTED_THEME, PrefDefaults.SELECTED_THEME);
		if (pref == null || "system".equals(pref)) {
			return MODE_SYSTEM;
		}
		if ("10".equals(pref)) {
			return MODE_AMOLED;
		}
		if ("1".equals(pref)) {
			return MODE_DARK;
		}
		if ("0".equals(pref)) {
			return MODE_LIGHT;
		}
		// Legacy explicit theme id: derive light/dark from the generated variants.
		String[] ids = ctx.getResources().getStringArray(R.array.theme_ids);
		String[] variants = ctx.getResources().getStringArray(R.array.theme_variant);
		for (int i = 0; i < ids.length; i++) {
			if (ids[i].equals(pref)) {
				return "dark".equals(variants[i]) ? MODE_DARK : MODE_LIGHT;
			}
		}
		return MODE_SYSTEM;
	}

	/** Persist a theme mode from the four-mode picker. */
	public static void setMode(Context ctx, int mode) {
		String value;
		switch (mode) {
			case MODE_LIGHT: value = "0"; break;
			case MODE_DARK: value = "1"; break;
			case MODE_AMOLED: value = "10"; break;
			case MODE_SYSTEM:
			default: value = "system"; break;
		}
		SharedPreferences.Editor editor = SharedPrefHelper.getSettings(ctx).edit();
		editor.putString(PrefKeys.SELECTED_THEME, value);
		editor.apply();
	}

	/** The mode key stored in preferences (used for equality checks). */
	public static String storageValue(int mode) {
		switch (mode) {
			case MODE_LIGHT: return "0";
			case MODE_DARK: return "1";
			case MODE_AMOLED: return "10";
			default: return "system";
		}
	}

	public static int labelRes(int mode) {
		switch (mode) {
			case MODE_LIGHT: return R.string.aio_theme_mode_light;
			case MODE_DARK: return R.string.aio_theme_mode_dark;
			case MODE_AMOLED: return R.string.aio_theme_mode_amoled;
			default: return R.string.aio_theme_mode_system;
		}
	}

	/** True when the effective appearance is dark (Dark, AMOLED or system night). */
	public static boolean isDark(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_SYSTEM) {
			int uiMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
			return uiMode == Configuration.UI_MODE_NIGHT_YES;
		}
		return mode == MODE_DARK || mode == MODE_AMOLED;
	}

	public static boolean isAmoled(Context ctx) {
		return getMode(ctx) == MODE_AMOLED;
	}

	public static int background(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_BG;
		if (isDark(ctx)) return DARK_BG;
		return LIGHT_BG;
	}

	public static int barBackground(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_BAR;
		if (isDark(ctx)) return DARK_BAR;
		return LIGHT_BAR;
	}

	public static int drawerBackground(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_DRAWER;
		if (isDark(ctx)) return DARK_DRAWER;
		return LIGHT_DRAWER;
	}

	public static int divider(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_DIVIDER;
		if (isDark(ctx)) return DARK_DIVIDER;
		return LIGHT_DIVIDER;
	}

	public static int textPrimary(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_PRIMARY;
		if (isDark(ctx)) return DARK_PRIMARY;
		return LIGHT_PRIMARY;
	}

	public static int textSecondary(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_SECONDARY;
		if (isDark(ctx)) return DARK_SECONDARY;
		return LIGHT_SECONDARY;
	}

	public static int textMuted(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_MUTED;
		if (isDark(ctx)) return DARK_MUTED;
		return LIGHT_MUTED;
	}

	public static int cardBackground(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_CARD;
		if (isDark(ctx)) return DARK_CARD;
		return LIGHT_CARD;
	}

	public static int iconInactive(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_ICON;
		if (isDark(ctx)) return DARK_ICON;
		return LIGHT_ICON;
	}

	public static int track(Context ctx) {
		int mode = getMode(ctx);
		if (mode == MODE_AMOLED) return AMOLED_TRACK;
		if (isDark(ctx)) return DARK_TRACK;
		return LIGHT_TRACK;
	}

	/** Blend a colour towards transparent. */
	public static int alpha(int color, int alpha) {
		return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
	}

	/**
	 * Draw content edge-to-edge with transparent system bars. The calling
	 * activity must apply the WindowInsets padding itself.
	 */
	public static void applyEdgeToEdge(Activity activity) {
		Window window = activity.getWindow();
		WindowCompat.setDecorFitsSystemWindows(window, false);
		window.setStatusBarColor(Color.TRANSPARENT);
		window.setNavigationBarColor(Color.TRANSPARENT);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
			window.setNavigationBarContrastEnforced(false);
			window.setStatusBarContrastEnforced(false);
		}
		applySystemBarIcons(activity);
	}

	/** Alias used by the drawer activity. */
	public static void applySystemBars(Activity activity) {
		applySystemBarIcons(activity);
	}

	/** Light status/navigation icons on Dark & AMOLED, dark icons on Light. */
	public static void applySystemBarIcons(Activity activity) {
		Window window = activity.getWindow();
		View decor = window.getDecorView();
		WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, decor);
		if (controller == null) {
			return;
		}
		boolean lightIcons = isDark(activity);
		controller.setAppearanceLightStatusBars(!lightIcons);
		controller.setAppearanceLightNavigationBars(!lightIcons);
	}
}
