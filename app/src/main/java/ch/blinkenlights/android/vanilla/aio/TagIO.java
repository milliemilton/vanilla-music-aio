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
import android.net.Uri;
import android.util.Log;

import org.jaudiotagger.audio.AudioFile;
import org.jaudiotagger.audio.AudioFileIO;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.TagOptionSingleton;
import org.jaudiotagger.tag.id3.AbstractID3v2Tag;
import org.jaudiotagger.tag.id3.ID3v22Tag;
import org.jaudiotagger.tag.id3.valuepair.ImageFormats;
import org.jaudiotagger.tag.images.AndroidArtwork;
import org.jaudiotagger.tag.images.Artwork;
import org.jaudiotagger.tag.reference.ID3V2Version;
import org.jaudiotagger.tag.reference.PictureTypes;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.EnumMap;
import java.util.Map;

/**
 * All jaudiotagger access lives here. Edits always happen on a cache copy so a
 * failure can never corrupt the original audio file.
 */
public final class TagIO {

	private static final String TAG = "VanillaAIO";

	static {
		try {
			TagOptionSingleton.getInstance().setAndroid(true);
		} catch (Throwable t) {
			Log.w(TAG, "Could not initialise jaudiotagger android mode", t);
		}
	}

	private TagIO() {}

	public static final FieldKey[] EDIT_KEYS = {
			FieldKey.TITLE,
			FieldKey.ARTIST,
			FieldKey.ALBUM,
			FieldKey.ALBUM_ARTIST,
			FieldKey.GENRE,
			FieldKey.YEAR,
			FieldKey.TRACK,
			FieldKey.DISC_NO,
			FieldKey.COMPOSER,
			FieldKey.COMMENT,
			FieldKey.LYRICS,
	};

	public static final class Snapshot {
		public final Map<FieldKey, String> values = new EnumMap<>(FieldKey.class);
		public boolean ok;
		public boolean id3v22;
		public String error;
		public String format = "";
		public byte[] artwork;
	}

	public static Snapshot read(File file) {
		Snapshot s = new Snapshot();
		try {
			AudioFile af = AudioFileIO.read(file);
			try {
				if (af.getAudioHeader() != null) {
					s.format = af.getAudioHeader().getFormat();
				}
			} catch (Throwable ignored) {
			}
			Tag tag = af.getTag();
			if (tag == null) {
				s.ok = true;
				return s;
			}
			s.id3v22 = tag instanceof ID3v22Tag;
			for (FieldKey key : EDIT_KEYS) {
				try {
					String v = tag.getFirst(key);
					s.values.put(key, v == null ? "" : v);
				} catch (Throwable ignored) {
					s.values.put(key, "");
				}
			}
			try {
				Artwork art = tag.getFirstArtwork();
				if (art != null) s.artwork = art.getBinaryData();
			} catch (Throwable ignored) {
			}
			s.ok = true;
		} catch (Throwable t) {
			s.ok = false;
			s.error = t.getMessage() == null ? t.toString() : t.getMessage();
		}
		return s;
	}

	public static String readLyrics(File file) {
		try {
			AudioFile af = AudioFileIO.read(file);
			Tag tag = af.getTag();
			if (tag == null) return null;
			String v = tag.getFirst(FieldKey.LYRICS);
			return v == null ? null : v;
		} catch (Throwable t) {
			return null;
		}
	}

	public static byte[] readArtwork(File file) {
		try {
			AudioFile af = AudioFileIO.read(file);
			Tag tag = af.getTag();
			if (tag == null) return null;
			Artwork art = tag.getFirstArtwork();
			return art == null ? null : art.getBinaryData();
		} catch (Throwable t) {
			return null;
		}
	}

	/** Copies the source file into a private cache working copy. */
	public static File makeWorkCopy(Context ctx, File src) throws IOException {
		File dir = new File(ctx.getCacheDir(), "aio-work");
		if (!dir.exists() && !dir.mkdirs()) {
			throw new IOException("Cannot create work directory");
		}
		cleanupOld(dir);
		String name = src.getName();
		int dot = name.lastIndexOf('.');
		String ext = dot > 0 ? name.substring(dot) : "";
		File dst = new File(dir, "work-" + System.currentTimeMillis() + ext);
		InputStream in = openInput(ctx, src);
		if (in == null) throw new IOException("Cannot read " + src.getName());
		try (InputStream is = in; OutputStream os = new FileOutputStream(dst)) {
			AioStorage.copy(is, os);
		}
		return dst;
	}

	public static InputStream openInput(Context ctx, File file) {
		try {
			return new FileInputStream(file);
		} catch (Throwable t) {
			try {
				Uri uri = AioStorage.mediaStoreUri(ctx, file);
				if (uri != null) {
					InputStream in = ctx.getContentResolver().openInputStream(uri);
					if (in != null) return in;
				}
			} catch (Throwable ignored) {
			}
		}
		return null;
	}

	private static void cleanupOld(File dir) {
		File[] files = dir.listFiles();
		if (files == null) return;
		long now = System.currentTimeMillis();
		for (File f : files) {
			if (now - f.lastModified() > 24L * 3600L * 1000L) {
				//noinspection ResultOfMethodCallIgnored
				f.delete();
			}
		}
	}

	/**
	 * Applies the given fields to the working copy and writes it back with
	 * jaudiotagger. Throws on any error (the original file is untouched).
	 */
	public static void writeTags(File work, Map<FieldKey, String> values, boolean upgradeId3v2, byte[] artwork) throws Exception {
		AudioFile af = AudioFileIO.read(work);
		Tag tag = af.getTagOrCreateAndSetDefault();
		if (upgradeId3v2 && tag instanceof ID3v22Tag) {
			tag = af.convertID3Tag((AbstractID3v2Tag) tag, ID3V2Version.ID3_V24);
			af.setTag(tag);
		}
		if (values != null) {
			for (Map.Entry<FieldKey, String> e : values.entrySet()) {
				FieldKey key = e.getKey();
				String val = e.getValue();
				if (key == FieldKey.COVER_ART) continue;
				if (val == null) val = "";
				if (key != FieldKey.LYRICS) val = val.trim();
				if (val.isEmpty()) {
					try {
						tag.deleteField(key);
					} catch (Throwable ignored) {
					}
				} else {
					tag.setField(key, val);
				}
			}
		}
		if (artwork != null && artwork.length > 0) {
			applyArtwork(tag, artwork);
		}
		af.setTag(tag);
		AudioFileIO.write(af);

		// Verify that the resulting file is still readable
		AudioFile check = AudioFileIO.read(work);
		if (check.getTag() == null && (values != null && !values.isEmpty() || artwork != null)) {
			throw new IOException("Written tag could not be verified");
		}
	}

	private static void applyArtwork(Tag tag, byte[] artwork) throws Exception {
		AndroidArtwork art = new AndroidArtwork();
		art.setBinaryData(artwork);
		String mime = null;
		try {
			mime = ImageFormats.getMimeTypeForBinarySignature(artwork);
		} catch (Throwable ignored) {
		}
		art.setMimeType(mime == null || mime.isEmpty() ? "image/jpeg" : mime);
		art.setDescription("");
		art.setPictureType(PictureTypes.DEFAULT_ID);
		try {
			tag.deleteArtworkField();
		} catch (Throwable ignored) {
		}
		tag.setField(art);
	}
}
