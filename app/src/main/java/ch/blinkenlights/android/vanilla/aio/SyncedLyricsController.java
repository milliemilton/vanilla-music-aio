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
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders parsed lyrics into a ScrollView, highlights the active synced line with a
 * subtle left accent bar, auto-scrolls and reports taps so the caller can seek.
 */
public final class SyncedLyricsController {

	public interface SeekListener {
		void onSeek(long timeMs);
	}

	private static final class Row {
		View root;
		View bar;
		TextView text;
		long timeMs;
	}

	private final ScrollView mScroll;
	private final LinearLayout mContainer;
	private final List<Row> mRows = new ArrayList<>();

	private LrcParser.Document mDoc;
	private SeekListener mSeekListener;
	private int mActive = -1;
	private int mTextSizeSp = 17;
	private boolean mAutoScroll = true;
	private int mPrimary;
	private int mSecondary;
	private int mAccent = AioPrefs.ACCENT;

	public SyncedLyricsController(ScrollView scroll, LinearLayout container) {
		mScroll = scroll;
		mContainer = container;
	}

	public void setStyle(int textSizeSp, boolean autoScroll) {
		mTextSizeSp = textSizeSp;
		mAutoScroll = autoScroll;
		for (Row r : mRows) {
			r.text.setTextSize(TypedValue.COMPLEX_UNIT_SP, mTextSizeSp);
		}
	}

	public void setLyrics(LrcParser.Document doc, SeekListener listener) {
		mDoc = doc;
		mSeekListener = listener;
		mActive = -1;
		mContainer.removeAllViews();
		mRows.clear();
		if (doc == null) return;

		Context ctx = mContainer.getContext();
		mPrimary = AioPrefs.colorPrimaryText(ctx);
		mSecondary = AioPrefs.colorSecondaryText(ctx);

		int padH = AioPrefs.dp(ctx, 10);
		int padV = AioPrefs.dp(ctx, 6);
		int barW = AioPrefs.dp(ctx, 3);
		int textPad = AioPrefs.dp(ctx, 6);

		TypedValue tv = new TypedValue();
		boolean hasSelectable = ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);

		for (int i = 0; i < doc.lines.size(); i++) {
			LrcParser.Line line = doc.lines.get(i);
			LinearLayout row = new LinearLayout(ctx);
			row.setOrientation(LinearLayout.HORIZONTAL);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setPadding(padH, padV, padH, padV);

			View bar = new View(ctx);
			bar.setLayoutParams(new LinearLayout.LayoutParams(barW, ViewGroup.LayoutParams.MATCH_PARENT));
			bar.setBackgroundColor(Color.TRANSPARENT);

			TextView text = new TextView(ctx);
			text.setText(line.text == null ? "" : line.text);
			text.setTextSize(TypedValue.COMPLEX_UNIT_SP, mTextSizeSp);
			text.setLineSpacing(0f, 1.08f);
			text.setPadding(textPad, 0, 0, 0);
			text.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			text.setTextColor(doc.synced ? dim(mSecondary) : mPrimary);

			row.addView(bar);
			row.addView(text);

			if (doc.synced) {
				row.setClickable(true);
				if (hasSelectable) {
					row.setBackgroundResource(tv.resourceId);
				}
				final long timeMs = line.timeMs;
				row.setOnClickListener(new View.OnClickListener() {
					@Override
					public void onClick(View v) {
						if (mSeekListener != null) {
							mSeekListener.onSeek(timeMs);
						}
					}
				});
			}

			Row r = new Row();
			r.root = row;
			r.bar = bar;
			r.text = text;
			r.timeMs = line.timeMs;
			mRows.add(r);
			mContainer.addView(row);
		}
	}

	private static int dim(int color) {
		return Color.argb(150, Color.red(color), Color.green(color), Color.blue(color));
	}

	private void applyRowState(int idx, boolean active) {
		if (idx < 0 || idx >= mRows.size()) return;
		Row r = mRows.get(idx);
		if (active) {
			r.bar.setBackgroundColor(mAccent);
			r.text.setTextColor(mPrimary);
			r.text.setTypeface(null, Typeface.BOLD);
		} else {
			r.bar.setBackgroundColor(Color.TRANSPARENT);
			r.text.setTextColor(mDoc != null && mDoc.synced ? dim(mSecondary) : mPrimary);
			r.text.setTypeface(null, Typeface.NORMAL);
		}
	}

	/** Updates highlight and auto-scroll for the given playback position (ms). */
	public void updatePosition(long positionMs) {
		if (mDoc == null || !mDoc.synced || mRows.isEmpty()) return;
		int idx = findLine(positionMs);
		if (idx == mActive) return;
		int old = mActive;
		mActive = idx;
		if (old >= 0) applyRowState(old, false);
		if (idx >= 0) {
			applyRowState(idx, true);
			if (mAutoScroll) {
				scrollToRow(idx);
			}
		}
	}

	/** Forces re-centering on the active line (e.g. right after tapping a line). */
	public void refreshScroll() {
		if (mAutoScroll && mActive >= 0) {
			scrollToRow(mActive);
		}
	}

	private int findLine(long positionMs) {
		List<LrcParser.Line> lines = mDoc.lines;
		int lo = 0, hi = lines.size() - 1, ans = -1;
		while (lo <= hi) {
			int mid = (lo + hi) >>> 1;
			if (lines.get(mid).timeMs <= positionMs) {
				ans = mid;
				lo = mid + 1;
			} else {
				hi = mid - 1;
			}
		}
		return ans;
	}

	private void scrollToRow(final int idx) {
		mScroll.post(new Runnable() {
			@Override
			public void run() {
				if (idx < 0 || idx >= mRows.size()) return;
				View row = mRows.get(idx).root;
				int h = mScroll.getHeight();
				if (h <= 0) return;
				int target = row.getTop() - (h - row.getHeight()) / 2;
				if (target < 0) target = 0;
				mScroll.smoothScrollTo(0, target);
			}
		});
	}

	public int getActiveIndex() {
		return mActive;
	}

	public boolean isSynced() {
		return mDoc != null && mDoc.synced;
	}
}
