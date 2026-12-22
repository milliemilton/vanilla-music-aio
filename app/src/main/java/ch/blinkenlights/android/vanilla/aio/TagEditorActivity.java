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
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.jaudiotagger.tag.FieldKey;

import java.io.File;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ch.blinkenlights.android.vanilla.R;
import ch.blinkenlights.android.vanilla.ThemeHelper;

/**
 * In-app tag editor (merged from the vanilla-music-tag-editor plugin).
 * Edits title/artist/album/... and lyrics; artwork editing lives in CoverPickerActivity.
 */
public class TagEditorActivity extends Activity {

	private EditText mTitle, mArtist, mAlbum, mAlbumArtist, mGenre, mYear, mTrack, mDisc, mComposer, mComment, mLyrics;
	private TextView mFormat;
	private Button mSave;
	private File mFile;
	private AioStorage.Writer mWriter;
	private boolean mUpgradeId3v22 = false;
	private boolean mBusy = false;

	private final ExecutorService mExec = Executors.newSingleThreadExecutor();
	private final Handler mMain = new Handler(Looper.getMainLooper());

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		ThemeHelper.setTheme(this, R.style.BackActionBar);
		super.onCreate(savedInstanceState);
		setTitle(R.string.aio_tag_title);
		setContentView(R.layout.aio_tag_editor_activity);

		mWriter = new AioStorage.Writer(this);
		mFormat = findViewById(R.id.aio_tag_format);
		mTitle = findViewById(R.id.aio_tag_title);
		mArtist = findViewById(R.id.aio_tag_artist);
		mAlbum = findViewById(R.id.aio_tag_album);
		mAlbumArtist = findViewById(R.id.aio_tag_album_artist);
		mGenre = findViewById(R.id.aio_tag_genre);
		mYear = findViewById(R.id.aio_tag_year);
		mTrack = findViewById(R.id.aio_tag_track);
		mDisc = findViewById(R.id.aio_tag_disc);
		mComposer = findViewById(R.id.aio_tag_composer);
		mComment = findViewById(R.id.aio_tag_comment);
		mLyrics = findViewById(R.id.aio_tag_lyrics);
		mSave = findViewById(R.id.aio_tag_save);
		Button cancel = findViewById(R.id.aio_tag_cancel);
		Button changeCover = findViewById(R.id.aio_tag_change_cover);

		cancel.setOnClickListener(v -> finish());
		mSave.setOnClickListener(v -> save());
		changeCover.setOnClickListener(v -> {
			if (mFile == null) return;
			Intent i = new Intent(this, CoverPickerActivity.class);
			i.putExtra(AioTools.EXTRA_PATH, mFile.getAbsolutePath());
			i.putExtra(AioTools.EXTRA_TITLE, text(mTitle));
			i.putExtra(AioTools.EXTRA_ARTIST, text(mArtist));
			i.putExtra(AioTools.EXTRA_ALBUM, text(mAlbum));
			startActivity(i);
		});

		String path = getIntent().getStringExtra(AioTools.EXTRA_PATH);
		if (path == null || path.isEmpty()) {
			Toast.makeText(this, R.string.aio_no_song, Toast.LENGTH_SHORT).show();
			finish();
			return;
		}
		mFile = new File(path);
		if (!mFile.exists()) {
			Toast.makeText(this, R.string.aio_file_missing, Toast.LENGTH_SHORT).show();
			finish();
			return;
		}

		mFormat.setText(R.string.aio_tag_loading);
		mSave.setEnabled(false);
		final String extraTitle = getIntent().getStringExtra(AioTools.EXTRA_TITLE);
		final String extraArtist = getIntent().getStringExtra(AioTools.EXTRA_ARTIST);
		final String extraAlbum = getIntent().getStringExtra(AioTools.EXTRA_ALBUM);

		mExec.execute(() -> {
			final TagIO.Snapshot snapshot = TagIO.read(mFile);
			mMain.post(() -> applySnapshot(snapshot, extraTitle, extraArtist, extraAlbum));
		});
	}

	private static String text(EditText e) {
		return e.getText() == null ? "" : e.getText().toString();
	}

	private void applySnapshot(TagIO.Snapshot s, String extraTitle, String extraArtist, String extraAlbum) {
		if (isFinishing()) return;
		if (!s.ok) {
			Toast.makeText(this, getString(R.string.aio_save_failed, s.error), Toast.LENGTH_LONG).show();
			finish();
			return;
		}
		mFormat.setText(getString(R.string.aio_tag_format, s.format == null || s.format.isEmpty() ? "—" : s.format));
		mTitle.setText(s.values.get(FieldKey.TITLE));
		mArtist.setText(s.values.get(FieldKey.ARTIST));
		mAlbum.setText(s.values.get(FieldKey.ALBUM));
		mAlbumArtist.setText(s.values.get(FieldKey.ALBUM_ARTIST));
		mGenre.setText(s.values.get(FieldKey.GENRE));
		mYear.setText(s.values.get(FieldKey.YEAR));
		mTrack.setText(s.values.get(FieldKey.TRACK));
		mDisc.setText(s.values.get(FieldKey.DISC_NO));
		mComposer.setText(s.values.get(FieldKey.COMPOSER));
		mComment.setText(s.values.get(FieldKey.COMMENT));
		mLyrics.setText(s.values.get(FieldKey.LYRICS));

		// fill empty fields with the song info we were launched with
		if (text(mTitle).isEmpty()) mTitle.setText(AioHttp.safeName(extraTitle));
		if (text(mArtist).isEmpty()) mArtist.setText(AioHttp.safeName(extraArtist));
		if (text(mAlbum).isEmpty()) mAlbum.setText(AioHttp.safeName(extraAlbum));

		mSave.setEnabled(true);
		if (s.id3v22) {
			new AlertDialog.Builder(this)
					.setTitle(R.string.aio_tag_upgrade_title)
					.setMessage(R.string.aio_tag_upgrade_message)
					.setPositiveButton(R.string.aio_tag_upgrade_ok, new DialogInterface.OnClickListener() {
						@Override
						public void onClick(DialogInterface dialog, int which) {
							mUpgradeId3v22 = true;
						}
					})
					.setNegativeButton(R.string.aio_tag_upgrade_no, null)
					.show();
		}
	}

	private void save() {
		if (mBusy || mFile == null) return;
		mBusy = true;
		mSave.setEnabled(false);
		final Map<FieldKey, String> fields = new EnumMap<>(FieldKey.class);
		fields.put(FieldKey.TITLE, text(mTitle));
		fields.put(FieldKey.ARTIST, text(mArtist));
		fields.put(FieldKey.ALBUM, text(mAlbum));
		fields.put(FieldKey.ALBUM_ARTIST, text(mAlbumArtist));
		fields.put(FieldKey.GENRE, text(mGenre));
		fields.put(FieldKey.YEAR, text(mYear));
		fields.put(FieldKey.TRACK, text(mTrack));
		fields.put(FieldKey.DISC_NO, text(mDisc));
		fields.put(FieldKey.COMPOSER, text(mComposer));
		fields.put(FieldKey.COMMENT, text(mComment));
		fields.put(FieldKey.LYRICS, text(mLyrics));

		TagWriteTask.write(this, mWriter, mFile, fields, mUpgradeId3v22, null, new TagWriteTask.Callback() {
			@Override
			public void onDone(boolean success, String message) {
				mBusy = false;
				if (isFinishing()) return;
				if (success) {
					Toast.makeText(TagEditorActivity.this, R.string.aio_tag_saved, Toast.LENGTH_SHORT).show();
					finish();
				} else {
					mSave.setEnabled(true);
					Toast.makeText(TagEditorActivity.this,
							getString(R.string.aio_save_failed, message == null ? "" : message), Toast.LENGTH_LONG).show();
				}
			}
		});
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		if (item.getItemId() == android.R.id.home) {
			finish();
			return true;
		}
		return super.onOptionsItemSelected(item);
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		if (mWriter != null && mWriter.onActivityResult(requestCode, resultCode, data)) {
			return;
		}
		super.onActivityResult(requestCode, resultCode, data);
	}

	@Override
	protected void onDestroy() {
		super.onDestroy();
		mExec.shutdown();
	}
}
