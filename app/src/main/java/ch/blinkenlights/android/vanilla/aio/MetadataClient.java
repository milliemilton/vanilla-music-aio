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
import android.util.Log;

import com.geecko.fpcalc.FpCalc;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Metadata lookup: AcoustID audio fingerprinting (Chromaprint via the arm64-v8a
 * fpcalc library) with a MusicBrainz text-search fallback.
 */
public final class MetadataClient {

	private MetadataClient() {}

	private static final String TAG = "VanillaAIO";
	// Public AcoustID client key taken over from the upstream vanilla-music-metadata-fetch plugin.
	private static final String ACOUSTID_CLIENT = "Xh7wA9LRfS";

	public static final int STAGE_FINGERPRINT = 1;
	public static final int STAGE_MUSICBRAINZ = 2;

	public interface StageListener {
		void onStage(int stage);
	}

	public static final class Candidate {
		public String source = "";
		public String mbid = "";
		public String coverMbid = "";
		public String title = "";
		public String artist = "";
		public String album = "";
		public String albumArtist = "";
		public String year = "";
		public String genre = "";
		public String track = "";
		public byte[] cover;
	}

	private static long sLastMbCall = 0;

	private static String esc(String s) {
		if (s == null) return "";
		return s.replaceAll("[+\\-!(){}\\[\\]^\"~*?:\\\\/|]", " ").trim();
	}

	private static String mbGet(String url) throws Exception {
		long now = System.currentTimeMillis();
		long wait = 1100 - (now - sLastMbCall);
		if (wait > 0) {
			try {
				Thread.sleep(wait);
			} catch (InterruptedException ignored) {
			}
		}
		sLastMbCall = System.currentTimeMillis();
		return AioHttp.getString(url);
	}

	private static boolean sFpCalcChecked = false;
	private static boolean sFpCalcWorks = false;

	private static synchronized boolean fpcalcAvailable() {
		if (!sFpCalcChecked) {
			sFpCalcChecked = true;
			try {
				// triggers System.loadLibrary("fpcalc") in the static initialiser
				FpCalc.class.getMethod("fpCalc", String[].class);
				sFpCalcWorks = true;
			} catch (Throwable t) {
				Log.w(TAG, "fpcalc native library unavailable (non-arm64 device?): " + t);
				sFpCalcWorks = false;
			}
		}
		return sFpCalcWorks;
	}

	public static List<Candidate> search(Context ctx, File audio, String title, String artist, String album, StageListener stages) {
		List<Candidate> out = new ArrayList<>();
		String t = AioHttp.safeName(title);
		String ar = AioHttp.safeName(artist);
		String al = AioHttp.safeName(album);

		if (stages != null) stages.onStage(STAGE_FINGERPRINT);
		if (audio != null && audio.exists() && fpcalcAvailable()) {
			try {
				out.addAll(acoustIdLookup(audio));
			} catch (Throwable e) {
				Log.w(TAG, "AcoustID lookup failed, falling back to text search", e);
			}
		}

		if (stages != null) stages.onStage(STAGE_MUSICBRAINZ);
		if (!t.isEmpty()) {
			try {
				out.addAll(musicBrainzSearch(t, ar));
			} catch (Throwable e) {
				Log.w(TAG, "MusicBrainz search failed", e);
			}
		}
		// dedup (same recording + album)
		List<Candidate> dedup = new ArrayList<>();
		for (Candidate c : out) {
			boolean dup = false;
			for (Candidate e : dedup) {
				if (e.mbid.equals(c.mbid) && e.album.equalsIgnoreCase(c.album) && e.title.equalsIgnoreCase(c.title)) {
					dup = true;
					break;
				}
			}
			if (!dup) dedup.add(c);
		}
		return dedup;
	}

	// ------------------------------------------------------------------ AcoustID

	private static List<Candidate> acoustIdLookup(File audio) throws Exception {
		List<Candidate> out = new ArrayList<>();
		String fpJson = FpCalc.fpCalc(new String[]{"-json", audio.getAbsolutePath()});
		if (fpJson == null || fpJson.trim().isEmpty()) return out;
		JSONObject fp = new JSONObject(fpJson);
		String durationStr = fp.optString("duration", "");
		String fingerprint = fp.optString("fingerprint", "");
		if (fingerprint.isEmpty() || durationStr.isEmpty()) return out;
		int duration = (int) Math.round(Double.parseDouble(durationStr));

		String url = "https://api.acoustid.org/v2/lookup?client=" + ACOUSTID_CLIENT
				+ "&meta=recordings+releasegroups+releases&format=json"
				+ "&duration=" + duration
				+ "&fingerprint=" + AioHttp.urlEncode(fingerprint);
		JSONObject root = new JSONObject(AioHttp.getString(url));
		JSONArray results = root.optJSONArray("results");
		if (results == null) return out;

		for (int i = 0; i < results.length(); i++) {
			JSONObject res = results.optJSONObject(i);
			if (res == null) continue;
			JSONArray recs = res.optJSONArray("recordings");
			if (recs == null) continue;
			for (int j = 0; j < recs.length() && out.size() < 8; j++) {
				JSONObject rec = recs.optJSONObject(j);
				if (rec == null) continue;
				Candidate c = new Candidate();
				c.source = "acoustid";
				c.mbid = rec.optString("id", "");
				c.title = rec.optString("title", "");
				c.artist = joinNames(rec.optJSONArray("artists"));

				JSONArray rgs = rec.optJSONArray("releasegroups");
				if (rgs != null && rgs.length() > 0) {
					JSONObject rg = rgs.optJSONObject(0);
					if (rg != null) {
						c.coverMbid = rg.optString("id", "");
						c.album = rg.optString("title", "");
						JSONArray releases = rg.optJSONArray("releases");
						if (releases != null && releases.length() > 0) {
							JSONObject rel = releases.optJSONObject(0);
							if (rel != null) {
								String relTitle = rel.optString("title", "");
								if (c.album.isEmpty()) c.album = relTitle;
								c.year = extractYear(rel);
								String relArtist = joinNames(rel.optJSONArray("artists"));
								if (!relArtist.isEmpty()) c.albumArtist = relArtist;
								c.track = findTrackPosition(rel, c.title);
							}
						}
					}
				}
				if (!c.title.isEmpty()) out.add(c);
			}
		}
		return out;
	}

	private static String extractYear(JSONObject release) {
		JSONObject date = release.optJSONObject("date");
		if (date != null) {
			int y = date.optInt("year", 0);
			if (y > 0) return String.valueOf(y);
		}
		JSONArray events = release.optJSONArray("releaseevents");
		if (events != null) {
			for (int i = 0; i < events.length(); i++) {
				JSONObject ev = events.optJSONObject(i);
				if (ev == null) continue;
				JSONObject d = ev.optJSONObject("date");
				if (d != null && d.optInt("year", 0) > 0) return String.valueOf(d.optInt("year"));
			}
		}
		String s = release.optString("date", "");
		if (s.length() >= 4) return s.substring(0, 4);
		return "";
	}

	private static String findTrackPosition(JSONObject release, String title) {
		try {
			JSONArray mediums = release.optJSONArray("mediums");
			if (mediums == null) return "";
			for (int i = 0; i < mediums.length(); i++) {
				JSONObject m = mediums.optJSONObject(i);
				if (m == null) continue;
				JSONArray tracks = m.optJSONArray("tracks");
				if (tracks == null) continue;
				for (int k = 0; k < tracks.length(); k++) {
					JSONObject tr = tracks.optJSONObject(k);
					if (tr == null) continue;
					if (title.isEmpty() || title.equalsIgnoreCase(tr.optString("title", ""))) {
						int pos = tr.optInt("position", 0);
						if (pos > 0) return String.valueOf(pos);
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return "";
	}

	private static String joinNames(JSONArray arr) {
		if (arr == null) return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < arr.length(); i++) {
			JSONObject o = arr.optJSONObject(i);
			if (o == null) continue;
			String n = o.optString("name", "");
			if (n.isEmpty()) continue;
			if (sb.length() > 0) sb.append(" / ");
			sb.append(n);
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- MusicBrainz

	private static List<Candidate> musicBrainzSearch(String title, String artist) throws Exception {
		List<Candidate> out = new ArrayList<>();
		String q = "recording:\"" + esc(title) + "\"";
		if (!artist.isEmpty()) q += " AND artist:\"" + esc(artist) + "\"";
		String url = "https://musicbrainz.org/ws/2/recording?query=" + AioHttp.urlEncode(q) + "&limit=8&fmt=json";
		JSONObject root = new JSONObject(mbGet(url));
		JSONArray recs = root.optJSONArray("recordings");
		if (recs == null) return out;
		for (int i = 0; i < recs.length(); i++) {
			JSONObject rec = recs.optJSONObject(i);
			if (rec == null) continue;
			Candidate c = new Candidate();
			c.source = "musicbrainz";
			c.mbid = rec.optString("id", "");
			c.title = rec.optString("title", "");
			String credit = joinArtistCredits(rec);
			c.artist = credit;
			String frd = rec.optString("first-release-date", "");
			if (frd.length() >= 4) c.year = frd.substring(0, 4);

			JSONArray releases = rec.optJSONArray("releases");
			if (releases != null && releases.length() > 0) {
				JSONObject rel = releases.optJSONObject(0);
				if (rel != null) {
					JSONObject rg = rel.optJSONObject("release-group");
					if (rg != null) {
						c.coverMbid = rg.optString("id", "");
						c.album = rg.optString("title", "");
						String rgDate = rg.optString("first-release-date", "");
						if (rgDate.length() >= 4) c.year = rgDate.substring(0, 4);
					}
					if (c.album.isEmpty()) c.album = rel.optString("title", "");
					String relDate = rel.optString("date", "");
					if (c.year.isEmpty() && relDate.length() >= 4) c.year = relDate.substring(0, 4);
					if (c.albumArtist.isEmpty()) c.albumArtist = joinArtistCredits(rel);
				}
			}
			if (!c.title.isEmpty()) out.add(c);
		}
		return out;
	}

	private static String joinArtistCredits(JSONObject o) {
		JSONArray credits = o.optJSONArray("artist-credit");
		if (credits == null) return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < credits.length(); i++) {
			JSONObject c = credits.optJSONObject(i);
			if (c == null) continue;
			String n = c.optString("name", "");
			if (n.isEmpty()) {
				JSONObject ar = c.optJSONObject("artist");
				if (ar != null) n = ar.optString("name", "");
			}
			if (n.isEmpty()) continue;
			if (sb.length() > 0) sb.append(" / ");
			sb.append(n);
		}
		return sb.toString();
	}

	/** Adds genre / better album + track info for a selected candidate. */
	public static void fillDetails(Candidate c) {
		if (c == null || c.mbid == null || c.mbid.isEmpty()) return;
		try {
			String url = "https://musicbrainz.org/ws/2/recording/" + c.mbid
					+ "?inc=genres+artist-credits+releases+release-groups&fmt=json";
			JSONObject rec = new JSONObject(mbGet(url));
			JSONArray genres = rec.optJSONArray("genres");
			if (genres != null && genres.length() > 0) {
				JSONObject g = genres.optJSONObject(0);
				if (g != null) c.genre = g.optString("name", "");
			}
			JSONArray releases = rec.optJSONArray("releases");
			if (releases != null && releases.length() > 0) {
				JSONObject rel = releases.optJSONObject(0);
				if (rel != null) {
					JSONObject rg = rel.optJSONObject("release-group");
					if (rg != null && c.album.isEmpty()) c.album = rg.optString("title", "");
					if (c.album.isEmpty()) c.album = rel.optString("title", "");
					String date = rel.optString("date", "");
					if (c.year.isEmpty() && date.length() >= 4) c.year = date.substring(0, 4);
					if (c.albumArtist.isEmpty()) c.albumArtist = joinArtistCredits(rel);
					if (c.track.isEmpty()) c.track = findTrackInMedia(rel, c.mbid);
				}
			}
		} catch (Throwable e) {
			Log.d(TAG, "MusicBrainz detail lookup failed for " + c.mbid, e);
		}
	}

	private static String findTrackInMedia(JSONObject release, String recordingId) {
		try {
			JSONArray media = release.optJSONArray("media");
			if (media == null) return "";
			for (int i = 0; i < media.length(); i++) {
				JSONObject m = media.optJSONObject(i);
				if (m == null) continue;
				JSONArray tracks = m.optJSONArray("tracks");
				if (tracks == null) continue;
				for (int k = 0; k < tracks.length(); k++) {
					JSONObject tr = tracks.optJSONObject(k);
					if (tr == null) continue;
					JSONObject rec = tr.optJSONObject("recording");
					if (rec != null && recordingId.equals(rec.optString("id", ""))) {
						int pos = tr.optInt("position", 0);
						if (pos > 0) return String.valueOf(pos);
						String num = tr.optString("number", "");
						if (!num.isEmpty()) return num;
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return "";
	}

	public static byte[] fetchCover(Candidate c) {
		if (c == null || c.coverMbid == null || c.coverMbid.isEmpty()) return null;
		byte[] b = CoverClient.fetchImage("https://coverartarchive.org/release-group/" + c.coverMbid + "/front-500");
		if (b != null && b.length > 0) return b;
		return null;
	}
}
