/*
 * Copyright (C) 2012 Christopher Eby <kreed@kreed.org>
 * Copyright (C) 2016-2019 Adrian Ulrich <adrian@blinkenlights.ch>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package ch.blinkenlights.android.vanilla;

import ch.blinkenlights.android.vanilla.aio.AioPrefs;
import ch.blinkenlights.android.vanilla.aio.AioTools;
import ch.blinkenlights.android.vanilla.aio.LocalLyrics;
import ch.blinkenlights.android.vanilla.aio.LrcParser;
import ch.blinkenlights.android.vanilla.aio.SyncedLyricsController;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * The primary single-page Now Playing screen.
 *
 * Layout (top to bottom): minimal top bar, large rounded square album art,
 * title + subtitle, teal seek bar, five playback buttons, live synced lyrics
 * preview, subtle "Up next" row, five-icon bottom navigation bar, plus the
 * full-screen synced lyrics view and the playback queue bottom sheet.
 */
public class FullPlaybackActivity extends SlidingPlaybackActivity
	implements View.OnLongClickListener
{
	public static final int DISPLAY_INFO_OVERLAP = 0;
	public static final int DISPLAY_INFO_BELOW = 1;
	public static final int DISPLAY_INFO_WIDGETS = 2;

	private TextView mOverlayText;

	private TextView mTitle;
	private TextView mSubtitle;

	/**
	 * The currently playing song.
	 */
	private Song mCurrentSong;

	private Action mCoverPressAction;
	private Action mCoverLongPressAction;

	// --- root / chrome ---
	private View mRoot;
	private View mStatusSpacer;
	private TextView mTopTitle;
	private ImageButton mOverflowButton;
	private LinearLayout mBottomNav;
	private ImageButton mFavoriteButton;
	private boolean mFavoriteOn;

	// bottom navigation items
	private static final int[] NAV_IDS = {
		R.id.nav_home, R.id.nav_songs, R.id.nav_albums, R.id.nav_artists, R.id.nav_playlists
	};
	private static final int[] NAV_ICON_IDS = {
		R.id.nav_home_icon, R.id.nav_songs_icon, R.id.nav_albums_icon, R.id.nav_artists_icon, R.id.nav_playlists_icon
	};

	// Flat Material-style finish/repeat icons (replace the legacy circled PNGs).
	private static final int[] AIO_FINISH_ICONS = {
		R.drawable.aio_ic_repeat,        // FINISH_STOP (no repeat)
		R.drawable.aio_ic_repeat,        // FINISH_REPEAT (all)
		R.drawable.aio_ic_repeat_one,    // FINISH_REPEAT_CURRENT
		R.drawable.aio_ic_stop,          // FINISH_STOP_CURRENT
		R.drawable.aio_ic_shuffle        // FINISH_RANDOM
	};

	// --- lyrics preview card (scrollable, all lines) ---
	private View mLyricsPreview;
	private ScrollView mLpScroll;
	private LinearLayout mLpLines;
	private final List<TextView> mPreviewLineViews = new ArrayList<TextView>();
	private LrcParser.Document mPreviewDoc;
	private String mPreviewPath;
	private int mPreviewIndex = -2;
	private int mPreviewActiveLine = -1;
	private long mPreviewUserScrollAt = 0;

	// --- refreshes artwork after a cover was replaced from the picker ---
	private final BroadcastReceiver mCoverReceiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context context, Intent intent) {
			if (mCoverView != null) {
				mCoverView.invalidateCovers();
			}
		}
	};

	// --- up next ---
	private TextView mUpNextText;

	// --- queue bottom sheet ---
	private View mQueueOverlay;
	private View mQueueScrim;
	private View mQueueCard;
	private View mQueueDivider;
	private TextView mQueueTitle;
	private ImageButton mQueueClose;
	private boolean mQueueFragmentAdded = false;

	// --- built-in synced lyrics panel (merged add-ons) ---
	private static final int MSG_AIO_TICK = 400;
	private static final int MSG_PREVIEW_TICK = 401;
	private View mAioPanel;
	private ImageView mAioBackThumb;
	private TextView mAioNpTitle, mAioNpStatus;
	private ScrollView mAioNpScroll;
	private LinearLayout mAioNpLines;
	private View mAioNpEmpty;
	private SyncedLyricsController mAioController;
	private LrcParser.Document mAioDoc;
	private final ExecutorService mAioExec = Executors.newSingleThreadExecutor();
	private boolean mAioLyricsVisible = false;

	// --- menu ids specific to the redesign ---
	private static final int MENU_OPEN_FILES = 500;
	private static final int MENU_SEARCH_LIBRARY = 501;
	private static final int MENU_THEME_MODE = 502;
	private static final int MENU_SHUFFLE_MODE = 504;
	private static final int MENU_REPEAT_MODE = 505;
	private static final int MENU_OPEN_LIBRARY = 506;
	private static final int MENU_EQUALIZER = 507;

	private static final int[] FINISH_LABELS = {
		R.string.no_repeat, R.string.repeat, R.string.repeat_current_song,
		R.string.stop_current_song, R.string.random
	};
	private static final int[] SHUFFLE_LABELS = {
		R.string.no_shuffle, R.string.shuffle_songs, R.string.shuffle_albums
	};
	private static final int[] THEME_MODES = {
		ThemeMode.MODE_SYSTEM, ThemeMode.MODE_LIGHT, ThemeMode.MODE_DARK, ThemeMode.MODE_AMOLED
	};

	private int mAppliedThemeMode;

	private static final int dp(View v, int value) {
		return Math.round(value * v.getResources().getDisplayMetrics().density);
	}

	@Override
	public void onCreate(Bundle icicle)
	{
		ThemeHelper.setTheme(this, R.style.Playback);
		// The new single-page layout draws its own minimal top bar.
		getTheme().applyStyle(R.style.AioNoActionBar, true);
		super.onCreate(icicle);

		ThemeMode.applyEdgeToEdge(this);

		// Now Playing is the launcher entry point, so ask for the media
		// permissions here on a fresh install instead of waiting for the
		// user to open the library.
		if (icicle == null && !PermissionRequestActivity.havePermissions(this)) {
			PermissionRequestActivity.requestPermissions(this, getIntent());
		}

		setTitle(R.string.playback_view);
		setContentView(R.layout.full_playback);

		mRoot = findViewById(R.id.aio_np_root);
		mStatusSpacer = findViewById(R.id.aio_status_spacer);
		mTopTitle = (TextView) findViewById(R.id.aio_top_title);
		mOverflowButton = (ImageButton) findViewById(R.id.aio_overflow);
		mBottomNav = (LinearLayout) findViewById(R.id.aio_bottom_nav);

		CoverView coverView = (CoverView) findViewById(R.id.cover_view);
		coverView.setup(mLooper, this, CoverBitmap.STYLE_NO_INFO);
		coverView.setOnClickListener(this);
		coverView.setOnLongClickListener(this);
		mCoverView = coverView;

		mTitle = (TextView) findViewById(R.id.title);
		mSubtitle = (TextView) findViewById(R.id.aio_subtitle);

		mFavoriteButton = (ImageButton) findViewById(R.id.aio_favorite);
		findViewById(R.id.aio_shuffle).setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				performAction(Action.Shuffle);
			}
		});
		mFavoriteButton.setOnClickListener(this);

		mLyricsPreview = findViewById(R.id.aio_lyrics_preview);
		mLyricsPreview.setOnClickListener(this);
		mLpScroll = (ScrollView) findViewById(R.id.aio_lp_scroll);
		mLpLines = (LinearLayout) findViewById(R.id.aio_lp_lines);
		setupLyricsPreviewScroll();

		mUpNextText = (TextView) findViewById(R.id.aio_up_next);
		findViewById(R.id.aio_up_next_row).setOnClickListener(this);
		findViewById(R.id.aio_queue_chevron).setOnClickListener(this);

		mQueueOverlay = findViewById(R.id.aio_queue_overlay);
		mQueueScrim = findViewById(R.id.aio_queue_scrim);
		mQueueCard = findViewById(R.id.aio_queue_card);
		mQueueDivider = findViewById(R.id.aio_queue_divider);
		mQueueTitle = (TextView) findViewById(R.id.aio_queue_title);
		mQueueClose = (ImageButton) findViewById(R.id.aio_queue_close);
		mQueueScrim.setOnClickListener(this);
		mQueueClose.setOnClickListener(this);
		DisplayMetrics dm = getResources().getDisplayMetrics();
		ViewGroup.LayoutParams qlp = mQueueCard.getLayoutParams();
		qlp.height = Math.round(dm.heightPixels * 0.62f);
		mQueueCard.setLayoutParams(qlp);

		mAioPanel = findViewById(R.id.aio_np_panel);
		if (mAioPanel != null) {
			mAioBackThumb = (ImageView) mAioPanel.findViewById(R.id.aio_np_back_thumb);
			mAioNpTitle = (TextView) mAioPanel.findViewById(R.id.aio_np_title);
			mAioNpStatus = (TextView) mAioPanel.findViewById(R.id.aio_np_status);
			mAioNpScroll = (ScrollView) mAioPanel.findViewById(R.id.aio_np_scroll);
			mAioNpLines = (LinearLayout) mAioPanel.findViewById(R.id.aio_np_lines);
			mAioNpEmpty = mAioPanel.findViewById(R.id.aio_np_empty);
			mAioBackThumb.setOnClickListener(this);
			mAioPanel.findViewById(R.id.aio_np_search).setOnClickListener(this);
			mAioPanel.findViewById(R.id.aio_np_fetch).setOnClickListener(this);
			mAioController = new SyncedLyricsController(mAioNpScroll, mAioNpLines);
			mAioController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
		}

		LinearLayout nav = mBottomNav;
		for (int i = 0; i < NAV_IDS.length; i++) {
			final int index = i;
			View item = findViewById(NAV_IDS[i]);
			item.setOnClickListener(new View.OnClickListener() {
				@Override
				public void onClick(View v) {
					onNavClick(index);
				}
			});
		}

		bindControlButtons();
		mOverflowButton.setOnClickListener(this);

		applyInsets();
		applyThemePalette();

		mAppliedThemeMode = ThemeMode.getMode(this);
		updateUpNext();

		IntentFilter coverFilter = new IntentFilter(AioTools.ACTION_COVER_CHANGED);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			registerReceiver(mCoverReceiver, coverFilter, Context.RECEIVER_NOT_EXPORTED);
		} else {
			registerReceiver(mCoverReceiver, coverFilter);
		}
	}

	@Override
	public void onStart()
	{
		super.onStart();
		SharedPreferences settings = SharedPrefHelper.getSettings(this);
		mCoverPressAction = Action.getAction(settings, PrefKeys.COVER_PRESS_ACTION, PrefDefaults.COVER_PRESS_ACTION);
		mCoverLongPressAction = Action.getAction(settings, PrefKeys.COVER_LONGPRESS_ACTION, PrefDefaults.COVER_LONGPRESS_ACTION);
	}

	private void applyInsets() {
		ViewCompat.setOnApplyWindowInsetsListener(mRoot, (v, insets) -> {
			Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
			Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
			int bottom = Math.max(bars.bottom, ime.bottom);
			mRoot.setPadding(bars.left, 0, bars.right, 0);
			ViewGroup.LayoutParams sp = mStatusSpacer.getLayoutParams();
			if (sp.height != bars.top) {
				sp.height = bars.top;
				mStatusSpacer.setLayoutParams(sp);
			}
			mBottomNav.setPadding(0, dp(mBottomNav, 6), 0, dp(mBottomNav, 6) + bottom);
			if (mAioPanel != null) {
				mAioPanel.setPadding(0, bars.top, 0, bottom);
			}
			if (mQueueCard != null) {
				mQueueCard.setPadding(0, 0, 0, bottom);
			}
			return insets;
		});
		ViewCompat.requestApplyInsets(mRoot);
	}

	/**
	 * Applies the current four-mode theme palette (Follow system / Light /
	 * Dark / AMOLED) to every element of the Now Playing page.
	 */
	private void applyThemePalette() {
		final int bg = ThemeMode.background(this);
		final int drawer = ThemeMode.drawerBackground(this);
		final int primary = ThemeMode.textPrimary(this);
		final int secondary = ThemeMode.textSecondary(this);
		final int muted = ThemeMode.textMuted(this);
		final int iconInactive = ThemeMode.iconInactive(this);
		final int divider = ThemeMode.divider(this);
		final int card = ThemeMode.cardBackground(this);
		final int accent = ThemeMode.ACCENT;

		mRoot.setBackgroundColor(bg);
		mTopTitle.setTextColor(primary);
		mOverflowButton.setColorFilter(primary);

		// Cover placeholder + rounded outline
		View cover = mCoverView;
		if (cover != null) {
			GradientDrawable coverBg = new GradientDrawable();
			coverBg.setColor(card);
			coverBg.setCornerRadius(dp(cover, 16));
			cover.setBackground(coverBg);
		}

		mTitle.setTextColor(primary);
		mSubtitle.setTextColor(secondary);

		// Seek bar
		if (mSeekBar != null) {
			mSeekBar.setProgressTintList(ColorStateList.valueOf(accent));
			mSeekBar.setProgressBackgroundTintList(ColorStateList.valueOf(ThemeMode.track(this)));
			mSeekBar.setThumbTintList(ColorStateList.valueOf(accent));
		}
		if (mElapsedView != null) mElapsedView.setTextColor(secondary);
		if (mDurationView != null) mDurationView.setTextColor(secondary);

		// Controls: left repeat toggle, prev, play (teal circle), next, heart
		ImageView end = (ImageView) findViewById(R.id.end_action);
		if (end != null) end.setColorFilter(primary);
		ImageView prev = (ImageView) findViewById(R.id.previous);
		if (prev != null) prev.setColorFilter(primary);
		ImageView next = (ImageView) findViewById(R.id.next);
		if (next != null) next.setColorFilter(primary);
		if (mPlayPauseButton != null) {
			GradientDrawable circle = new GradientDrawable();
			circle.setShape(GradientDrawable.OVAL);
			circle.setColor(accent);
			mPlayPauseButton.setBackground(circle);
			mPlayPauseButton.setImageResource((mState & PlaybackService.FLAG_PLAYING) == 0
				? R.drawable.aio_ic_play_arrow : R.drawable.aio_ic_pause);
		}
		updateRepeatTint();

		// Favorite heart
		mFavoriteButton.setImageResource(mFavoriteOn ? R.drawable.aio_ic_heart_filled : R.drawable.aio_ic_heart_outline);
		mFavoriteButton.setColorFilter(mFavoriteOn ? accent : secondary);

		// Lyrics preview card
		GradientDrawable cardBg = new GradientDrawable();
		cardBg.setColor(card);
		cardBg.setCornerRadius(dp(mLyricsPreview, 16));
		mLyricsPreview.setBackground(cardBg);
		applyPreviewLineStyles();

		// Up next
		mUpNextText.setTextColor(secondary);
		ImageView chevron = (ImageView) findViewById(R.id.aio_queue_chevron);
		if (chevron != null) chevron.setColorFilter(secondary);

		// Bottom navigation bar: transparent, icons only (active icon in teal)
		for (int i = 0; i < NAV_IDS.length; i++) {
			ImageView icon = (ImageView) findViewById(NAV_ICON_IDS[i]);
			boolean active = (i == 0); // Now Playing is always "Home"
			icon.setColorFilter(active ? accent : iconInactive);
		}

		// Lyrics full-screen panel
		if (mAioPanel != null) {
			mAioPanel.setBackgroundColor(bg);
			if (mAioNpTitle != null) mAioNpTitle.setTextColor(primary);
			if (mAioNpStatus != null) mAioNpStatus.setTextColor(secondary);
		}

		// Queue bottom sheet
		GradientDrawable queueBg = new GradientDrawable();
		queueBg.setColor(drawer);
		float r = dp(mQueueCard, 22);
		queueBg.setCornerRadii(new float[] { r, r, r, r, 0, 0, 0, 0 });
		mQueueCard.setBackground(queueBg);
		mQueueDivider.setBackgroundColor(divider);
		mQueueTitle.setTextColor(primary);
		mQueueClose.setColorFilter(secondary);

		// Dialog colours / system bar icon polarity follow the theme.
		ThemeMode.applySystemBarIcons(this);
	}

	private void updateRepeatTint() {
		// teal while any shuffle mode is on
		ImageButton shuffle = (ImageButton) findViewById(R.id.aio_shuffle);
		if (shuffle != null) {
			shuffle.setColorFilter(PlaybackService.shuffleMode(mState) > 0 ? ThemeMode.ACCENT : ThemeMode.textSecondary(this));
		}
		ImageView end = (ImageView) findViewById(R.id.end_action);
		if (end == null) return;
		int finish = PlaybackService.finishAction(mState);
		boolean active = finish != SongTimeline.FINISH_STOP;
		end.setImageResource(AIO_FINISH_ICONS[finish]);
		end.setColorFilter(active ? ThemeMode.ACCENT : ThemeMode.textSecondary(this));
	}

	private void updateFavoriteState(boolean found) {
		mFavoriteOn = found;
		if (mFavoriteButton != null) {
			mFavoriteButton.setImageResource(found ? R.drawable.aio_ic_heart_filled : R.drawable.aio_ic_heart_outline);
			mFavoriteButton.setColorFilter(found ? ThemeMode.ACCENT : ThemeMode.textSecondary(this));
			mFavoriteButton.setContentDescription(getString(found ? R.string.remove_from_favorites : R.string.add_to_favorites));
		}
	}

	private void onNavClick(int index) {
		switch (index) {
			case 0: // Home: close any open drawer/overlay and show Now Playing
				if (mAioLyricsVisible) hideLyricsPanel();
				closeQueueSheet();
				break;
			case 1:
				openLibrarySheet(MediaUtils.TYPE_SONG, null);
				break;
			case 2:
				openLibrarySheet(MediaUtils.TYPE_ALBUM, null);
				break;
			case 3:
				openLibrarySheet(MediaUtils.TYPE_ARTIST, null);
				break;
			case 4:
				openLibrarySheet(MediaUtils.TYPE_PLAYLIST, null);
				break;
		}
	}

	private void openLibrarySheet(int tabType, String folder) {
		Intent intent = new Intent(this, LibrarySheetActivity.class);
		intent.putExtra(LibraryActivity.EXTRA_SHEET, true);
		intent.putExtra(LibraryActivity.EXTRA_SHEET_TAB, tabType);
		if (folder != null) {
			intent.putExtra("type", MediaUtils.TYPE_FILE);
			intent.putExtra("folder", folder);
		}
		startActivity(intent);
	}

	/**
	 * Hide the message overlay, if it exists.
	 */
	private void hideMessageOverlay()
	{
		if (mOverlayText != null)
			mOverlayText.setVisibility(View.GONE);
	}

	/**
	 * Show some text in a message overlay.
	 *
	 * @param text Resource id of the text to show.
	 */
	private void showOverlayMessage(int text)
	{
		if (mOverlayText == null) {
			TextView view = new TextView(this);
			// This will be drawn on top of all other controls, so we flood this view
			// with a non-alpha color
			view.setBackgroundColor(ThemeHelper.fetchThemeColor(this, android.R.attr.colorBackground));
			view.setGravity(Gravity.CENTER);
			view.setPadding(25, 25, 25, 25);
			// Make the view clickable so it eats touch events
			view.setClickable(true);
			view.setOnClickListener(this);
			addContentView(view,
					new ViewGroup.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
							LinearLayout.LayoutParams.MATCH_PARENT));
			mOverlayText = view;
		} else {
			mOverlayText.setVisibility(View.VISIBLE);
		}

		mOverlayText.setText(text);
	}

	@Override
	protected void onStateChange(int state, int toggled)
	{
		super.onStateChange(state, toggled);
		// Replace the legacy circled PNG icons with the flat Material vectors.
		if (mPlayPauseButton != null) {
			mPlayPauseButton.setImageResource((state & PlaybackService.FLAG_PLAYING) == 0
				? R.drawable.aio_ic_play_arrow : R.drawable.aio_ic_pause);
		}
		updateRepeatTint();
		if ((toggled & PlaybackService.FLAG_PLAYING) != 0) {
			schedulePreviewTick();
		}

		if ((toggled & (PlaybackService.FLAG_NO_MEDIA|PlaybackService.FLAG_EMPTY_QUEUE)) != 0) {
			if ((state & PlaybackService.FLAG_NO_MEDIA) != 0) {
				showOverlayMessage(R.string.no_songs);
			} else if ((state & PlaybackService.FLAG_EMPTY_QUEUE) != 0) {
				showOverlayMessage(R.string.empty_queue);
			} else {
				hideMessageOverlay();
			}
		}
	}

	@Override
	protected void onSongChange(Song song) {
		if (mTitle != null) {
			if (song == null) {
				mTitle.setText(null);
				mSubtitle.setText(null);
			} else {
				mTitle.setText(song.title);
				mSubtitle.setText(buildSubtitle(song));
			}
		}

		mCurrentSong = song;

		if (mAioPanel != null) {
			mAioNpTitle.setText(song == null ? "" : song.title);
			if (mAioLyricsVisible) {
				loadNowPlayingLyrics(song);
			}
		}

		loadLyricsPreview(song);
		updateUpNext();

		mHandler.sendEmptyMessage(MSG_LOAD_FAVOURITE_INFO);

		super.onSongChange(song);
	}

	private String buildSubtitle(Song song) {
		String artist = song.artist;
		String album = song.album;
		boolean hasArtist = artist != null && artist.trim().length() > 0 && !"<unknown>".equals(artist);
		boolean hasAlbum = album != null && album.trim().length() > 0 && !"<unknown>".equals(album);
		if (hasArtist && hasAlbum) {
			return artist + " • " + album;
		}
		if (hasArtist) return artist;
		if (hasAlbum) return album;
		return "";
	}

	@Override
	public void onPositionInfoChanged()
	{
	}

	@Override
	public void onTimelineChanged() {
		// Timeline callbacks can arrive from a service/worker thread; the
		// "Up next" label is a View and must be touched on the main thread.
		runOnUiThread(new Runnable() {
			@Override
			public void run() {
				updateUpNext();
			}
		});
	}

	private void updateUpNext() {
		if (mUpNextText == null) return;
		String nextTitle = null;
		if (PlaybackService.hasInstance()) {
			try {
				Song next = PlaybackService.get(this).getSong(1);
				if (next != null && next.title != null && next.title.trim().length() > 0) {
					nextTitle = next.title;
				}
			} catch (Throwable ignored) {
			}
		}
		if (nextTitle == null) {
			mUpNextText.setText(R.string.aio_up_next_none);
		} else {
			mUpNextText.setText(getString(R.string.aio_up_next, nextTitle));
		}
	}

	// ------------------------------------------------------------------
	// Live lyrics preview card: scrollable list of all lines.
	// Synced lyrics auto-scroll to the active line; plain (unsynced) lyrics
	// can be rolled freely by hand. A tap (without dragging) still opens the
	// full-screen lyrics panel.
	// ------------------------------------------------------------------

	private void showLyricsPreviewEmpty() {
		mPreviewDoc = null;
		mPreviewIndex = -2;
		mPreviewActiveLine = -1;
		if (mLyricsPreview != null) {
			mLyricsPreview.setVisibility(View.GONE);
		}
		mUiHandler.removeMessages(MSG_PREVIEW_TICK);
	}

	private void loadLyricsPreview(final Song song) {
		mPreviewDoc = null;
		mPreviewIndex = -2;
		mPreviewActiveLine = -1;
		mPreviewPath = song == null ? null : song.path;
		if (mLyricsPreview == null) return;
		mLyricsPreview.setVisibility(View.GONE);
		if (song == null || song.path == null) {
			return;
		}
		final String path = song.path;
		mAioExec.execute(new Runnable() {
			@Override
			public void run() {
				final File f = new File(path);
				LocalLyrics.Result res = f.exists() ? LocalLyrics.load(f) : null;
				final LrcParser.Document doc = res == null ? null : LrcParser.parse(res.text);
				mUiHandler.post(new Runnable() {
					@Override
					public void run() {
						if (isFinishing() || isDestroyed()) return;
						if (mCurrentSong == null || mCurrentSong.path == null || !path.equals(mCurrentSong.path)) return;
						applyLyricsPreview(doc);
					}
				});
			}
		});
	}

	/**
	 * Wires the preview card's ScrollView: vertical drags scroll the lyrics
	 * smoothly (pausing auto-scroll for a moment), a plain tap opens the
	 * full-screen lyrics panel.
	 */
	private void setupLyricsPreviewScroll() {
		if (mLpScroll == null) return;
		final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
		mLpScroll.setOnTouchListener(new View.OnTouchListener() {
			private float mDownX, mDownY;
			private boolean mMoved;

			@Override
			public boolean onTouch(View v, MotionEvent ev) {
				switch (ev.getActionMasked()) {
					case MotionEvent.ACTION_DOWN:
						mDownX = ev.getX();
						mDownY = ev.getY();
						mMoved = false;
						break;
					case MotionEvent.ACTION_MOVE:
						if (!mMoved && (Math.abs(ev.getY() - mDownY) > slop || Math.abs(ev.getX() - mDownX) > slop)) {
							mMoved = true;
						}
						if (mMoved) {
							mPreviewUserScrollAt = System.currentTimeMillis();
						}
						break;
					case MotionEvent.ACTION_UP:
						if (mMoved) {
							mPreviewUserScrollAt = System.currentTimeMillis();
						} else {
							showLyricsPanel();
						}
						break;
					case MotionEvent.ACTION_CANCEL:
						if (mMoved) {
							mPreviewUserScrollAt = System.currentTimeMillis();
						}
						break;
				}
				// Let the ScrollView handle the gesture itself.
				return false;
			}
		});
	}

	private void applyLyricsPreview(LrcParser.Document doc) {
		if (doc == null || doc.isEmpty()) {
			showLyricsPreviewEmpty();
			return;
		}
		mPreviewDoc = doc;
		mPreviewIndex = -2;
		mPreviewActiveLine = -1;
		mPreviewUserScrollAt = 0;
		mLyricsPreview.setVisibility(View.VISIBLE);
		buildPreviewLines(doc);
		if (doc.synced) {
			updateLyricsPreviewAt(currentPlaybackPosition());
			schedulePreviewTick();
		} else {
			// Plain (unsynced) lyrics: every line lives in the small
			// scrollable card so the user can roll through the whole song.
			if (mLpScroll != null) mLpScroll.scrollTo(0, 0);
		}
	}

	/**
	 * (Re)creates one centred TextView per lyric line inside the preview
	 * ScrollView. Synced lyrics keep empty timed lines as a "♪" placeholder;
	 * plain lyrics skip blank lines.
	 */
	private void buildPreviewLines(LrcParser.Document doc) {
		if (mLpLines == null) return;
		mLpLines.removeAllViews();
		mPreviewLineViews.clear();
		final int padV = Math.round(3 * getResources().getDisplayMetrics().density);
		for (int i = 0; i < doc.lines.size(); i++) {
			String t = doc.lines.get(i).text;
			boolean blank = t == null || t.trim().isEmpty();
			if (!doc.synced && blank) continue;
			TextView tv = new TextView(this);
			tv.setText(blank ? "♪" : t.trim());
			tv.setGravity(Gravity.CENTER);
			tv.setLayoutParams(new LinearLayout.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			tv.setPadding(0, padV, 0, padV);
			tv.setLineSpacing(0f, 1.12f);
			tv.setSingleLine(false);
			mLpLines.addView(tv);
			mPreviewLineViews.add(tv);
		}
		applyPreviewLineStyles();
	}

	private void applyPreviewLineStyles() {
		final int primary = ThemeMode.textPrimary(this);
		final int secondary = ThemeMode.textSecondary(this);
		final int muted = ThemeMode.textMuted(this);
		final boolean synced = mPreviewDoc != null && mPreviewDoc.synced;
		for (int i = 0; i < mPreviewLineViews.size(); i++) {
			TextView tv = mPreviewLineViews.get(i);
			if (!synced) {
				tv.setTextColor(secondary);
				tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
				tv.setTypeface(null, Typeface.NORMAL);
			} else if (i == mPreviewActiveLine) {
				tv.setTextColor(primary);
				tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
				tv.setTypeface(null, Typeface.BOLD);
			} else {
				tv.setTextColor(muted);
				tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
				tv.setTypeface(null, Typeface.NORMAL);
			}
		}
	}

	private long currentPlaybackPosition() {
		if (!PlaybackService.hasInstance()) return 0;
		try {
			return PlaybackService.get(this).getPosition();
		} catch (Throwable t) {
			return 0;
		}
	}

	private void updateLyricsPreviewAt(long positionMs) {
		LrcParser.Document doc = mPreviewDoc;
		if (doc == null || !doc.synced) return;
		final List<LrcParser.Line> lines = doc.lines;
		int active = -1;
		for (int i = 0; i < lines.size(); i++) {
			if (lines.get(i).timeMs <= positionMs) {
				active = i;
			} else {
				break;
			}
		}
		if (active == mPreviewIndex) return;
		mPreviewIndex = active;
		mPreviewActiveLine = active;
		applyPreviewLineStyles();
		// Keep auto-centring unless the user scrolled by hand just now.
		if (System.currentTimeMillis() - mPreviewUserScrollAt > 3000) {
			scrollPreviewToLine(active);
		}
	}

	private void scrollPreviewToLine(final int lineIndex) {
		if (mLpScroll == null || mLpLines == null) return;
		mLpScroll.post(new Runnable() {
			@Override
			public void run() {
				if (lineIndex < 0 || lineIndex >= mLpLines.getChildCount()) {
					if (mLpScroll != null) mLpScroll.smoothScrollTo(0, 0);
					return;
				}
				View child = mLpLines.getChildAt(lineIndex);
				int h = mLpScroll.getHeight();
				if (h <= 0 || child == null) return;
				int y = child.getTop() - (h - child.getHeight()) / 2;
				if (y < 0) y = 0;
				mLpScroll.smoothScrollTo(0, y);
			}
		});
	}

	private void schedulePreviewTick() {
		mUiHandler.removeMessages(MSG_PREVIEW_TICK);
		if (mPreviewDoc != null && mPreviewDoc.synced && (mState & PlaybackService.FLAG_PLAYING) != 0) {
			mUiHandler.sendEmptyMessageDelayed(MSG_PREVIEW_TICK, 250);
		}
	}

	private void updateLyricsPreviewTick() {
		if (mPreviewDoc != null && mPreviewDoc.synced) {
			updateLyricsPreviewAt(currentPlaybackPosition());
		}
		schedulePreviewTick();
	}

	// ------------------------------------------------------------------
	// Playback queue bottom sheet
	// ------------------------------------------------------------------

	private void openQueueSheet() {
		if (mQueueOverlay == null) return;
		if (!mQueueFragmentAdded) {
			mQueueFragmentAdded = true;
			getFragmentManager().beginTransaction()
				.replace(R.id.aio_queue_container, new ShowQueueFragment())
				.commitAllowingStateLoss();
		}
		if (mQueueOverlay.getVisibility() == View.VISIBLE) return;
		mQueueOverlay.setVisibility(View.VISIBLE);
		mQueueScrim.setAlpha(0f);
		mQueueScrim.animate().alpha(1f).setDuration(220).start();
		mQueueCard.post(new Runnable() {
			@Override
			public void run() {
				mQueueCard.setTranslationY(mQueueCard.getHeight());
				mQueueCard.animate().translationY(0f).setDuration(240).start();
			}
		});
	}

	private void closeQueueSheet() {
		if (mQueueOverlay == null || mQueueOverlay.getVisibility() != View.VISIBLE) return;
		mQueueScrim.animate().alpha(0f).setDuration(180).start();
		mQueueCard.animate().translationY(mQueueCard.getHeight()).setDuration(200)
			.withEndAction(new Runnable() {
				@Override
				public void run() {
					mQueueOverlay.setVisibility(View.GONE);
				}
			}).start();
	}

	private boolean isQueueSheetOpen() {
		return mQueueOverlay != null && mQueueOverlay.getVisibility() == View.VISIBLE;
	}

	// ------------------------------------------------------------------
	// Overflow menu (custom, since the ActionBar is hidden)
	// ------------------------------------------------------------------

	private void showOverflowMenu() {
		final Song song = mCurrentSong;
		LinearLayout sheet = new LinearLayout(this);
		sheet.setOrientation(LinearLayout.VERTICAL);
		int pad = dp(16);
		sheet.setPadding(pad, pad, pad, pad);
		ScrollView scroll = new ScrollView(this);
		scroll.addView(sheet);
		final AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll).create();

		if (song != null) {
			addHeading(sheet, song.title + "\n" + song.artist, 17);
			addGroup(sheet, dialog, R.string.aio_group_add,
				new int[] {R.string.add_to_playlist, R.string.enqueue_current_album, R.string.enqueue_current_artist, R.string.enqueue_current_genre},
				new int[] {MENU_ADD_TO_PLAYLIST, MENU_ENQUEUE_ALBUM, MENU_ENQUEUE_ARTIST, MENU_ENQUEUE_GENRE});
			addGroup(sheet, dialog, R.string.aio_group_goto,
				new int[] {R.string.more_from_album, R.string.more_from_artist, R.string.aio_more_genre, R.string.aio_more_folder},
				new int[] {MENU_MORE_ALBUM, MENU_MORE_ARTIST, MENU_MORE_GENRE, MENU_MORE_FOLDER});
			addGroup(sheet, dialog, R.string.aio_group_edit,
				new int[] {R.string.aio_tag_editor, R.string.aio_fetch_lyrics, R.string.aio_fetch_cover, R.string.aio_fetch_metadata},
				new int[] {MENU_TAG_EDITOR, MENU_FETCH_LYRICS, MENU_FETCH_COVER, MENU_FETCH_METADATA});
		}
		addGroup(sheet, dialog, R.string.aio_group_queue,
			new int[] {R.string.show_queue, R.string.save_as_playlist, R.string.jump_to_time, R.string.dequeue_rest, R.string.empty_the_queue, R.string.share},
			new int[] {MENU_SHOW_QUEUE, MENU_SAVE_QUEUE, MENU_JUMP_TO_TIME, MENU_CLEAR_QUEUE, MENU_EMPTY_QUEUE, MENU_SHARE});
		addGroup(sheet, dialog, R.string.aio_group_app,
			new int[] {R.string.aio_menu_library, R.string.aio_menu_files, R.string.aio_menu_search_library, R.string.equalizer, R.string.settings},
			new int[] {MENU_OPEN_LIBRARY, MENU_OPEN_FILES, MENU_SEARCH_LIBRARY, MENU_EQUALIZER, MENU_PREFS});
		addMenuItem(sheet, dialog, getString(R.string.aio_menu_theme,
			getString(ThemeMode.labelRes(ThemeMode.getMode(this)))), MENU_THEME_MODE);
		if (song != null) {
			addMenuItem(sheet, dialog, getString(R.string.delete), MENU_DELETE).setTextColor(0xFFE5534B);
		}

		dialog.show();
		dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);
		dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
			android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
	}

	private int dp(int value) {
		return Math.round(value * getResources().getDisplayMetrics().density);
	}

	private TextView addHeading(LinearLayout parent, String text, int sp) {
		TextView view = new TextView(this);
		view.setText(text);
		view.setTextSize(sp);
		view.setTypeface(null, android.graphics.Typeface.BOLD);
		view.setPadding(dp(8), dp(12), dp(8), dp(4));
		parent.addView(view);
		return view;
	}

	private TextView addMenuItem(LinearLayout parent, final AlertDialog dialog, String label, final int id) {
		TextView view = new TextView(this);
		view.setText(label);
		view.setTextSize(15);
		view.setMinHeight(dp(48));
		view.setGravity(android.view.Gravity.CENTER_VERTICAL);
		view.setPadding(dp(8), dp(4), dp(8), dp(4));
		android.util.TypedValue bg = new android.util.TypedValue();
		getTheme().resolveAttribute(android.R.attr.selectableItemBackground, bg, true);
		view.setBackgroundResource(bg.resourceId);
		view.setOnClickListener(new View.OnClickListener() {
			@Override
			public void onClick(View v) {
				dialog.dismiss();
				dispatchFullMenu(id);
			}
		});
		parent.addView(view, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
		if (parent.getOrientation() == LinearLayout.VERTICAL) {
			view.getLayoutParams().width = LinearLayout.LayoutParams.MATCH_PARENT;
			((LinearLayout.LayoutParams) view.getLayoutParams()).weight = 0;
		}
		return view;
	}

	/** Adds a titled group, two actions per row. */
	private void addGroup(LinearLayout parent, AlertDialog dialog, int title, int[] labels, int[] ids) {
		addHeading(parent, getString(title), 13).setTextColor(0xFF26A69A);
		LinearLayout row = null;
		for (int i = 0; i < ids.length; i++) {
			if (i % 2 == 0) {
				row = new LinearLayout(this);
				parent.addView(row);
			}
			addMenuItem(row, dialog, getString(labels[i]), ids[i]);
		}
	}

	private void showThemeDialog() {
		final String[] items = new String[THEME_MODES.length];
		int checked = 0;
		int current = ThemeMode.getMode(this);
		for (int i = 0; i < THEME_MODES.length; i++) {
			items[i] = getString(ThemeMode.labelRes(THEME_MODES[i]));
			if (THEME_MODES[i] == current) checked = i;
		}
		new AlertDialog.Builder(this)
			.setTitle(R.string.aio_theme_dialog_title)
			.setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
				@Override
				public void onClick(DialogInterface dialog, int which) {
					dialog.dismiss();
					int mode = THEME_MODES[which];
					if (mode != ThemeMode.getMode(FullPlaybackActivity.this)) {
						ThemeMode.setMode(FullPlaybackActivity.this, mode);
						recreate();
					}
				}
			})
			.setNegativeButton(android.R.string.cancel, null)
			.show();
	}

	private void showShuffleDialog() {
		final String[] items = new String[SHUFFLE_LABELS.length];
		for (int i = 0; i < SHUFFLE_LABELS.length; i++) items[i] = getString(SHUFFLE_LABELS[i]);
		int current = PlaybackService.shuffleMode(mState);
		new AlertDialog.Builder(this)
			.setTitle(R.string.aio_shuffle_dialog_title)
			.setSingleChoiceItems(items, current, new DialogInterface.OnClickListener() {
				@Override
				public void onClick(DialogInterface dialog, int which) {
					dialog.dismiss();
					setState(PlaybackService.get(FullPlaybackActivity.this).setShuffleMode(which));
				}
			})
			.setNegativeButton(android.R.string.cancel, null)
			.show();
	}

	private void showRepeatDialog() {
		final String[] items = new String[FINISH_LABELS.length];
		for (int i = 0; i < FINISH_LABELS.length; i++) items[i] = getString(FINISH_LABELS[i]);
		int current = PlaybackService.finishAction(mState);
		new AlertDialog.Builder(this)
			.setTitle(R.string.aio_repeat_dialog_title)
			.setSingleChoiceItems(items, current, new DialogInterface.OnClickListener() {
				@Override
				public void onClick(DialogInterface dialog, int which) {
					dialog.dismiss();
					setState(PlaybackService.get(FullPlaybackActivity.this).setFinishAction(which));
				}
			})
			.setNegativeButton(android.R.string.cancel, null)
			.show();
	}

	/**
	 * Dispatches every overflow action by menu id.
	 */
	private boolean dispatchFullMenu(int id) {
		final Song song = mCurrentSong;
		switch (id) {
		case android.R.id.home:
			openLibrary(null, -1);
			break;
		case MENU_OPEN_LIBRARY:
			openLibrary(null, -1);
			break;
		case MENU_OPEN_FILES:
			openLibrarySheet(MediaUtils.TYPE_FILE, null);
			break;
		case MENU_SEARCH_LIBRARY: {
			Intent intent = new Intent(this, LibrarySheetActivity.class);
			intent.putExtra(LibraryActivity.EXTRA_SHEET, true);
			intent.putExtra("launch_search", true);
			startActivity(intent);
			break;
		}
		case MENU_THEME_MODE:
			showThemeDialog();
			break;
		case MENU_SHUFFLE_MODE:
			showShuffleDialog();
			break;
		case MENU_REPEAT_MODE:
			showRepeatDialog();
			break;
		case MENU_MORE_ALBUM:
			openLibrary(song, MediaUtils.TYPE_ALBUM);
			break;
		case MENU_MORE_ARTIST:
			openLibrary(song, MediaUtils.TYPE_ARTIST);
			break;
		case MENU_MORE_GENRE:
			openLibrary(song, MediaUtils.TYPE_GENRE);
			break;
		case MENU_MORE_FOLDER:
			openLibrary(song, MediaUtils.TYPE_FILE);
			break;
		case MENU_ENQUEUE_ALBUM:
			if (song != null) PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_ALBUM);
			break;
		case MENU_ENQUEUE_ARTIST:
			if (song != null) PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_ARTIST);
			break;
		case MENU_ENQUEUE_GENRE:
			if (song != null) PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_GENRE);
			break;
		case MENU_SONG_FAVORITE:
			toggleFavorite();
			break;
		case MENU_ADD_TO_PLAYLIST:
			if (song != null) {
				Intent intent = new Intent();
				intent.putExtra("type", MediaUtils.TYPE_SONG);
				intent.putExtra("id", song.id);
				PlaylistDialog dialog = PlaylistDialog.newInstance(this, intent, null, song);
				dialog.show(getFragmentManager(), "PlaylistDialog");
			}
			break;
		case MENU_SHARE:
			if (song != null)
				MediaUtils.shareMedia(this, song);
			break;
		case MENU_DELETE:
			if (song != null) {
				String delete_message = getString(R.string.delete_file, song.title);
				AlertDialog.Builder dialog = new AlertDialog.Builder(this);
				dialog.setTitle(R.string.delete);
				dialog.setMessage(delete_message)
					.setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int which) {
							Intent intent = new Intent();
							intent.putExtra(LibraryAdapter.DATA_TYPE, MediaUtils.TYPE_SONG);
							intent.putExtra(LibraryAdapter.DATA_ID, song.id);
							mHandler.sendMessage(mHandler.obtainMessage(MSG_DELETE, intent));
						}
					})
					.setNegativeButton(android.R.string.cancel, null);
				dialog.create().show();
			}
			break;
		case MENU_SHOW_QUEUE:
			openQueueSheet();
			break;
		case MENU_HIDE_QUEUE:
			closeQueueSheet();
			break;
		case MENU_CLEAR_QUEUE:
			PlaybackService.get(this).clearQueue();
			break;
		case MENU_EMPTY_QUEUE:
			PlaybackService.get(this).emptyQueue();
			break;
		case MENU_SAVE_QUEUE: {
			PlaylistDialog dialog = PlaylistDialog.newInstance(this, null, null);
			dialog.show(getFragmentManager(), "PlaylistDialog");
			break;
		}
		case MENU_JUMP_TO_TIME:
			JumpToTimeDialog.show(getFragmentManager());
			break;
		case MENU_TAG_EDITOR:
			if (song != null) AioTools.openTagEditor(this, song);
			break;
		case MENU_FETCH_LYRICS:
			if (song != null) AioTools.openLyrics(this, song, false);
			break;
		case MENU_FETCH_COVER:
			if (song != null) AioTools.openCoverPicker(this, song);
			break;
		case MENU_FETCH_METADATA:
			if (song != null) AioTools.openMetadata(this, song);
			break;
		case MENU_EQUALIZER: {
			int session = 0;
			if (PlaybackService.hasInstance()) {
				try {
					session = PlaybackService.get(this).getAudioSession();
				} catch (Throwable ignored) {
				}
			}
			try {
				Intent effects = new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
				effects.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
				effects.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session);
				startActivity(effects);
			} catch (Exception e) {
				Toast.makeText(this, R.string.equalizer, Toast.LENGTH_SHORT).show();
			}
			break;
		}
		case MENU_PREFS:
			startActivity(new Intent(this, PreferencesActivity.class));
			break;
		default:
			return false;
		}
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item)
	{
		if (dispatchFullMenu(item.getItemId())) {
			return true;
		}
		return super.onOptionsItemSelected(item);
	}

	@Override
	public boolean onSearchRequested()
	{
		Intent intent = new Intent(this, LibrarySheetActivity.class);
		intent.putExtra(LibraryActivity.EXTRA_SHEET, true);
		intent.putExtra("launch_search", true);
		startActivity(intent);
		return false;
	}

	@Override
	public boolean onKeyDown(int keyCode, KeyEvent event)
	{
		switch (keyCode) {
		case KeyEvent.KEYCODE_DPAD_RIGHT:
			shiftCurrentSong(SongTimeline.SHIFT_NEXT_SONG);
			findViewById(R.id.next).requestFocus();
			break;
		case KeyEvent.KEYCODE_DPAD_LEFT:
			shiftCurrentSong(SongTimeline.SHIFT_PREVIOUS_SONG);
			findViewById(R.id.previous).requestFocus();
			break;
		case KeyEvent.KEYCODE_SEARCH:
			onSearchRequested();
			break;
		default:
			return super.onKeyDown(keyCode, event);
		}
		return true;
	}

	/**
	 * Open the library as a bottom-sheet drawer over Now Playing, optionally
	 * focused on the given song and media type.
	 */
	@Override
	public void openLibrary(Song song, int type) {
		Intent intent = new Intent(this, LibrarySheetActivity.class);
		intent.putExtra(LibraryActivity.EXTRA_SHEET, true);
		int tab = -1;
		if (song != null) {
			long id = -1;
			String folder = null;
			switch (type) {
				case MediaUtils.TYPE_ARTIST:
					id = song.artistId;
					tab = MediaUtils.TYPE_ARTIST;
					break;
				case MediaUtils.TYPE_ALBUM:
					id = song.albumId;
					tab = MediaUtils.TYPE_ALBUM;
					break;
				case MediaUtils.TYPE_GENRE:
					id = MediaUtils.queryGenreForSong(this, song.id);
					tab = MediaUtils.TYPE_GENRE;
					break;
				case MediaUtils.TYPE_FILE:
					File file = new File(song.path);
					folder = file.getParent();
					tab = MediaUtils.TYPE_FILE;
					break;
				default:
					throw new IllegalArgumentException("Invalid media type " + type);
			}
			intent.putExtra("type", type);
			intent.putExtra("id", id);
			intent.putExtra("folder", folder);
		}
		if (tab != -1) {
			intent.putExtra(LibraryActivity.EXTRA_SHEET_TAB, tab);
		}
		startActivity(intent);
	}

	@Override
	public void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		setIntent(intent);
		if (intent != null && Intent.ACTION_MAIN.equals(intent.getAction())) {
			// Re-entered from the launcher icon, a widget or the notification:
			// always land on a clean Now Playing screen.
			if (mAioLyricsVisible) {
				hideLyricsPanel();
			}
			closeQueueSheet();
			// In case a LibraryActivity drawer was left open on top of this
			// task, close it so Now Playing is what the user sees.
			LibraryActivity.finishActiveSheet();
		}
	}

	@Override
	public void onBackPressed() {
		if (mAioLyricsVisible) {
			hideLyricsPanel();
			return;
		}
		if (isQueueSheetOpen()) {
			closeQueueSheet();
			return;
		}
		super.onBackPressed();
	}

	// ------------------------------------------------------------------
	// Worker-thread handler
	// ------------------------------------------------------------------

	private static final int MSG_LOAD_FAVOURITE_INFO = 14;
	private static final int MSG_COMMIT_FAVOURITE_INFO = 15;

	@Override
	public boolean handleMessage(Message message)
	{
		switch (message.what) {
		case MSG_NOTIFY_PLAYLIST_CHANGED: // triggers a fav-refresh
		case MSG_LOAD_FAVOURITE_INFO:
			if (mCurrentSong != null) {
				boolean found = Playlist.isInPlaylist(this, Playlist.getFavoritesId(this, false), mCurrentSong);
				mUiHandler.sendMessage(mUiHandler.obtainMessage(MSG_COMMIT_FAVOURITE_INFO, found));
			} else {
				mUiHandler.sendMessage(mUiHandler.obtainMessage(MSG_COMMIT_FAVOURITE_INFO, false));
			}
			break;
		case MSG_COMMIT_FAVOURITE_INFO:
			updateFavoriteState((Boolean) message.obj);
			break;
		case MSG_AIO_TICK:
			updateLyricsTick();
			break;
		case MSG_PREVIEW_TICK:
			updateLyricsPreviewTick();
			break;
		default:
			return super.handleMessage(message);
		}

		return true;
	}

	private void toggleFavorite() {
		if (mCurrentSong == null) return;
		long playlistId = Playlist.getFavoritesId(this, true);
		PlaylistTask playlistTask = new PlaylistTask(playlistId, getString(R.string.playlist_favorites));
		playlistTask.audioIds = new ArrayList<Long>();
		playlistTask.audioIds.add(mCurrentSong.id);
		int action = Playlist.isInPlaylist(this, playlistId, mCurrentSong) ? MSG_REMOVE_FROM_PLAYLIST : MSG_ADD_TO_PLAYLIST;
		mHandler.sendMessage(mHandler.obtainMessage(action, playlistTask));
	}

	@Override
	protected void performAction(Action action) {
		switch (action) {
			case ShowQueue:
				openQueueSheet();
				break;
			default:
				super.performAction(action);
		}
	}

	@Override
	public void onClick(View view)
	{
		if (view == mOverlayText && (mState & PlaybackService.FLAG_EMPTY_QUEUE) != 0) {
			setState(PlaybackService.get(this).setFinishAction(SongTimeline.FINISH_RANDOM));
		} else if (view == mCoverView) {
			if (mAioPanel != null && mCurrentSong != null && AioPrefs.tapCoverForLyrics(this)) {
				toggleLyricsPanel();
			} else {
				performAction(mCoverPressAction);
			}
		} else if (view.getId() == R.id.aio_overflow) {
			showOverflowMenu();
		} else if (view.getId() == R.id.aio_favorite) {
			toggleFavorite();
		} else if (view.getId() == R.id.aio_lyrics_preview) {
			showLyricsPanel();
		} else if (view.getId() == R.id.aio_up_next_row || view.getId() == R.id.aio_queue_chevron) {
			openQueueSheet();
		} else if (view.getId() == R.id.aio_queue_scrim || view.getId() == R.id.aio_queue_close) {
			closeQueueSheet();
		} else if (view.getId() == R.id.aio_np_back_thumb) {
			hideLyricsPanel();
		} else if (view.getId() == R.id.aio_np_search || view.getId() == R.id.aio_np_fetch) {
			if (mCurrentSong != null) {
				AioTools.openLyrics(this, mCurrentSong, true);
			}
		} else {
			super.onClick(view);
		}
	}

	@Override
	public boolean onLongClick(View view)
	{
		switch (view.getId()) {
		case R.id.cover_view:
			performAction(mCoverLongPressAction);
			break;
		default:
			return false;
		}

		return true;
	}

	// ------------------------------------------------------------------
	// Built-in synced lyrics panel (tap album art / preview to flip)
	// ------------------------------------------------------------------

	private void toggleLyricsPanel() {
		if (mAioLyricsVisible) {
			hideLyricsPanel();
		} else {
			showLyricsPanel();
		}
	}

	private void showLyricsPanel() {
		if (mAioPanel == null || mAioLyricsVisible) return;
		mAioLyricsVisible = true;
		mAioPanel.animate().cancel();
		mAioPanel.setAlpha(0f);
		mAioPanel.setVisibility(View.VISIBLE);
		mAioPanel.animate().alpha(1f).setDuration(180).start();
		loadNowPlayingLyrics(mCurrentSong);
		mUiHandler.removeMessages(MSG_AIO_TICK);
		mUiHandler.sendEmptyMessage(MSG_AIO_TICK);
	}

	private void hideLyricsPanel() {
		if (mAioPanel == null) return;
		mAioLyricsVisible = false;
		mUiHandler.removeMessages(MSG_AIO_TICK);
		mAioPanel.animate().cancel();
		mAioPanel.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
			@Override
			public void run() {
				if (!mAioLyricsVisible && mAioPanel != null) {
					mAioPanel.setVisibility(View.GONE);
				}
			}
		}).start();
	}

	private void loadNowPlayingLyrics(final Song song) {
		if (mAioPanel == null) return;
		mAioNpStatus.setText(R.string.aio_np_loading);
		mAioDoc = null;
		mAioNpLines.removeAllViews();
		mAioController.setLyrics(null, null);
		mAioBackThumb.setImageResource(R.drawable.fallback_cover);
		if (song == null || song.path == null) {
			showEmptyLyrics();
			return;
		}
		mAioNpEmpty.setVisibility(View.GONE);
		mAioNpScroll.setVisibility(View.VISIBLE);
		final String path = song.path;
		final String wantedTitle = song.title;
		mAioExec.execute(new Runnable() {
			@Override
			public void run() {
				final File f = new File(path);
				LocalLyrics.Result res = f.exists() ? LocalLyrics.load(f) : null;
				byte[] art = f.exists() ? LocalLyrics.loadArtwork(f) : null;
				final Bitmap thumb = LocalLyrics.decodeThumb(art, 160);
				final LrcParser.Document doc = res == null ? null : LrcParser.parse(res.text);
				final String label = res == null ? null : ("tag".equals(res.source) ? "Tag" : res.source);
				mUiHandler.post(new Runnable() {
					@Override
					public void run() {
						if (isFinishing() || isDestroyed()) return;
						if (mCurrentSong == null || mCurrentSong.path == null || !path.equals(mCurrentSong.path)) return;
						mAioNpTitle.setText(wantedTitle == null ? "" : wantedTitle);
						applyNowPlayingLyrics(doc, label, thumb);
					}
				});
			}
		});
	}

	private void showEmptyLyrics() {
		mAioNpStatus.setText("");
		mAioNpScroll.setVisibility(View.GONE);
		mAioNpEmpty.setVisibility(View.VISIBLE);
	}

	private void applyNowPlayingLyrics(LrcParser.Document doc, String label, Bitmap thumb) {
		if (thumb != null) {
			mAioBackThumb.setImageBitmap(thumb);
		} else {
			mAioBackThumb.setImageResource(R.drawable.fallback_cover);
		}
		if (doc == null || doc.isEmpty()) {
			mAioDoc = null;
			showEmptyLyrics();
			return;
		}
		mAioDoc = doc;
		mAioNpEmpty.setVisibility(View.GONE);
		mAioNpScroll.setVisibility(View.VISIBLE);
		String kind = getString(doc.synced ? R.string.aio_lyrics_synced : R.string.aio_lyrics_plain);
		mAioNpStatus.setText(label == null ? kind : (label + " · " + kind));
		mAioController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
		mAioController.setLyrics(doc, new SyncedLyricsController.SeekListener() {
			@Override
			public void onSeek(long timeMs) {
				seekNowPlaying(timeMs);
			}
		});
		final long pos = PlaybackService.hasInstance() ? PlaybackService.get(this).getPosition() : 0;
		mAioNpScroll.post(new Runnable() {
			@Override
			public void run() {
				mAioNpScroll.scrollTo(0, 0);
				mAioController.updatePosition(pos);
			}
		});
	}

	private void seekNowPlaying(long timeMs) {
		if (mCurrentSong == null || !PlaybackService.hasInstance()) {
			Toast.makeText(this, R.string.aio_lyrics_not_playing, Toast.LENGTH_SHORT).show();
			return;
		}
		try {
			PlaybackService service = PlaybackService.get(this);
			Song cur = service.getSong(0);
			if (cur == null || cur.path == null || !cur.path.equals(mCurrentSong.path)) {
				Toast.makeText(this, R.string.aio_lyrics_not_playing, Toast.LENGTH_SHORT).show();
				return;
			}
			service.seekToPosition((int) timeMs);
			mAioController.updatePosition(timeMs);
		} catch (Throwable t) {
			Toast.makeText(this, R.string.aio_lyrics_not_playing, Toast.LENGTH_SHORT).show();
		}
	}

	private void updateLyricsTick() {
		mUiHandler.removeMessages(MSG_AIO_TICK);
		if (!mAioLyricsVisible) return;
		if (mAioDoc != null && mAioDoc.synced && mCurrentSong != null && PlaybackService.hasInstance()) {
			try {
				PlaybackService service = PlaybackService.get(this);
				Song cur = service.getSong(0);
				if (cur != null && cur.path != null && cur.path.equals(mCurrentSong.path)) {
					mAioController.updatePosition(service.getPosition());
				}
			} catch (Throwable ignored) {
			}
		}
		mUiHandler.sendEmptyMessageDelayed(MSG_AIO_TICK, 250);
	}

	@Override
	public void onResume() {
		super.onResume();
		if (ThemeMode.getMode(this) != mAppliedThemeMode) {
			recreate();
			return;
		}
		if (mAioLyricsVisible && mAioController != null) {
			mAioController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
			mUiHandler.removeMessages(MSG_AIO_TICK);
			mUiHandler.sendEmptyMessage(MSG_AIO_TICK);
		}
		loadLyricsPreview(mCurrentSong);
		if (mAioLyricsVisible) loadNowPlayingLyrics(mCurrentSong);
		schedulePreviewTick();
		updateUpNext();
	}

	@Override
	public void onPause() {
		super.onPause();
		mUiHandler.removeMessages(MSG_AIO_TICK);
		mUiHandler.removeMessages(MSG_PREVIEW_TICK);
	}

	@Override
	public void onDestroy() {
		try {
			unregisterReceiver(mCoverReceiver);
		} catch (Throwable ignored) {
		}
		super.onDestroy();
		mAioExec.shutdownNow();
	}
}
