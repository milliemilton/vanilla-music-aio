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
import android.os.Handler;
import android.os.Looper;
import ch.blinkenlights.android.medialibrary.MediaLibrary;
import ch.blinkenlights.android.vanilla.PlaybackService;

import org.jaudiotagger.tag.FieldKey;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Writes tag changes on a background thread: copy -> edit copy -> ask AioStorage
 * to replace the original safely.
 */
public final class TagWriteTask {


	private TagWriteTask() {}

	public interface Callback {
		void onDone(boolean success, String message);
	}

	private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
	private static final Handler MAIN = new Handler(Looper.getMainLooper());

	public static void write(final Activity activity,
	                         final AioStorage.Writer writer,
	                         final File original,
	                         final Map<FieldKey, String> fields,
	                         final boolean upgradeId3v2,
	                         final byte[] artwork,
	                         final Callback cb) {
		final android.content.Context app = activity.getApplicationContext();
		EXEC.execute(new Runnable() {
			@Override
			public void run() {
								File work = null;
				try {
					work = TagIO.makeWorkCopy(app, original);
					TagIO.writeTags(work, fields, upgradeId3v2, artwork);
					final File workFile = work;
					MAIN.post(new Runnable() {
						@Override
						public void run() {
							writer.writeFile(original, workFile, new AioStorage.Callback() {
								@Override
								public void onWriteResult(boolean success, File target, String message) {
									//noinspection ResultOfMethodCallIgnored
									workFile.delete();
									if (success) {
										AioStorage.scan(app, original);
										// Cover caches (memory + disk), Now Playing, the library
										// drawer and widgets must pick up the new artwork at once.
										// The app keeps its own library: rescan, then refresh the queue and covers.
										MediaLibrary.rescanFile(app, original, new Runnable() {
											@Override
											public void run() {
												MAIN.post(new Runnable() {
													@Override
													public void run() {
														// null file: drop all cover caches, the ids just changed
														AioTools.notifyCoverChanged(app, null, -1);
														PlaybackService.reloadSong(original.getAbsolutePath());
													}
												});
											}
										});
									}
									if (cb != null) cb.onDone(success, message);
								}
							});
						}
					});
				} catch (final Throwable t) {
					if (work != null) {
						//noinspection ResultOfMethodCallIgnored
						work.delete();
					}
					MAIN.post(new Runnable() {
						@Override
						public void run() {
							if (cb != null) {
								cb.onDone(false, t.getMessage() == null ? t.toString() : t.getMessage());
							}
						}
					});
				}
			}
		});
	}
}
