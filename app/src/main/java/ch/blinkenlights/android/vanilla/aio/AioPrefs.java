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
package ch.blinkenlights.android.vanilla.aio;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;

import ch.blinkenlights.android.vanilla.R;
import ch.blinkenlights.android.vanilla.SharedPrefHelper;
import ch.blinkenlights.android.vanilla.ThemeHelper;

/**
 * Preference keys and small helpers for the built-in add-ons
 * (tag editor, lyrics, cover art, metadata fetching and headphone detector).
 */
public final class AioPrefs {

	private AioPrefs() {}

	/** Flat teal accent used by the add-on screens. */
	public static final int ACCENT = 0xFF26A69A;
	public static final int NEUTRAL = 0xFF757575;

	public static final String KEY_LYRICS_TEXT_SIZE = "aio_lyrics_text_size";
	public static final String KEY_LYRICS_AUTOSCROLL = "aio_lyrics_autoscroll";
	public static final String KEY_LYRICS_TAP_COVER = "aio_lyrics_tap_cover";
	public static final String KEY_HEADPHONE_AUTOPLAY = "aio_headphone_autoplay";

	public static final String DEFAULT_LYRICS_TEXT_SIZE = "17";

	public static SharedPreferences prefs(Context ctx) {
		return SharedPrefHelper.getSettings(ctx);
	}

	public static int lyricsTextSizeSp(Context ctx) {
		String v = prefs(ctx).getString(KEY_LYRICS_TEXT_SIZE, DEFAULT_LYRICS_TEXT_SIZE);
		try {
			return Integer.parseInt(v);
		} catch (Exception e) {
			return 17;
		}
	}

	public static boolean lyricsAutoScroll(Context ctx) {
		return prefs(ctx).getBoolean(KEY_LYRICS_AUTOSCROLL, true);
	}

	public static boolean tapCoverForLyrics(Context ctx) {
		return prefs(ctx).getBoolean(KEY_LYRICS_TAP_COVER, true);
	}

	public static boolean headphoneAutoplay(Context ctx) {
		return prefs(ctx).getBoolean(KEY_HEADPHONE_AUTOPLAY, false);
	}

	/** Primary text color of the current theme. */
	public static int colorPrimaryText(Context ctx) {
		return themeColor(ctx, android.R.attr.textColorPrimary, 0xFFEEEEEE);
	}

	/** Secondary (dimmed) text color of the current theme. */
	public static int colorSecondaryText(Context ctx) {
		return themeColor(ctx, android.R.attr.textColorSecondary, 0xFF9E9E9E);
	}

	/** Window background color of the current theme. */
	public static int colorBackground(Context ctx) {
		return themeColor(ctx, android.R.attr.colorBackground, 0xFF181818);
	}

	private static int themeColor(Context ctx, int attr, int fallback) {
		try {
			int c = ThemeHelper.fetchThemeColor(ctx, attr);
			if (c == 0) {
				TypedValue tv = new TypedValue();
				if (ctx.getTheme().resolveAttribute(attr, tv, true) && tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
					return tv.data;
				}
				return fallback;
			}
			return c;
		} catch (Exception e) {
			return fallback;
		}
	}

	public static int dp(Context ctx, float dp) {
		return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
	}
}
