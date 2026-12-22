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

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Reads lyrics saved next to or inside an audio file, and local artwork.
 */
public final class LocalLyrics {

	private LocalLyrics() {}

	public static final class Result {
		public final String text;
		public final String source;

		public Result(String text, String source) {
			this.text = text;
			this.source = source;
		}
	}

	public static File sidecarFile(File audio) {
		String name = audio.getName();
		int dot = name.lastIndexOf('.');
		String base = dot > 0 ? name.substring(0, dot) : name;
		return new File(audio.getParentFile(), base + ".lrc");
	}

	public static File existingSidecar(File audio) {
		File parent = audio.getParentFile();
		if (parent == null) return null;
		String name = audio.getName();
		int dot = name.lastIndexOf('.');
		String base = dot > 0 ? name.substring(0, dot) : name;
		String[] candidates = {base + ".lrc", base + ".LRC", base + ".Lrc"};
		for (String n : candidates) {
			File f = new File(parent, n);
			if (f.exists() && f.isFile() && f.canRead()) return f;
		}
		return null;
	}

	/** Sidecar .lrc wins over embedded tag lyrics. Returns null if neither exists. */
	public static Result load(File audioFile) {
		if (audioFile == null) return null;
		File sidecar = existingSidecar(audioFile);
		if (sidecar != null) {
			String text = readText(sidecar);
			if (text != null && !text.trim().isEmpty()) {
				return new Result(text, sidecar.getName());
			}
		}
		String embedded = TagIO.readLyrics(audioFile);
		if (embedded != null && !embedded.trim().isEmpty()) {
			return new Result(embedded, "tag");
		}
		return null;
	}

	private static String readText(File f) {
		try (InputStream in = new FileInputStream(f)) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			AioStorage.copy(in, out);
			return new String(out.toByteArray(), StandardCharsets.UTF_8);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Embedded artwork first, then common cover file names in the same folder. */
	public static byte[] loadArtwork(File audioFile) {
		if (audioFile == null) return null;
		byte[] embedded = TagIO.readArtwork(audioFile);
		if (embedded != null && embedded.length > 0) return embedded;
		File parent = audioFile.getParentFile();
		if (parent == null) return null;
		String[] names = {"folder.jpg", "cover.jpg", "Folder.jpg", "Cover.jpg", "folder.png", "cover.png", "albumart.jpg"};
		for (String n : names) {
			File f = new File(parent, n);
			if (f.exists() && f.isFile()) {
				try {
					String lower = f.getName().toLowerCase(Locale.US);
					if (lower.endsWith(".png")) continue; // avoid loading big unrelated pngs unless no jpg
					byte[] b = new byte[(int) f.length()];
					try (InputStream in = new FileInputStream(f)) {
						int off = 0, r;
						while (off < b.length && (r = in.read(b, off, b.length - off)) != -1) off += r;
					}
					if (b.length > 0) return b;
				} catch (Throwable ignored) {
				}
			}
		}
		return null;
	}

	public static Bitmap decodeThumb(byte[] data, int maxPx) {
		if (data == null || data.length == 0) return null;
		try {
			BitmapFactory.Options bounds = new BitmapFactory.Options();
			bounds.inJustDecodeBounds = true;
			BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
			int sample = 1;
			while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) {
				sample *= 2;
			}
			BitmapFactory.Options opts = new BitmapFactory.Options();
			opts.inSampleSize = sample;
			return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
		} catch (Throwable t) {
			return null;
		}
	}

	public static int[] imageDimensions(byte[] data) {
		if (data == null || data.length == 0) return null;
		try {
			BitmapFactory.Options bounds = new BitmapFactory.Options();
			bounds.inJustDecodeBounds = true;
			BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
			if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
			return new int[]{bounds.outWidth, bounds.outHeight};
		} catch (Throwable t) {
			return null;
		}
	}
}
