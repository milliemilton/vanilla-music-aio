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
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.util.Collections;
import java.util.Locale;

import ch.blinkenlights.android.vanilla.R;

/**
 * Writes edited media files and sidecar files on Android 8 - 15.
 *
 * Strategy (in order):
 *  - Android 11+: ask MediaStore for a one-tap write consent for existing audio files.
 *  - Direct file write (works on Android <= 10 / legacy storage or app-owned files).
 *  - MediaStore image insert for new cover images (folder.jpg) - no prompt needed.
 *  - SAF folder ("tree") access as fallback for SD cards and sidecar files (.lrc).
 */
public final class AioStorage {

	private static final String TAG = "VanillaAIO";
	public static final String PREF_TREE_URI = "aio_tree_uri";
	public static final int REQ_MEDIASTORE = 4201;
	public static final int REQ_TREE = 4202;

	private AioStorage() {}

	public interface Callback {
		void onWriteResult(boolean success, File target, String message);
	}

	private static final class Pending {
		File target;
		File source;
		byte[] data;
		Callback cb;
	}

	private static long length(Pending p) {
		if (p.source != null) return p.source.length();
		return p.data == null ? 0 : p.data.length;
	}

	private static void writeAll(Pending p, OutputStream os) throws IOException {
		if (p.source != null) {
			try (InputStream in = new FileInputStream(p.source)) {
				copy(in, os);
			}
		} else if (p.data != null) {
			os.write(p.data);
		}
		os.flush();
	}

	public static void copy(InputStream in, OutputStream os) throws IOException {
		byte[] buf = new byte[16384];
		int n;
		while ((n = in.read(buf)) != -1) {
			os.write(buf, 0, n);
		}
	}

	/** Sequential writer bound to one activity; forward onActivityResult() to it. */
	public static final class Writer {
		private final Activity mActivity;
		private final SharedPreferences mPrefs;
		private Pending mPending;

		public Writer(Activity activity) {
			mActivity = activity;
			mPrefs = AioPrefs.prefs(activity);
		}

		public void writeFile(File target, File source, Callback cb) {
			Pending p = new Pending();
			p.target = target;
			p.source = source;
			p.cb = cb;
			mPending = p;
			start(p);
		}

		public void writeBytes(File target, byte[] data, Callback cb) {
			Pending p = new Pending();
			p.target = target;
			p.data = data;
			p.cb = cb;
			mPending = p;
			start(p);
		}

		private void start(Pending p) {
			// 1) Android 11+: MediaStore write consent for existing audio files
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && p.target.exists() && isAudioFile(p.target)) {
				Uri uri = mediaStoreUri(mActivity, p.target);
				if (uri != null) {
					try {
						PendingIntent pi = MediaStore.createWriteRequest(mActivity.getContentResolver(), Collections.singletonList(uri));
						mActivity.startIntentSenderForResult(pi.getIntentSender(), REQ_MEDIASTORE, null, 0, 0, 0);
						return;
					} catch (Throwable t) {
						Log.w(TAG, "MediaStore write request unavailable, trying direct write", t);
					}
				}
			}
			// 2) direct write
			if (directWrite(p)) {
				finish(p, true, null);
				return;
			}
			// 3) MediaStore image insert for fresh cover images
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !p.target.exists() && isImageFile(p.target)) {
				if (insertImage(p)) {
					finish(p, true, null);
					return;
				}
			}
			// 4) persisted SAF tree
			if (tryWriteViaTree(p)) {
				finish(p, true, null);
				return;
			}
			// 5) ask the user for folder access
			requestTree(p);
		}

		private void requestTree(Pending p) {
			Toast.makeText(mActivity,
					mActivity.getString(R.string.aio_pick_folder, p.target.getParentFile() == null ? "" : p.target.getParentFile().getName()),
					Toast.LENGTH_LONG).show();
			Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
			i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
			try {
				mActivity.startActivityForResult(i, REQ_TREE);
			} catch (Throwable t) {
				finish(p, false, mActivity.getString(R.string.aio_no_file_picker));
			}
		}

		public boolean onActivityResult(int requestCode, int resultCode, Intent data) {
			if (requestCode == REQ_MEDIASTORE) {
				Pending p = mPending;
				if (p == null) return true;
				if (resultCode == Activity.RESULT_OK) {
					Uri uri = mediaStoreUri(mActivity, p.target);
					boolean ok = uri != null && writeToUri(mActivity.getContentResolver(), uri, p);
					finish(p, ok, ok ? null : mActivity.getString(R.string.aio_write_failed));
				} else {
					finish(p, false, mActivity.getString(R.string.aio_write_denied));
				}
				return true;
			}
			if (requestCode == REQ_TREE) {
				Pending p = mPending;
				if (p == null) return true;
				if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
					Uri tree = data.getData();
					try {
						mActivity.getContentResolver().takePersistableUriPermission(tree,
								Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
					} catch (Throwable ignored) {
					}
					mPrefs.edit().putString(PREF_TREE_URI, tree.toString()).apply();
					boolean ok = tryWriteViaTree(p);
					if (ok) {
						finish(p, true, null);
					} else {
						finish(p, false, mActivity.getString(R.string.aio_folder_mismatch, p.target.getName()));
					}
				} else {
					finish(p, false, mActivity.getString(R.string.aio_folder_denied));
				}
				return true;
			}
			return false;
		}

		private void finish(Pending p, boolean ok, String msg) {
			if (mPending == p) mPending = null;
			if (ok) {
				scan(mActivity, p.target);
			}
			if (p.cb != null) {
				p.cb.onWriteResult(ok, p.target, msg);
			}
		}

		private boolean insertImage(Pending p) {
			String rel = relativePrimaryPath(p.target);
			if (rel == null) return false;
			ContentResolver cr = mActivity.getContentResolver();
			try {
				ContentValues v = new ContentValues();
				v.put(MediaStore.MediaColumns.DISPLAY_NAME, p.target.getName());
				v.put(MediaStore.MediaColumns.MIME_TYPE, p.target.getName().toLowerCase(Locale.US).endsWith(".png") ? "image/png" : "image/jpeg");
				v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
				v.put(MediaStore.MediaColumns.IS_PENDING, 1);
				Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
				if (uri == null) return false;
				try (OutputStream os = cr.openOutputStream(uri)) {
					if (os == null) throw new IOException("openOutputStream returned null");
					writeAll(p, os);
				}
				ContentValues done = new ContentValues();
				done.put(MediaStore.MediaColumns.IS_PENDING, 0);
				cr.update(uri, done, null, null);
				return true;
			} catch (Throwable t) {
				Log.w(TAG, "MediaStore image insert failed", t);
				return false;
			}
		}

		private boolean tryWriteViaTree(Pending p) {
			String tree = mPrefs.getString(PREF_TREE_URI, null);
			if (tree == null) return false;
			try {
				Uri treeUri = Uri.parse(tree);
				DocumentFile doc = resolveDocument(mActivity, treeUri, p.target);
				if (doc == null) return false;
				return writeToUri(mActivity.getContentResolver(), doc.getUri(), p);
			} catch (Throwable t) {
				Log.w(TAG, "SAF tree write failed", t);
				return false;
			}
		}
	}

	private static boolean directWrite(Pending p) {
		File target = p.target;
		File parent = target.getParentFile();
		if (parent == null) return false;
		if (!parent.exists() && !parent.mkdirs()) return false;
		File tmp = new File(parent, "." + target.getName() + ".aio-tmp");
		try {
			try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
				writeAll(p, fos);
			}
			if (target.exists()) {
				if (!tmp.renameTo(target)) {
					File bak = File.createTempFile("aio-bak", null);
					try (InputStream in = new FileInputStream(target); OutputStream os = new FileOutputStream(bak)) {
						copy(in, os);
					}
					try (FileOutputStream fos = new FileOutputStream(target, false)) {
						writeAll(p, fos);
						fos.getFD().sync();
					} catch (IOException e) {
						try (InputStream in = new FileInputStream(bak); OutputStream os = new FileOutputStream(target)) {
							copy(in, os);
						}
						bak.delete(); // only reached if the restore worked
						throw e;
					}
					bak.delete();
					//noinspection ResultOfMethodCallIgnored
					tmp.delete();
				}
			} else if (!tmp.renameTo(target)) {
				//noinspection ResultOfMethodCallIgnored
				tmp.delete();
				return false;
			}
			long expected = length(p);
			return target.exists() && target.length() == expected;
		} catch (Throwable t) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			return false;
		}
	}

	/** Overwrites uri, restoring the previous content if the write fails. */
	private static boolean writeToUri(ContentResolver cr, Uri uri, Pending p) {
		File bak;
		try {
			bak = File.createTempFile("aio-bak", null);
			try (InputStream in = cr.openInputStream(uri); OutputStream os = new FileOutputStream(bak)) {
				copy(in, os);
			}
		} catch (Throwable t) {
			Log.w(TAG, "No backup possible, not overwriting " + uri, t);
			return false;
		}
		boolean ok = rawWrite(cr, uri, p);
		if (ok) {
			try (InputStream in = cr.openInputStream(uri)) {
				byte[] buf = new byte[16384];
				long total = 0;
				int n;
				while ((n = in.read(buf)) != -1) total += n;
				ok = total == length(p);
			} catch (Throwable t) {
				ok = false;
			}
		}
		if (!ok) {
			Pending restore = new Pending();
			restore.source = bak;
			// keep the backup on disk if restoring fails too
			if (!rawWrite(cr, uri, restore)) return false;
		}
		bak.delete();
		return ok;
	}

	private static boolean rawWrite(ContentResolver cr, Uri uri, Pending p) {
		try {
			OutputStream os = null;
			try {
				os = cr.openOutputStream(uri, "wt");
			} catch (Throwable ignored) {
				os = null;
			}
			if (os != null) {
				try {
					writeAll(p, os);
				} finally {
					os.close();
				}
				return true;
			}
			// Fallback: raw file descriptor, truncate before writing
			try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "rw")) {
				if (pfd == null) return false;
				try (FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor())) {
					FileChannel ch = fos.getChannel();
					ch.truncate(0);
					ch.position(0);
					writeAll(p, fos);
				}
				return true;
			}
		} catch (Throwable t) {
			Log.w(TAG, "Could not write to " + uri, t);
			return false;
		}
	}

	public static Uri mediaStoreUri(Context ctx, File file) {
		ContentResolver cr = ctx.getContentResolver();
		Cursor c = null;
		try {
			c = cr.query(MediaStore.Files.getContentUri("external"),
					new String[]{MediaStore.Files.FileColumns._ID},
					MediaStore.Files.FileColumns.DATA + "=?",
					new String[]{file.getAbsolutePath()}, null);
			if (c != null && c.moveToFirst()) {
				return ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), c.getLong(0));
			}
		} catch (Throwable ignored) {
		} finally {
			if (c != null) c.close();
		}
		return null;
	}

	private static boolean isAudioFile(File f) {
		String n = f.getName().toLowerCase(Locale.US);
		return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".aac") || n.endsWith(".mp4")
				|| n.endsWith(".flac") || n.endsWith(".ogg") || n.endsWith(".oga") || n.endsWith(".opus") || n.endsWith(".wav");
	}

	private static boolean isImageFile(File f) {
		String n = f.getName().toLowerCase(Locale.US);
		return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png");
	}

	private static String relativePrimaryPath(File f) {
		try {
			String base = Environment.getExternalStorageDirectory().getAbsolutePath();
			String p = f.getAbsolutePath();
			if (!p.startsWith(base + "/")) return null;
			String rel = p.substring(base.length() + 1);
			int slash = rel.lastIndexOf('/');
			if (slash < 0) return null;
			return rel.substring(0, slash + 1);
		} catch (Throwable t) {
			return null;
		}
	}

	/**
	 * Resolves a file inside a persisted SAF tree. Creates the document if it is
	 * missing. Returns null when the file is not below the granted tree.
	 */
	private static DocumentFile resolveDocument(Context ctx, Uri treeUri, File file) {
		DocumentFile root = DocumentFile.fromTreeUri(ctx, treeUri);
		if (root == null) return null;
		String[] rel;
		try {
			rel = relativeSegments(treeUri, file);
		} catch (Throwable t) {
			return null;
		}
		if (rel == null) return null;
		DocumentFile cur = root;
		for (int i = 0; i < rel.length; i++) {
			boolean last = (i == rel.length - 1);
			DocumentFile next = cur.findFile(rel[i]);
			if (next == null) {
				if (!last) return null;
				try {
					next = cur.createFile(mimeFor(rel[i]), rel[i]);
				} catch (Throwable t) {
					return null;
				}
				if (next == null) return null;
				return next;
			}
			cur = next;
		}
		return cur;
	}

	private static String[] relativeSegments(Uri treeUri, File file) {
		String docId = DocumentsContract.getTreeDocumentId(treeUri);
		int colon = docId.indexOf(':');
		String volume = colon >= 0 ? docId.substring(0, colon) : docId;
		String sub = colon >= 0 ? docId.substring(colon + 1) : "";
		String base;
		if ("primary".equalsIgnoreCase(volume)) {
			base = Environment.getExternalStorageDirectory().getAbsolutePath();
		} else if (volume.matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) {
			base = "/storage/" + volume;
		} else {
			base = "/storage/" + volume;
		}
		String prefix = base + (sub.isEmpty() ? "" : "/" + sub);
		String path = file.getAbsolutePath();
		try {
			path = file.getCanonicalPath();
		} catch (IOException ignored) {
		}
		if (!path.equals(prefix) && !path.startsWith(prefix + "/")) return null;
		String rest = path.substring(prefix.length());
		if (rest.startsWith("/")) rest = rest.substring(1);
		if (rest.isEmpty()) return new String[0];
		return rest.split("/");
	}

	private static String mimeFor(String name) {
		String n = name.toLowerCase(Locale.US);
		if (n.endsWith(".mp3")) return "audio/mpeg";
		if (n.endsWith(".m4a") || n.endsWith(".mp4")) return "audio/mp4";
		if (n.endsWith(".flac")) return "audio/flac";
		if (n.endsWith(".ogg")) return "audio/ogg";
		if (n.endsWith(".opus")) return "audio/opus";
		if (n.endsWith(".wav")) return "audio/wav";
		if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
		if (n.endsWith(".png")) return "image/png";
		if (n.endsWith(".lrc") || n.endsWith(".txt")) return "text/plain";
		return "application/octet-stream";
	}

	public static void scan(Context ctx, File f) {
		try {
			MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, null, null);
		} catch (Throwable ignored) {
		}
	}
}
