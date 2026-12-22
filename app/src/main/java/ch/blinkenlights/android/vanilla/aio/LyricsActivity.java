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
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.jaudiotagger.tag.FieldKey;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ch.blinkenlights.android.vanilla.PlaybackService;
import ch.blinkenlights.android.vanilla.R;
import ch.blinkenlights.android.vanilla.Song;
import ch.blinkenlights.android.vanilla.ThemeHelper;

/**
 * Lyrics search (LRCLIB) + synced/plain lyrics viewer (merged from the
 * vanilla-music-lyrics-search plugin, now with synced scrolling lyrics).
 */
public class LyricsActivity extends Activity {

	private static final int MENU_SEARCH_ONLINE = 1;
	private static final int SAVE_TAG = 1;
	private static final int SAVE_LRC = 2;

	private EditText mQuery;
	private Button mSearchButton;
	private ListView mResultsList;
	private TextView mFooter;
	private View mSearchPanel;
	private View mLyricsPanel;
	private View mActions;
	private Button mSaveTag, mSaveLrc, mSaveBoth;
	private TextView mSource;
	private ScrollView mScroll;
	private LinearLayout mLines;
	private SyncedLyricsController mController;

	private final List<LyricsClient.Result> mData = new ArrayList<>();
	private ResultAdapter mAdapter;
	private LyricsClient.Result mSelected;
	private LrcParser.Document mCurrentDoc;
	private boolean mShowingLyrics = false;
	private boolean mFromOnline = false;

	private String mPath;
	private String mTitle;
	private String mArtist;
	private String mAlbum;
	private long mDurationMs;
	private File mAudioFile;
	private AioStorage.Writer mWriter;

	private int mPendingSaveMask = 0;
	private boolean mSavedTag = false;
	private boolean mSavedLrc = false;
	private String mSavedLrcName = "";

	private final ExecutorService mExec = Executors.newSingleThreadExecutor();
	private final Handler mMain = new Handler(Looper.getMainLooper());
	private boolean mTickerRunning = false;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		ThemeHelper.setTheme(this, R.style.BackActionBar);
		super.onCreate(savedInstanceState);
		setTitle(R.string.aio_lyrics_title);
		setContentView(R.layout.aio_lyrics_activity);

		mWriter = new AioStorage.Writer(this);

		mSearchPanel = findViewById(R.id.aio_search_panel);
		mLyricsPanel = findViewById(R.id.aio_lyrics_panel);
		mQuery = findViewById(R.id.aio_search_query);
		mSearchButton = findViewById(R.id.aio_search_button);
		mResultsList = findViewById(R.id.aio_results_list);
		mFooter = findViewById(R.id.aio_results_footer);
		mActions = findViewById(R.id.aio_lyrics_actions);
		mSaveTag = findViewById(R.id.aio_save_tag);
		mSaveLrc = findViewById(R.id.aio_save_lrc);
		mSaveBoth = findViewById(R.id.aio_save_both);
		mSource = findViewById(R.id.aio_lyrics_source);
		mScroll = findViewById(R.id.aio_lyrics_scroll);
		mLines = findViewById(R.id.aio_lyrics_lines);

		mController = new SyncedLyricsController(mScroll, mLines);
		mController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));

		Intent intent = getIntent();
		mPath = intent.getStringExtra(AioTools.EXTRA_PATH);
		mTitle = intent.getStringExtra(AioTools.EXTRA_TITLE);
		mArtist = intent.getStringExtra(AioTools.EXTRA_ARTIST);
		mAlbum = intent.getStringExtra(AioTools.EXTRA_ALBUM);
		mDurationMs = intent.getLongExtra(AioTools.EXTRA_DURATION, 0);
		if (mPath != null && !mPath.isEmpty()) {
			mAudioFile = new File(mPath);
		}

		mQuery.setText(defaultQuery());
		mQuery.setOnEditorActionListener(new TextView.OnEditorActionListener() {
			@Override
			public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
				if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
						|| (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
					runSearch(currentQuery());
					return true;
				}
				return false;
			}
		});
		mSearchButton.setOnClickListener(v -> runSearch(currentQuery()));
		mResultsList.setOnItemClickListener((parent, view, position, id) -> {
			if (position >= 0 && position < mData.size()) {
				openResult(mData.get(position));
			}
		});

		mSaveTag.setOnClickListener(v -> startSave(SAVE_TAG));
		mSaveLrc.setOnClickListener(v -> startSave(SAVE_LRC));
		mSaveBoth.setOnClickListener(v -> startSave(SAVE_TAG | SAVE_LRC));

		mAdapter = new ResultAdapter();
		mResultsList.setAdapter(mAdapter);

		if (intent.getBooleanExtra(AioTools.EXTRA_AUTO_SEARCH, false)) {
			showSearchPanel();
			runSearch(defaultQuery());
		} else {
			loadLocalOrSearch();
		}
	}

	private String defaultQuery() {
		String t = AioHttp.safeName(mTitle);
		String a = AioHttp.safeName(mArtist);
		String q = (t + " " + a).trim();
		if (q.isEmpty()) q = AioHttp.safeName(mAlbum);
		return q;
	}

	private String currentQuery() {
		String q = mQuery.getText() == null ? "" : mQuery.getText().toString().trim();
		return q.isEmpty() ? defaultQuery() : q;
	}

	private void loadLocalOrSearch() {
		if (mAudioFile == null || !mAudioFile.exists()) {
			showSearchPanel();
			runSearch(defaultQuery());
			return;
		}
		mFooter.setText(R.string.aio_np_loading);
		mExec.execute(() -> {
			final LocalLyrics.Result local = LocalLyrics.load(mAudioFile);
			mMain.post(() -> {
				if (isFinishing()) return;
				if (local != null) {
					LrcParser.Document doc = LrcParser.parse(local.text);
					if (!doc.isEmpty()) {
						mFromOnline = false;
						mSelected = null;
						mActions.setVisibility(View.GONE);
						String label = "tag".equals(local.source) ? "tag" : local.source;
						showLyrics(doc, getString(R.string.aio_lyrics_source_local, label));
						return;
					}
				}
				showSearchPanel();
				runSearch(defaultQuery());
			});
		});
	}

	private void showSearchPanel() {
		mShowingLyrics = false;
		mLyricsPanel.setVisibility(View.GONE);
		mSearchPanel.setVisibility(View.VISIBLE);
		mActions.setVisibility(View.GONE);
	}

	private void runSearch(final String query) {
		showSearchPanel();
		final String q = (query == null || query.trim().isEmpty()) ? defaultQuery() : query.trim();
		if (q.isEmpty()) {
			mFooter.setText(R.string.aio_lyrics_no_results);
			mData.clear();
			mAdapter.notifyDataSetChanged();
			return;
		}
		mFooter.setText(R.string.aio_lyrics_searching);
		mSearchButton.setEnabled(false);
		mExec.execute(() -> {
			List<LyricsClient.Result> out = new ArrayList<>();
			String error = null;
			try {
				String t = AioHttp.safeName(mTitle);
				String ar = AioHttp.safeName(mArtist);
				String al = AioHttp.safeName(mAlbum);
				int dur = (int) Math.round(mDurationMs / 1000.0);
				LyricsClient.Result exact = LyricsClient.getExact(t, ar, al, dur);
				if (exact != null) out.add(exact);
				List<LyricsClient.Result> found = LyricsClient.search(q);
				for (LyricsClient.Result r : found) {
					boolean dup = false;
					for (LyricsClient.Result e : out) {
						if (e.id == r.id && r.id != -1) {
							dup = true;
							break;
						}
					}
					if (!dup) out.add(r);
				}
			} catch (Throwable ex) {
				error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
			}
			final List<LyricsClient.Result> finalOut = out;
			final String finalError = error;
			mMain.post(() -> {
				if (isFinishing()) return;
				mSearchButton.setEnabled(true);
				mData.clear();
				mData.addAll(finalOut);
				mAdapter.notifyDataSetChanged();
				if (finalError != null) {
					mFooter.setText(getString(R.string.aio_lyrics_error, finalError));
				} else if (finalOut.isEmpty()) {
					mFooter.setText(R.string.aio_lyrics_no_results);
				} else {
					mFooter.setText(getString(R.string.aio_lyrics_results_count, finalOut.size()));
				}
			});
		});
	}

	private void openResult(LyricsClient.Result result) {
		mSelected = result;
		mFromOnline = true;
		String raw = result.preferredLyrics();
		LrcParser.Document doc = LrcParser.parse(raw);
		String kind = result.hasSynced() ? getString(R.string.aio_lyrics_synced) : getString(R.string.aio_lyrics_plain);
		String source = getString(R.string.aio_lyrics_source_online, result.trackName, result.artistName, kind);
		if (!result.hasSynced() && result.hasPlain()) {
			source = source + "\n" + getString(R.string.aio_lyrics_plain_only_note);
		}
		mActions.setVisibility(View.VISIBLE);
		mSaveTag.setEnabled(true);
		mSaveLrc.setEnabled(true);
		mSaveBoth.setEnabled(true);
		showLyrics(doc, source);
	}

	private void showLyrics(LrcParser.Document doc, String sourceText) {
		mCurrentDoc = doc;
		mShowingLyrics = true;
		mSearchPanel.setVisibility(View.GONE);
		mLyricsPanel.setVisibility(View.VISIBLE);
		mSource.setText(sourceText);
		mController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
		mController.setLyrics(doc, new SyncedLyricsController.SeekListener() {
			@Override
			public void onSeek(long timeMs) {
				seekIfCurrent(timeMs);
			}
		});
		mScroll.post(() -> mScroll.scrollTo(0, 0));
		startTicker();
	}

	private boolean isCurrentSong() {
		if (mPath == null || !PlaybackService.hasInstance()) return false;
		try {
			Song cur = PlaybackService.get(this).getSong(0);
			return cur != null && cur.path != null && cur.path.equals(mPath);
		} catch (Throwable t) {
			return false;
		}
	}

	private void seekIfCurrent(long timeMs) {
		if (!isCurrentSong()) {
			Toast.makeText(this, R.string.aio_lyrics_not_playing, Toast.LENGTH_SHORT).show();
			return;
		}
		try {
			PlaybackService.get(this).seekToPosition((int) timeMs);
			mController.updatePosition(timeMs);
		} catch (Throwable t) {
			Toast.makeText(this, R.string.aio_lyrics_not_playing, Toast.LENGTH_SHORT).show();
		}
	}

	private final Runnable mTicker = new Runnable() {
		@Override
		public void run() {
			if (!mTickerRunning) return;
			if (mShowingLyrics && mCurrentDoc != null && mCurrentDoc.synced && isCurrentSong()) {
				try {
					mController.updatePosition(PlaybackService.get(LyricsActivity.this).getPosition());
				} catch (Throwable ignored) {
				}
			}
			mMain.postDelayed(this, 250);
		}
	};

	private void startTicker() {
		if (mTickerRunning) return;
		mTickerRunning = true;
		mMain.post(mTicker);
	}

	private void stopTicker() {
		mTickerRunning = false;
		mMain.removeCallbacks(mTicker);
	}

	private void startSave(int mask) {
		if (mSelected == null || mAudioFile == null) return;
		String text = mSelected.preferredLyrics();
		if (text == null || text.trim().isEmpty()) {
			Toast.makeText(this, R.string.aio_lyrics_no_results, Toast.LENGTH_SHORT).show();
			return;
		}
		mPendingSaveMask = mask;
		mSavedTag = false;
		mSavedLrc = false;
		mSavedLrcName = "";
		mSaveTag.setEnabled(false);
		mSaveLrc.setEnabled(false);
		mSaveBoth.setEnabled(false);
		if ((mask & SAVE_TAG) != 0) {
			saveTagThenMaybeLrc(text, mask);
		} else {
			saveLrcThenFinish(text, mask);
		}
	}

	private void saveTagThenMaybeLrc(final String text, final int mask) {
		TagWriteTask.write(this, mWriter, mAudioFile,
				Collections.singletonMap(FieldKey.LYRICS, text), false, null,
				new TagWriteTask.Callback() {
					@Override
					public void onDone(boolean success, String message) {
						if (!success) {
							saveFinished(false, message);
							return;
						}
						mSavedTag = true;
						if ((mask & SAVE_LRC) != 0) {
							saveLrcThenFinish(text, mask);
						} else {
							saveFinished(true, null);
						}
					}
				});
	}

	private void saveLrcThenFinish(final String text, final int mask) {
		File sidecar = LocalLyrics.sidecarFile(mAudioFile);
		byte[] data = text.getBytes(StandardCharsets.UTF_8);
		mWriter.writeBytes(sidecar, data, new AioStorage.Callback() {
			@Override
			public void onWriteResult(boolean success, File target, String message) {
				if (!success) {
					saveFinished(false, message);
					return;
				}
				mSavedLrc = true;
				mSavedLrcName = target.getName();
				saveFinished(true, null);
			}
		});
	}

	private void saveFinished(boolean ok, String message) {
		if (isFinishing()) return;
		mSaveTag.setEnabled(true);
		mSaveLrc.setEnabled(true);
		mSaveBoth.setEnabled(true);
		if (!ok) {
			Toast.makeText(this, getString(R.string.aio_save_failed, message == null ? "" : message), Toast.LENGTH_LONG).show();
			return;
		}
		if (mSavedTag && mSavedLrc) {
			Toast.makeText(this, R.string.aio_lyrics_saved_both, Toast.LENGTH_SHORT).show();
		} else if (mSavedTag) {
			Toast.makeText(this, R.string.aio_lyrics_saved_tag, Toast.LENGTH_SHORT).show();
		} else if (mSavedLrc) {
			Toast.makeText(this, getString(R.string.aio_lyrics_saved_lrc, mSavedLrcName), Toast.LENGTH_SHORT).show();
		}
	}

	@Override
	public boolean onCreateOptionsMenu(Menu menu) {
		menu.add(0, MENU_SEARCH_ONLINE, 0, R.string.aio_lyrics_menu_search)
				.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		if (item.getItemId() == MENU_SEARCH_ONLINE) {
			showSearchPanel();
			if (mData.isEmpty()) {
				runSearch(currentQuery());
			}
			return true;
		}
		if (item.getItemId() == android.R.id.home) {
			finish();
			return true;
		}
		return super.onOptionsItemSelected(item);
	}

	@Override
	public void onBackPressed() {
		if (mShowingLyrics && mFromOnline) {
			showSearchPanel();
			return;
		}
		super.onBackPressed();
	}

	@Override
	protected void onResume() {
		super.onResume();
		if (mShowingLyrics) {
			mController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
			startTicker();
		}
	}

	@Override
	protected void onPause() {
		super.onPause();
		stopTicker();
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
		stopTicker();
		mExec.shutdown();
	}

	// ---------------------------------------------------------------------

	private static final class Holder {
		TextView title;
		TextView sub;
		TextView pill;
	}

	private final class ResultAdapter extends BaseAdapter {
		@Override
		public int getCount() {
			return mData.size();
		}

		@Override
		public Object getItem(int position) {
			return mData.get(position);
		}

		@Override
		public long getItemId(int position) {
			return position;
		}

		@Override
		public View getView(int position, View convertView, ViewGroup parent) {
			Holder h;
			if (convertView == null) {
				convertView = LayoutInflater.from(LyricsActivity.this).inflate(R.layout.aio_lyrics_result_row, parent, false);
				h = new Holder();
				h.title = convertView.findViewById(R.id.aio_row_title);
				h.sub = convertView.findViewById(R.id.aio_row_sub);
				h.pill = convertView.findViewById(R.id.aio_row_pill);
				convertView.setTag(h);
			} else {
				h = (Holder) convertView.getTag();
			}
			LyricsClient.Result r = mData.get(position);
			h.title.setText(r.trackName);
			StringBuilder sub = new StringBuilder();
			if (r.artistName != null && !r.artistName.isEmpty()) sub.append(r.artistName);
			if (r.albumName != null && !r.albumName.isEmpty()) {
				if (sub.length() > 0) sub.append(" — ");
				sub.append(r.albumName);
			}
			sub.append(" (").append(LyricsClient.formatDuration(r.duration)).append(")");
			h.sub.setText(sub.toString());

			boolean synced = r.hasSynced();
			h.pill.setText(synced ? R.string.aio_lyrics_pill_synced : R.string.aio_lyrics_pill_plain);
			GradientDrawable bg = new GradientDrawable();
			bg.setShape(GradientDrawable.RECTANGLE);
			bg.setCornerRadius(AioPrefs.dp(LyricsActivity.this, 20));
			bg.setColor(synced ? AioPrefs.ACCENT : AioPrefs.NEUTRAL);
			h.pill.setBackground(bg);
			return convertView;
		}
	}
}
