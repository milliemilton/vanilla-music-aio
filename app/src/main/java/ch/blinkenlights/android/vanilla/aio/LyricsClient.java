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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * LRCLIB client (https://lrclib.net) - free, no API key required.
 * Replaces the dead lyrics.wikia.com engine of the former lyrics plugin.
 */
public final class LyricsClient {

	private LyricsClient() {}

	public static final class Result {
		public long id;
		public String trackName = "";
		public String artistName = "";
		public String albumName = "";
		public String plainLyrics = "";
		public String syncedLyrics = "";
		public double duration;
		public boolean instrumental;

		public boolean hasSynced() {
			return syncedLyrics != null && !syncedLyrics.trim().isEmpty();
		}

		public boolean hasPlain() {
			return plainLyrics != null && !plainLyrics.trim().isEmpty();
		}

		public String preferredLyrics() {
			return hasSynced() ? syncedLyrics : plainLyrics;
		}
	}

	public static List<Result> search(String query) throws Exception {
		String url = "https://lrclib.net/api/search?q=" + AioHttp.urlEncode(query);
		String body = AioHttp.getString(url);
		JSONArray arr = new JSONArray(body);
		List<Result> out = new ArrayList<>();
		for (int i = 0; i < arr.length(); i++) {
			JSONObject o = arr.optJSONObject(i);
			if (o == null) continue;
			Result r = parse(o);
			if (r.instrumental) continue;
			if (!r.hasSynced() && !r.hasPlain()) continue;
			out.add(r);
		}
		return out;
	}

	/** Exact signature lookup via /api/get. Returns null when there is no exact match. */
	public static Result getExact(String title, String artist, String album, int durationSeconds) {
		if (title == null || title.isEmpty() || artist == null || artist.isEmpty() || durationSeconds <= 0) {
			return null;
		}
		try {
			StringBuilder url = new StringBuilder("https://lrclib.net/api/get?track_name=")
					.append(AioHttp.urlEncode(title))
					.append("&artist_name=").append(AioHttp.urlEncode(artist))
					.append("&duration=").append(durationSeconds);
			if (album != null && !album.isEmpty()) {
				url.append("&album_name=").append(AioHttp.urlEncode(album));
			}
			String body = AioHttp.getString(url.toString());
			Result r = parse(new JSONObject(body));
			if (r.instrumental || (!r.hasSynced() && !r.hasPlain())) return null;
			return r;
		} catch (Throwable t) {
			return null;
		}
	}

	private static Result parse(JSONObject o) {
		Result r = new Result();
		r.id = o.optLong("id", -1);
		r.trackName = o.optString("trackName", "");
		r.artistName = o.optString("artistName", "");
		r.albumName = o.optString("albumName", "");
		r.plainLyrics = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "");
		r.syncedLyrics = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
		r.duration = o.optDouble("duration", 0);
		r.instrumental = o.optBoolean("instrumental", false);
		return r;
	}

	public static String formatDuration(double seconds) {
		if (seconds <= 0) return "--:--";
		long total = Math.round(seconds);
		return String.format(Locale.US, "%d:%02d", total / 60, total % 60);
	}
}
