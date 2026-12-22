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

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import ch.blinkenlights.android.vanilla.LibraryAdapter;
import ch.blinkenlights.android.vanilla.MediaUtils;
import ch.blinkenlights.android.vanilla.Song;

/**
 * Launchers for the built-in add-on activities. The old external plugin
 * broadcast handshake is not needed anymore because everything ships in one app.
 */
public final class AioTools {

	private AioTools() {}

	public static final String EXTRA_PATH = "aio_path";
	public static final String EXTRA_TITLE = "aio_title";
	public static final String EXTRA_ARTIST = "aio_artist";
	public static final String EXTRA_ALBUM = "aio_album";
	public static final String EXTRA_DURATION = "aio_duration_ms";
	public static final String EXTRA_AUTO_SEARCH = "aio_auto_search";

	private static Intent base(Context ctx, Class<?> cls, Song song) {
		Intent i = new Intent(ctx, cls);
		if (song != null) {
			i.putExtra(EXTRA_PATH, song.path);
			i.putExtra(EXTRA_TITLE, song.title);
			i.putExtra(EXTRA_ARTIST, song.artist);
			i.putExtra(EXTRA_ALBUM, song.album);
			i.putExtra(EXTRA_DURATION, song.duration);
		}
		return i;
	}

	public static void openTagEditor(Activity a, Song song) {
		a.startActivity(base(a, TagEditorActivity.class, song));
	}

	public static void openLyrics(Activity a, Song song, boolean autoSearch) {
		Intent i = base(a, LyricsActivity.class, song);
		i.putExtra(EXTRA_AUTO_SEARCH, autoSearch);
		a.startActivity(i);
	}

	public static void openCoverPicker(Activity a, Song song) {
		a.startActivity(base(a, CoverPickerActivity.class, song));
	}

	public static void openMetadata(Activity a, Song song) {
		a.startActivity(base(a, MetadataFetchActivity.class, song));
	}

	/** Resolves the song of a library row context menu intent. */
	public static Song songFromRow(Context ctx, Intent rowData) {
		if (rowData == null) return null;
		int type = rowData.getIntExtra(LibraryAdapter.DATA_TYPE, MediaUtils.TYPE_INVALID);
		if (type != MediaUtils.TYPE_SONG) return null;
		long id = rowData.getLongExtra(LibraryAdapter.DATA_ID, LibraryAdapter.INVALID_ID);
		if (id == LibraryAdapter.INVALID_ID) {
			id = rowData.getLongExtra("id", LibraryAdapter.INVALID_ID);
		}
		if (id == LibraryAdapter.INVALID_ID) return null;
		try {
			return MediaUtils.getSongByTypeId(ctx, MediaUtils.TYPE_SONG, id);
		} catch (Throwable t) {
			return null;
		}
	}
}
