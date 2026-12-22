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
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.jaudiotagger.tag.FieldKey;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ch.blinkenlights.android.vanilla.R;
import ch.blinkenlights.android.vanilla.ThemeHelper;

/**
 * Metadata fetch (merged from the vanilla-music-metadata-fetch plugin):
 * AcoustID fingerprint lookup with MusicBrainz text-search fallback, editable
 * results and optional cover write.
 */
public class MetadataFetchActivity extends Activity {

	private LinearLayout mLoading;
	private TextView mLoadingText;
	private LinearLayout mListPanel;
	private TextView mHeader, mFooter;
	private ListView mListView;
	private ScrollView mDetailPanel;
	private ImageView mCover;
	private TextView mDetailStatus;
	private LinearLayout mActions;
	private Button mSaveTags, mSaveTagsCover;
	private EditText mTitle, mArtist, mAlbum, mAlbumArtist, mYear, mGenre, mTrack;

	private final List<MetadataClient.Candidate> mItems = new ArrayList<>();
	private ResultAdapter mAdapter;
	private MetadataClient.Candidate mSelected;
	private boolean mDetailMode = false;
	private boolean mBusy = false;
	private byte[] mCoverBytes;

	private File mAudioFile;
	private String mInTitle, mInArtist, mInAlbum;
	private AioStorage.Writer mWriter;

	private final ExecutorService mExec = Executors.newSingleThreadExecutor();
	private final Handler mMain = new Handler(Looper.getMainLooper());

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		ThemeHelper.setTheme(this, R.style.BackActionBar);
		super.onCreate(savedInstanceState);
		setTitle(R.string.aio_meta_title);
		setContentView(R.layout.aio_metadata_activity);

		mWriter = new AioStorage.Writer(this);
		mLoading = findViewById(R.id.aio_meta_loading);
		mLoadingText = findViewById(R.id.aio_meta_loading_text);
		mListPanel = findViewById(R.id.aio_meta_list_panel);
		mHeader = findViewById(R.id.aio_meta_header);
		mFooter = findViewById(R.id.aio_meta_footer);
		mListView = findViewById(R.id.aio_meta_results);
		mDetailPanel = findViewById(R.id.aio_meta_detail_panel);
		mCover = findViewById(R.id.aio_meta_cover);
		mDetailStatus = findViewById(R.id.aio_meta_detail_status);
		mActions = findViewById(R.id.aio_meta_actions);
		mSaveTags = findViewById(R.id.aio_meta_save_tags);
		mSaveTagsCover = findViewById(R.id.aio_meta_save_tags_cover);
		mTitle = findViewById(R.id.aio_meta_title);
		mArtist = findViewById(R.id.aio_meta_artist);
		mAlbum = findViewById(R.id.aio_meta_album);
		mAlbumArtist = findViewById(R.id.aio_meta_album_artist);
		mYear = findViewById(R.id.aio_meta_year);
		mGenre = findViewById(R.id.aio_meta_genre);
		mTrack = findViewById(R.id.aio_meta_track);

		Intent intent = getIntent();
		String path = intent.getStringExtra(AioTools.EXTRA_PATH);
		mInTitle = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_TITLE));
		mInArtist = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_ARTIST));
		mInAlbum = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_ALBUM));
		if (path == null || path.isEmpty()) {
			Toast.makeText(this, R.string.aio_no_song, Toast.LENGTH_SHORT).show();
			finish();
			return;
		}
		mAudioFile = new File(path);
		if (!mAudioFile.exists()) {
			Toast.makeText(this, R.string.aio_file_missing, Toast.LENGTH_SHORT).show();
			finish();
			return;
		}

		mAdapter = new ResultAdapter();
		mListView.setAdapter(mAdapter);
		mListView.setOnItemClickListener((parent, view, position, id) -> {
			if (position >= 0 && position < mItems.size()) {
				selectCandidate(mItems.get(position));
			}
		});
		mSaveTags.setOnClickListener(v -> saveSelected(false));
		mSaveTagsCover.setOnClickListener(v -> saveSelected(true));

		startSearch();
	}

	private void startSearch() {
		showLoading(R.string.aio_meta_analyzing);
		mExec.execute(() -> {
			final List<MetadataClient.Candidate> found = MetadataClient.search(
					getApplicationContext(), mAudioFile, mInTitle, mInArtist, mInAlbum,
					stage -> mMain.post(() -> {
						if (isFinishing()) return;
						mLoadingText.setText(stage == MetadataClient.STAGE_FINGERPRINT
								? R.string.aio_meta_analyzing : R.string.aio_meta_searching);
					}));
			mMain.post(() -> {
				if (isFinishing()) return;
				mItems.clear();
				mItems.addAll(found);
				mAdapter.notifyDataSetChanged();
				if (found.isEmpty()) {
					mLoading.setVisibility(View.VISIBLE);
					mListPanel.setVisibility(View.GONE);
					mLoadingText.setText(R.string.aio_meta_no_results);
					return;
				}
				mLoading.setVisibility(View.GONE);
				mListPanel.setVisibility(View.VISIBLE);
				mHeader.setText(getString(R.string.aio_meta_select, mAudioFile.getName()));
				mFooter.setText(getString(R.string.aio_meta_results_count, found.size()));
			});
		});
	}

	private void showLoading(int textRes) {
		mLoading.setVisibility(View.VISIBLE);
		mLoadingText.setText(textRes);
		mListPanel.setVisibility(View.GONE);
		mDetailPanel.setVisibility(View.GONE);
		mActions.setVisibility(View.GONE);
	}

	private void selectCandidate(final MetadataClient.Candidate c) {
		mSelected = c;
		mDetailMode = true;
		mCoverBytes = null;
		mListPanel.setVisibility(View.GONE);
		mDetailPanel.setVisibility(View.VISIBLE);
		mActions.setVisibility(View.VISIBLE);
		mCover.setVisibility(View.GONE);
		mDetailStatus.setVisibility(View.VISIBLE);
		mDetailStatus.setText(R.string.aio_meta_loading_details);
		fillFields(c);
		mSaveTags.setEnabled(true);
		mSaveTagsCover.setEnabled(true);

		mExec.execute(() -> {
			if ("musicbrainz".equals(c.source)) {
				MetadataClient.fillDetails(c);
			}
			final byte[] cover = c.cover != null ? c.cover : MetadataClient.fetchCover(c);
			c.cover = cover;
			mMain.post(() -> {
				if (isFinishing() || mSelected != c) return;
				fillFields(c);
				mDetailStatus.setVisibility(View.GONE);
				if (cover != null && cover.length > 0) {
					mCoverBytes = cover;
					mCover.setImageBitmap(LocalLyrics.decodeThumb(cover, 320));
					mCover.setVisibility(View.VISIBLE);
					mSaveTagsCover.setEnabled(true);
				} else {
					mSaveTagsCover.setEnabled(false);
				}
			});
		});
	}

	private void fillFields(MetadataClient.Candidate c) {
		mTitle.setText(c.title);
		mArtist.setText(c.artist);
		mAlbum.setText(c.album);
		mAlbumArtist.setText(c.albumArtist);
		mYear.setText(c.year);
		mGenre.setText(c.genre);
		mTrack.setText(c.track);
	}

	private static String txt(EditText e) {
		return e.getText() == null ? "" : e.getText().toString();
	}

	private void saveSelected(boolean withCover) {
		if (mBusy || mSelected == null) return;
		mBusy = true;
		mSaveTags.setEnabled(false);
		mSaveTagsCover.setEnabled(false);
		final Map<FieldKey, String> fields = new EnumMap<>(FieldKey.class);
		fields.put(FieldKey.TITLE, txt(mTitle));
		fields.put(FieldKey.ARTIST, txt(mArtist));
		fields.put(FieldKey.ALBUM, txt(mAlbum));
		fields.put(FieldKey.ALBUM_ARTIST, txt(mAlbumArtist));
		fields.put(FieldKey.YEAR, txt(mYear));
		fields.put(FieldKey.GENRE, txt(mGenre));
		fields.put(FieldKey.TRACK, txt(mTrack));

		final boolean wantCover = withCover && mCoverBytes != null && mCoverBytes.length > 0;
		TagWriteTask.write(this, mWriter, mAudioFile, fields, false, wantCover ? mCoverBytes : null,
				new TagWriteTask.Callback() {
					@Override
					public void onDone(boolean success, String message) {
						mBusy = false;
						if (isFinishing()) return;
						mSaveTags.setEnabled(true);
						if (success) {
							Toast.makeText(MetadataFetchActivity.this,
									wantCover ? R.string.aio_meta_saved_cover : R.string.aio_meta_saved,
									Toast.LENGTH_SHORT).show();
							finish();
						} else {
							mSaveTagsCover.setEnabled(mCoverBytes != null);
							Toast.makeText(MetadataFetchActivity.this,
									getString(R.string.aio_save_failed, message == null ? "" : message),
									Toast.LENGTH_LONG).show();
						}
					}
				});
	}

	@Override
	public void onBackPressed() {
		if (mDetailMode) {
			mDetailMode = false;
			mDetailPanel.setVisibility(View.GONE);
			mActions.setVisibility(View.GONE);
			if (!mItems.isEmpty()) {
				mListPanel.setVisibility(View.VISIBLE);
			} else {
				super.onBackPressed();
			}
			return;
		}
		super.onBackPressed();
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

	private static final class Holder {
		TextView title;
		TextView sub;
		TextView pill;
	}

	private final class ResultAdapter extends BaseAdapter {
		@Override
		public int getCount() {
			return mItems.size();
		}

		@Override
		public Object getItem(int position) {
			return mItems.get(position);
		}

		@Override
		public long getItemId(int position) {
			return position;
		}

		@Override
		public View getView(int position, View convertView, ViewGroup parent) {
			Holder h;
			if (convertView == null) {
				convertView = LayoutInflater.from(MetadataFetchActivity.this).inflate(R.layout.aio_lyrics_result_row, parent, false);
				h = new Holder();
				h.title = convertView.findViewById(R.id.aio_row_title);
				h.sub = convertView.findViewById(R.id.aio_row_sub);
				h.pill = convertView.findViewById(R.id.aio_row_pill);
				convertView.setTag(h);
			} else {
				h = (Holder) convertView.getTag();
			}
			MetadataClient.Candidate c = mItems.get(position);
			h.title.setText(c.title);
			StringBuilder sub = new StringBuilder();
			if (!c.artist.isEmpty()) sub.append(c.artist);
			if (!c.album.isEmpty()) {
				if (sub.length() > 0) sub.append(" — ");
				sub.append(c.album);
			}
			if (!c.year.isEmpty()) sub.append(" (").append(c.year).append(")");
			h.sub.setText(sub.toString());

			boolean acoustid = "acoustid".equals(c.source);
			h.pill.setText(acoustid ? R.string.aio_meta_source_acoustid : R.string.aio_meta_source_musicbrainz);
			GradientDrawable bg = new GradientDrawable();
			bg.setShape(GradientDrawable.RECTANGLE);
			bg.setCornerRadius(AioPrefs.dp(MetadataFetchActivity.this, 20));
			bg.setColor(acoustid ? AioPrefs.ACCENT : AioPrefs.NEUTRAL);
			h.pill.setBackground(bg);
			return convertView;
		}
	}
}
