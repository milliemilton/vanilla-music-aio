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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Tiny HTTP helper built on HttpURLConnection. No third party network stack needed.
 */
public final class AioHttp {

	private AioHttp() {}

	public static final String USER_AGENT = "VanillaMusicAIO/1.4.8-aio (https://github.com/milliemilton/vanilla-music-aio)";

	public static String urlEncode(String s) {
		try {
			return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
		} catch (Exception e) {
			return "";
		}
	}

	public static String getString(String url) throws IOException {
		return new String(getBytes(url, "application/json"), StandardCharsets.UTF_8);
	}

	public static byte[] getBytes(String url, String accept) throws IOException {
		HttpURLConnection conn = null;
		try {
			for (int attempt = 0; attempt < 4; attempt++) {
				String current = url;
				boolean retry = false;
				for (int hop = 0; hop < 6; hop++) {
					conn = (HttpURLConnection) new URL(current).openConnection();
					conn.setInstanceFollowRedirects(false);
					conn.setConnectTimeout(15000);
					conn.setReadTimeout(25000);
					conn.setRequestProperty("User-Agent", USER_AGENT);
					conn.setRequestProperty("Accept-Encoding", "identity");
					if (accept != null) {
						conn.setRequestProperty("Accept", accept);
					}
					conn.connect();
					int code = conn.getResponseCode();
					if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
							|| code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
						String loc = conn.getHeaderField("Location");
						if (loc == null) {
							throw new IOException("Redirect without Location from " + current);
						}
						current = new URL(new URL(current), loc).toString();
						conn.disconnect();
						conn = null;
						continue;
					}
					if (code == 503 || code == 429) {
						// MusicBrainz rate limiter: honour Retry-After and try again
						long wait = 1500;
						String ra = conn.getHeaderField("Retry-After");
						if (ra != null) {
							try {
								wait = Math.min(30000, Math.max(500, Long.parseLong(ra.trim()) * 1000L));
							} catch (Throwable ignored) {
							}
						}
						conn.disconnect();
						conn = null;
						try {
							Thread.sleep(wait);
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							throw new IOException("Interrupted", e);
						}
						retry = true;
						break;
					}
					if (code != HttpURLConnection.HTTP_OK) {
						throw new IOException("HTTP " + code + " for " + current);
					}
					InputStream in = conn.getInputStream();
					try {
						ByteArrayOutputStream out = new ByteArrayOutputStream();
						byte[] buf = new byte[8192];
						int n;
						while ((n = in.read(buf)) != -1) {
							if (out.size() + n > 20 * 1024 * 1024) {
								throw new IOException("Response too large: " + current);
							}
							out.write(buf, 0, n);
						}
						return out.toByteArray();
					} finally {
						in.close();
					}
				}
				if (!retry) break;
			}
			throw new IOException("Server busy or too many redirects for " + url);
		} finally {
			if (conn != null) {
				conn.disconnect();
			}
		}
	}

	public static String safeName(String name) {
		if (name == null) return "";
		String s = name;
		if (s.contains("No Title") || s.contains("No Artist") || s.contains("No Album") || s.trim().equals("<unknown>")) {
			return "";
		}
		return s.trim();
	}
}
