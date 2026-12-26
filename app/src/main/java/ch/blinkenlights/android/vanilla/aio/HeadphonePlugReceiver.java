/*
 * Copyright (C) 2026 Vanilla Music AIO contributors
 * Originally based on VanillaPlug (C) 2013-2015 Adrian Ulrich, GPLv3.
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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import ch.blinkenlights.android.vanilla.PlaybackService;
import ch.blinkenlights.android.vanilla.R;

/**
 * Merged headphone detector: starts playback when wired headphones are plugged in.
 * Disabled by default (Settings > Add-ons).
 */
public class HeadphonePlugReceiver extends BroadcastReceiver {

	private static final String TAG = "VanillaAIO";

	@Override
	public void onReceive(Context context, Intent intent) {
		if (intent == null || !Intent.ACTION_HEADSET_PLUG.equals(intent.getAction())) return;
		if (isInitialStickyBroadcast()) return;
		if (!AioPrefs.headphoneAutoplay(context)) return;
		int state = intent.getIntExtra("state", -1);
		if (state != 1) return; // 1 = plugged in

		AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
		if (am != null && am.isMusicActive()) return;

		Intent play = new Intent(PlaybackService.ACTION_PLAY);
		play.setClass(context, PlaybackService.class);
		play.putExtra(PlaybackService.EXTRA_EARLY_NOTIFICATION, true);
		play.putExtra(PlaybackService.EXTRA_FORCE_NOTIFICATION, true);
		try {
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
				context.startForegroundService(play);
			} else {
				context.startService(play);
			}
			Toast.makeText(context, R.string.aio_headphone_toast, Toast.LENGTH_SHORT).show();
		} catch (Throwable t) {
			// Android 12+ may block foreground-service starts from the background
			Log.w(TAG, "Headphone auto-start was blocked by the system", t);
			Toast.makeText(context, R.string.aio_headphone_blocked, Toast.LENGTH_SHORT).show();
		}
	}
}
