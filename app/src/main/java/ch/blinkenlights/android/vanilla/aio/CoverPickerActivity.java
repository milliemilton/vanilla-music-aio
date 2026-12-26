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
import android.content.ActivityNotFoundException;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import ch.blinkenlights.android.vanilla.R;
import ch.blinkenlights.android.vanilla.ThemeHelper;

/**
 * Cover art picker (merged from the vanilla-music-cover-fetch plugin):
 * 2-column grid of candidates from MusicBrainz / Cover Art Archive plus the
 * currently embedded artwork; tap to select, tap again (or long press) to preview.
 */
public class CoverPickerActivity extends Activity {

	private GridView mGrid;
	private View mLoading;
	private TextView mStatus, mHeader, mSearchStatus;
	private Button mApply, mSaveFolder;

	private final List<CoverClient.Candidate> mItems = new ArrayList<>();
	private CoverAdapter mAdapter;
	private int mSelected = -1;
	private boolean mBusy = false;

	private File mAudioFile;
	private String mTitle, mArtist, mAlbum;
	private AioStorage.Writer mWriter;

	private final ExecutorService mPool = Executors.newFixedThreadPool(4);
	private final Handler mMain = new Handler(Looper.getMainLooper());
	private final AtomicBoolean mDead = new AtomicBoolean(false);

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		ThemeHelper.setTheme(this, R.style.BackActionBar);
		super.onCreate(savedInstanceState);
		setTitle(R.string.aio_cover_title);
		setContentView(R.layout.aio_cover_activity);

		mWriter = new AioStorage.Writer(this);
		mGrid = findViewById(R.id.aio_cover_grid);
		mLoading = findViewById(R.id.aio_cover_loading);
		mStatus = findViewById(R.id.aio_cover_status);
		mHeader = findViewById(R.id.aio_cover_header);
		mSearchStatus = findViewById(R.id.aio_cover_search_status);
		mApply = findViewById(R.id.aio_cover_apply);
		mSaveFolder = findViewById(R.id.aio_cover_save_folder);

		Intent intent = getIntent();
		String path = intent.getStringExtra(AioTools.EXTRA_PATH);
		mTitle = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_TITLE));
		mArtist = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_ARTIST));
		mAlbum = AioHttp.safeName(intent.getStringExtra(AioTools.EXTRA_ALBUM));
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

		mHeader.setText(getString(R.string.aio_cover_header, mTitle.isEmpty() ? mAudioFile.getName() : mTitle, mArtist));

		mAdapter = new CoverAdapter();
		mGrid.setAdapter(mAdapter);
		mGrid.setOnItemClickListener((parent, view, position, id) -> {
			if (position < 0 || position >= mItems.size()) return;
			if (position == mSelected) {
				showPreview(position);
			} else {
				mSelected = position;
				mAdapter.notifyDataSetChanged();
			}
		});
		mGrid.setOnItemLongClickListener((parent, view, position, id) -> {
			if (position >= 0 && position < mItems.size()) {
				showPreview(position);
				return true;
			}
			return false;
		});

		mApply.setOnClickListener(v -> applySelected());
		mSaveFolder.setOnClickListener(v -> saveFolderJpg());

		addSearchControls();
		loadCandidates();
	}

	private static final int REQUEST_PICK_IMAGE = 7301;
	private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
	private int mSearchGen;

	/** Editable search terms, Google Images and gallery/file picking, above the grid. */
	private void addSearchControls() {
		ViewGroup content = findViewById(android.R.id.content);
		View root = content.getChildAt(0);
		content.removeView(root);
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		int pad = AioPrefs.dp(this, 12);
		box.setPadding(pad, 0, pad, 0);
		final EditText title = addField(box, R.string.aio_search_title, mTitle);
		final EditText artist = addField(box, R.string.aio_search_artist, mArtist);
		final EditText album = addField(box, R.string.aio_search_album, mAlbum);
		LinearLayout row = new LinearLayout(this);
		addButton(row, R.string.aio_search_again, v -> {
			if (mBusy) return;
			readTerms(title, artist, album);
			mItems.clear();
			mSelected = -1;
			mAdapter.notifyDataSetChanged();
			loadCandidates();
		});
		addButton(row, R.string.aio_search_google, v -> {
			readTerms(title, artist, album);
			String query = (mArtist + " " + (mAlbum.isEmpty() ? mTitle : mAlbum) + " album cover").trim();
			try {
				startActivity(new Intent(Intent.ACTION_VIEW,
						Uri.parse("https://www.google.com/search?tbm=isch&q=" + Uri.encode(query))));
			} catch (ActivityNotFoundException e) {
				Toast.makeText(this, R.string.aio_no_app, Toast.LENGTH_LONG).show();
			}
		});
		addButton(row, R.string.aio_pick_image, v -> {
			Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
			pick.setType("image/*");
			pick.addCategory(Intent.CATEGORY_OPENABLE);
			try {
				startActivityForResult(Intent.createChooser(pick, getString(R.string.aio_pick_image)), REQUEST_PICK_IMAGE);
			} catch (ActivityNotFoundException e) {
				Toast.makeText(this, R.string.aio_no_app, Toast.LENGTH_LONG).show();
			}
		});
		box.addView(row);
		box.addView(root, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
		setContentView(box);
	}

	private EditText addField(LinearLayout parent, int hint, String value) {
		EditText field = new EditText(this);
		field.setHint(hint);
		field.setSingleLine(true);
		field.setText(value);
		parent.addView(field);
		return field;
	}

	private void addButton(LinearLayout row, int label, View.OnClickListener listener) {
		Button button = new Button(this);
		button.setText(label);
		button.setAllCaps(false);
		button.setOnClickListener(listener);
		row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
	}

	private void readTerms(EditText title, EditText artist, EditText album) {
		mTitle = title.getText().toString().trim();
		mArtist = artist.getText().toString().trim();
		mAlbum = album.getText().toString().trim();
	}

	private void addPickedImage(final Uri uri) {
		mPool.execute(() -> {
			byte[] data = null;
			int[] size = null;
			try (InputStream in = getContentResolver().openInputStream(uri)) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				byte[] buf = new byte[16384];
				int n;
				while ((n = in.read(buf)) != -1) {
					if (out.size() + n > MAX_IMAGE_BYTES) throw new IOException("Image too large");
					out.write(buf, 0, n);
				}
				data = out.toByteArray();
				boolean jpeg = data.length > 2 && data[0] == (byte) 0xFF && data[1] == (byte) 0xD8;
				boolean png = data.length > 2 && data[0] == (byte) 0x89 && data[1] == 'P';
				if (!jpeg && !png) {
					// players expect JPEG or PNG inside tags
					Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
					ByteArrayOutputStream converted = new ByteArrayOutputStream();
					bitmap.compress(Bitmap.CompressFormat.JPEG, 92, converted);
					data = converted.toByteArray();
				}
				size = LocalLyrics.imageDimensions(data);
			} catch (Throwable t) {
				data = null;
			}
			final byte[] image = data;
			final int[] wh = size;
			mMain.post(() -> {
				if (mDead.get() || isFinishing()) return;
				if (image == null || wh == null || wh[0] <= 0) {
					Toast.makeText(this, R.string.aio_pick_failed, Toast.LENGTH_LONG).show();
					return;
				}
				CoverClient.Candidate c = new CoverClient.Candidate();
				c.source = getString(R.string.aio_pick_source);
				c.title = c.source;
				c.artist = c.year = c.type = "";
				c.image = c.embedded = image;
				c.width = wh[0];
				c.height = wh[1];
				mItems.add(0, c);
				mSelected = 0;
				mAdapter.notifyDataSetChanged();
				mLoading.setVisibility(View.GONE);
				mGrid.setVisibility(View.VISIBLE);
			});
		});
	}

	private void loadCandidates() {
		final int gen = ++mSearchGen;
		final String title = mTitle, artist = mArtist, album = mAlbum;
		mLoading.setVisibility(View.VISIBLE);
		mStatus.setText(R.string.aio_cover_searching);
		mGrid.setVisibility(View.INVISIBLE);
		setSearchStatus(getString(R.string.aio_cover_searching));

		mPool.execute(() -> {
			final List<CoverClient.Candidate> embedded = new ArrayList<>();
			try {
				byte[] art = TagIO.readArtwork(mAudioFile);
				if (art != null && art.length > 0) {
					CoverClient.Candidate c = new CoverClient.Candidate();
					c.source = getString(R.string.aio_cover_source_embedded);
					c.title = mTitle.isEmpty() ? "Embedded artwork" : mTitle;
					c.artist = mArtist;
					c.embedded = art;
					c.image = art;
					int[] wh = LocalLyrics.imageDimensions(art);
					if (wh != null) {
						c.width = wh[0];
						c.height = wh[1];
					}
					embedded.add(c);
				}
			} catch (Throwable ignored) {
			}
			mMain.post(() -> {
				if (mDead.get() || isFinishing() || gen != mSearchGen) return;
				if (!embedded.isEmpty()) {
					mItems.addAll(embedded);
					mSelected = 0;
					mAdapter.notifyDataSetChanged();
					mLoading.setVisibility(View.GONE);
					mGrid.setVisibility(View.VISIBLE);
					mStatus.setText(R.string.aio_cover_searching);
				}
			});

			List<CoverClient.Candidate> found = null;
			String error = null;
			try {
				found = CoverClient.search(title, artist, album);
			} catch (Throwable t) {
				error = t.getMessage() == null ? t.toString() : t.getMessage();
			}
			final List<CoverClient.Candidate> list = found;
			final String err = error;
			if (err != null) {
				mMain.post(() -> {
					if (mDead.get() || isFinishing() || gen != mSearchGen) return;
					String msg = getString(R.string.aio_cover_error, err);
					setSearchStatus(msg);
					if (mItems.isEmpty()) {
						mLoading.setVisibility(View.VISIBLE);
						mStatus.setText(msg);
					}
				});
				return;
			}
			if (list == null || list.isEmpty()) {
				mMain.post(() -> {
					if (mDead.get() || isFinishing() || gen != mSearchGen) return;
					setSearchStatus(getString(R.string.aio_cover_none));
					if (mItems.isEmpty()) {
						mLoading.setVisibility(View.VISIBLE);
						mStatus.setText(R.string.aio_cover_none);
					}
				});
				return;
			}
			final int max = Math.min(list.size(), 10);
			final AtomicInteger remaining = new AtomicInteger(max);
			final AtomicInteger added = new AtomicInteger(0);
			for (int i = 0; i < max; i++) {
				final CoverClient.Candidate c = list.get(i);
				c.source = getString(R.string.aio_cover_source_caa);
				mPool.execute(() -> {
					byte[] data = CoverClient.fetchImage(c.mediumUrl);
					if (data != null && data.length > 0) {
						int[] wh = LocalLyrics.imageDimensions(data);
						if (wh != null && wh[0] > 0 && wh[1] > 0) {
							c.image = data;
							c.width = wh[0];
							c.height = wh[1];
							c.embedded = null;
							mMain.post(() -> {
								if (mDead.get() || isFinishing() || gen != mSearchGen) return;
								added.incrementAndGet();
								mItems.add(c);
								if (mSelected < 0) mSelected = 0;
								mAdapter.notifyDataSetChanged();
								mLoading.setVisibility(View.GONE);
								mGrid.setVisibility(View.VISIBLE);
								setSearchStatus(getString(R.string.aio_cover_results_count, mItems.size()));
							});
						}
					}
					if (remaining.decrementAndGet() <= 0) {
						mMain.post(() -> {
							if (mDead.get() || isFinishing() || gen != mSearchGen) return;
							if (added.get() == 0) {
								setSearchStatus(getString(R.string.aio_cover_none));
								if (mItems.isEmpty()) {
									mLoading.setVisibility(View.VISIBLE);
									mStatus.setText(R.string.aio_cover_none);
								}
							} else {
								setSearchStatus(getString(R.string.aio_cover_results_count, mItems.size()));
							}
						});
					}
				});
			}
		});
	}

	private void setSearchStatus(String text) {
		if (mSearchStatus == null) return;
		mSearchStatus.setText(text == null ? "" : text);
		mSearchStatus.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
	}

	private void select(int position) {
		if (position < 0 || position >= mItems.size()) return;
		mSelected = position;
		mAdapter.notifyDataSetChanged();
	}

	private void showPreview(final int position) {
		final CoverClient.Candidate c = mItems.get(position);
		// build a simple preview layout programmatically
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		int pad = AioPrefs.dp(this, 18);
		box.setPadding(pad, pad, pad, 4);
		ImageView iv = new ImageView(this);
		int h = AioPrefs.dp(this, 260);
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h);
		iv.setLayoutParams(lp);
		iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
		iv.setImageBitmap(LocalLyrics.decodeThumb(c.image, 700));
		box.addView(iv);
		TextView details = new TextView(this);
		details.setPadding(0, AioPrefs.dp(this, 10), 0, 0);
		details.setTextSize(13);
		details.setTextColor(AioPrefs.colorSecondaryText(this));
		StringBuilder sb = new StringBuilder();
		sb.append(c.title);
		if (!c.artist.isEmpty()) sb.append(" — ").append(c.artist);
		sb.append("\n");
		if (!c.year.isEmpty()) sb.append(c.year);
		if (!c.type.isEmpty()) {
			if (!c.year.isEmpty()) sb.append(" · ");
			sb.append(c.type);
		}
		if (!c.year.isEmpty() || !c.type.isEmpty()) sb.append("\n");
		sb.append(c.width).append("×").append(c.height).append(" · ").append(c.source);
		details.setText(sb.toString());
		box.addView(details);

		new AlertDialog.Builder(this)
				.setView(box)
				.setPositiveButton(R.string.aio_cover_select, (dialog, which) -> select(position))
				.setNegativeButton(R.string.aio_close, null)
				.show();
	}

	private void applySelected() {
		if (mBusy) return;
		if (mSelected < 0 || mSelected >= mItems.size()) {
			Toast.makeText(this, R.string.aio_cover_pick_first, Toast.LENGTH_SHORT).show();
			return;
		}
		mBusy = true;
		mApply.setEnabled(false);
		mSaveFolder.setEnabled(false);
		final CoverClient.Candidate c = mItems.get(mSelected);
		mPool.execute(() -> {
			byte[] data = c.embedded;
			if (data == null) {
				data = CoverClient.fetchImage(c.largeUrl);
				if (data == null || data.length == 0) data = c.image;
			}
			final byte[] finalData = data;
			mMain.post(() -> {
				if (mDead.get() || isFinishing()) return;
				if (finalData == null || finalData.length == 0) {
					mBusy = false;
					mApply.setEnabled(true);
					mSaveFolder.setEnabled(true);
					Toast.makeText(this, getString(R.string.aio_cover_apply_failed, ""), Toast.LENGTH_LONG).show();
					return;
				}
				TagWriteTask.write(CoverPickerActivity.this, mWriter, mAudioFile, null, false, finalData,
						new TagWriteTask.Callback() {
							@Override
							public void onDone(boolean success, String message) {
								mBusy = false;
								if (isFinishing()) return;
								mApply.setEnabled(true);
								mSaveFolder.setEnabled(true);
								if (success) {
									Toast.makeText(CoverPickerActivity.this, R.string.aio_cover_applied, Toast.LENGTH_SHORT).show();
									finish();
								} else {
									Toast.makeText(CoverPickerActivity.this,
											getString(R.string.aio_cover_apply_failed, message == null ? "" : message),
											Toast.LENGTH_LONG).show();
								}
							}
						});
			});
		});
	}

	private void saveFolderJpg() {
		if (mBusy) return;
		if (mSelected < 0 || mSelected >= mItems.size()) {
			Toast.makeText(this, R.string.aio_cover_pick_first, Toast.LENGTH_SHORT).show();
			return;
		}
		mBusy = true;
		mApply.setEnabled(false);
		mSaveFolder.setEnabled(false);
		final CoverClient.Candidate c = mItems.get(mSelected);
		mPool.execute(() -> {
			byte[] data = c.embedded;
			if (data == null) {
				data = CoverClient.fetchImage(c.largeUrl);
				if (data == null || data.length == 0) data = c.image;
			}
			final byte[] finalData = data;
			mMain.post(() -> {
				if (mDead.get() || isFinishing()) return;
				if (finalData == null || finalData.length == 0) {
					mBusy = false;
					mApply.setEnabled(true);
					mSaveFolder.setEnabled(true);
					Toast.makeText(this, getString(R.string.aio_cover_apply_failed, ""), Toast.LENGTH_LONG).show();
					return;
				}
				File target = new File(mAudioFile.getParentFile(), "folder.jpg");
				mWriter.writeBytes(target, finalData, new AioStorage.Callback() {
					@Override
					public void onWriteResult(boolean success, File target, String message) {
						mBusy = false;
						if (isFinishing()) return;
						mApply.setEnabled(true);
						mSaveFolder.setEnabled(true);
						if (success) {
							Toast.makeText(CoverPickerActivity.this, R.string.aio_cover_folder_saved, Toast.LENGTH_SHORT).show();
							AioTools.notifyCoverChanged(CoverPickerActivity.this, null, -1);
						} else {
							Toast.makeText(CoverPickerActivity.this,
									getString(R.string.aio_save_failed, message == null ? "" : message), Toast.LENGTH_LONG).show();
						}
					}
				});
			});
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
		if (requestCode == REQUEST_PICK_IMAGE) {
			if (resultCode == RESULT_OK && data != null && data.getData() != null) {
				addPickedImage(data.getData());
			}
			return;
		}
		super.onActivityResult(requestCode, resultCode, data);
	}

	@Override
	protected void onDestroy() {
		super.onDestroy();
		mDead.set(true);
		mPool.shutdownNow();
	}

	private static final class Holder {
		ImageView thumb;
		View border;
		ImageView check;
		TextView caption;
	}

	private final class CoverAdapter extends BaseAdapter {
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
				convertView = LayoutInflater.from(CoverPickerActivity.this).inflate(R.layout.aio_cover_item, parent, false);
				h = new Holder();
				h.thumb = convertView.findViewById(R.id.aio_cover_thumb);
				h.border = convertView.findViewById(R.id.aio_cover_border);
				h.check = convertView.findViewById(R.id.aio_cover_check);
				h.caption = convertView.findViewById(R.id.aio_cover_caption);
				convertView.setTag(h);
			} else {
				h = (Holder) convertView.getTag();
			}
			CoverClient.Candidate c = mItems.get(position);
			h.thumb.setImageBitmap(LocalLyrics.decodeThumb(c.image, 300));
			boolean selected = (position == mSelected);
			if (selected) {
				GradientDrawable gd = new GradientDrawable();
				gd.setShape(GradientDrawable.RECTANGLE);
				gd.setStroke(AioPrefs.dp(CoverPickerActivity.this, 3), AioPrefs.ACCENT);
				gd.setColor(Color.TRANSPARENT);
				h.border.setBackground(gd);
			} else {
				h.border.setBackground(null);
			}
			h.check.setVisibility(selected ? View.VISIBLE : View.GONE);
			h.caption.setText(getString(R.string.aio_cover_caption, c.width, c.height, c.source));
			return convertView;
		}
	}
}
