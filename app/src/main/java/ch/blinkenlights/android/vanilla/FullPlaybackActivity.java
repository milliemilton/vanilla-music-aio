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

import ch.blinkenlights.android.medialibrary.MediaMetadataExtractor;
import ch.blinkenlights.android.vanilla.aio.AioPrefs;
import ch.blinkenlights.android.vanilla.aio.AioTools;
import ch.blinkenlights.android.vanilla.aio.LocalLyrics;
import ch.blinkenlights.android.vanilla.aio.LrcParser;
import ch.blinkenlights.android.vanilla.aio.SyncedLyricsController;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Message;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.Bitmap;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;
import android.app.AlertDialog;
import android.content.DialogInterface;

/**
 * The primary playback screen with playback controls and large cover display.
 */
public class FullPlaybackActivity extends SlidingPlaybackActivity
	implements View.OnLongClickListener
{
	public static final int DISPLAY_INFO_OVERLAP = 0;
	public static final int DISPLAY_INFO_BELOW = 1;
	public static final int DISPLAY_INFO_WIDGETS = 2;

	private TextView mOverlayText;

	private TableLayout mInfoTable;
	private TextView mQueuePosView;

	private TextView mTitle;
	private TextView mAlbum;
	private TextView mArtist;

	/**
	 * True if the controls are visible (play, next, seek bar, etc).
	 */
	private boolean mControlsVisible;
	/**
	 * True if the extra info is visible.
	 */
	private boolean mExtraInfoVisible;

	/**
	 * The current display mode, which determines layout and cover render style.
	 */
	private int mDisplayMode;

	private Action mCoverPressAction;
	private Action mCoverLongPressAction;

	/**
	 * The currently playing song.
	 */
	private Song mCurrentSong;

	private String mGenre;
	private TextView mGenreView;
	private String mTrack;
	private TextView mTrackView;
	private String mYear;
	private TextView mYearView;
	private String mComposer;
	private TextView mComposerView;
	private String mPath;
	private TextView mPathView;
	private String mFormat;
	private TextView mFormatView;
	private String mReplayGain;
	private TextView mReplayGainView;
	private MenuItem mFavorites;

	// --- built-in synced lyrics panel (merged add-ons) ---
	private static final int MSG_AIO_TICK = 400;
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

	@Override
	public void onCreate(Bundle icicle)
	{
		ThemeHelper.setTheme(this, R.style.Playback);
		super.onCreate(icicle);

		// Now Playing is the launcher entry point, so ask for the media
		// permissions here on a fresh install instead of waiting for the
		// user to open the library.
		if (icicle == null && !PermissionRequestActivity.havePermissions(this)) {
			PermissionRequestActivity.requestPermissions(this, getIntent());
		}

		setTitle(R.string.playback_view);

		SharedPreferences settings = SharedPrefHelper.getSettings(this);
		int displayMode = Integer.parseInt(settings.getString(PrefKeys.DISPLAY_MODE, PrefDefaults.DISPLAY_MODE));
		mDisplayMode = displayMode;

		int layout = R.layout.full_playback;
		int coverStyle;

		switch (displayMode) {
		default:
			Log.w("VanillaMusic", "Invalid display mode given. Defaulting to widget mode.");
			// fall through
		case DISPLAY_INFO_WIDGETS:
			coverStyle = CoverBitmap.STYLE_NO_INFO;
			layout = R.layout.full_playback_alt;
			break;
		case DISPLAY_INFO_OVERLAP:
			coverStyle = CoverBitmap.STYLE_OVERLAPPING_BOX;
			break;
		case DISPLAY_INFO_BELOW:
			coverStyle = CoverBitmap.STYLE_INFO_BELOW;
			break;
		}

		setContentView(layout);

		CoverView coverView = (CoverView)findViewById(R.id.cover_view);
		coverView.setup(mLooper, this, coverStyle);
		coverView.setOnClickListener(this);
		coverView.setOnLongClickListener(this);
		mCoverView = coverView;

		mAioPanel = findViewById(R.id.aio_np_panel);
		if (mAioPanel != null) {
			mAioBackThumb = (ImageView)mAioPanel.findViewById(R.id.aio_np_back_thumb);
			mAioNpTitle = (TextView)mAioPanel.findViewById(R.id.aio_np_title);
			mAioNpStatus = (TextView)mAioPanel.findViewById(R.id.aio_np_status);
			mAioNpScroll = (ScrollView)mAioPanel.findViewById(R.id.aio_np_scroll);
			mAioNpLines = (LinearLayout)mAioPanel.findViewById(R.id.aio_np_lines);
			mAioNpEmpty = mAioPanel.findViewById(R.id.aio_np_empty);
			mAioBackThumb.setOnClickListener(this);
			mAioPanel.findViewById(R.id.aio_np_search).setOnClickListener(this);
			mAioPanel.findViewById(R.id.aio_np_fetch).setOnClickListener(this);
			mAioController = new SyncedLyricsController(mAioNpScroll, mAioNpLines);
			mAioController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
		}

		TableLayout table = (TableLayout)findViewById(R.id.info_table);
		if (table != null) {
			table.setOnClickListener(this);
			table.setOnLongClickListener(this);
			mInfoTable = table;
		}

		mTitle = (TextView)findViewById(R.id.title);
		mAlbum = (TextView)findViewById(R.id.album);
		mArtist = (TextView)findViewById(R.id.artist);

		mQueuePosView = (TextView)findViewById(R.id.queue_pos);

		mGenreView = (TextView)findViewById(R.id.genre);
		mTrackView = (TextView)findViewById(R.id.track);
		mYearView = (TextView)findViewById(R.id.year);
		mComposerView = (TextView)findViewById(R.id.composer);
		mPathView = (TextView)findViewById(R.id.path);
		mFormatView = (TextView)findViewById(R.id.format);
		mReplayGainView = (TextView)findViewById(R.id.replaygain);

		bindControlButtons();

		setControlsVisible(settings.getBoolean(PrefKeys.VISIBLE_CONTROLS, PrefDefaults.VISIBLE_CONTROLS));
		setExtraInfoVisible(settings.getBoolean(PrefKeys.VISIBLE_EXTRA_INFO, PrefDefaults.VISIBLE_EXTRA_INFO));
	}

	@Override
	public void onStart()
	{
		super.onStart();

		SharedPreferences settings = SharedPrefHelper.getSettings(this);
		if (mDisplayMode != Integer.parseInt(settings.getString(PrefKeys.DISPLAY_MODE, PrefDefaults.DISPLAY_MODE))) {
			finish();
			startActivity(new Intent(this, FullPlaybackActivity.class));
		}

		mCoverPressAction = Action.getAction(settings, PrefKeys.COVER_PRESS_ACTION, PrefDefaults.COVER_PRESS_ACTION);
		mCoverLongPressAction = Action.getAction(settings, PrefKeys.COVER_LONGPRESS_ACTION, PrefDefaults.COVER_LONGPRESS_ACTION);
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

		if ((toggled & (PlaybackService.FLAG_NO_MEDIA|PlaybackService.FLAG_EMPTY_QUEUE)) != 0) {
			if ((state & PlaybackService.FLAG_NO_MEDIA) != 0) {
				showOverlayMessage(R.string.no_songs);
			} else if ((state & PlaybackService.FLAG_EMPTY_QUEUE) != 0) {
				showOverlayMessage(R.string.empty_queue);
			} else {
				hideMessageOverlay();
			}
		}

		if (mQueuePosView != null)
			updateQueuePosition();
	}

	@Override
	protected void onSongChange(Song song) {
		if (mTitle != null) {
			if (song == null) {
				mTitle.setText(null);
				mAlbum.setText(null);
				mArtist.setText(null);
			} else {
				mTitle.setText(song.title);
				mAlbum.setText(song.album);
				mArtist.setText(song.artist);
			}
			updateQueuePosition();
		}

		mCurrentSong = song;

		if (mAioPanel != null) {
			mAioNpTitle.setText(song == null ? "" : song.title);
			if (mAioLyricsVisible) {
				loadNowPlayingLyrics(song);
			}
		}

		mHandler.sendEmptyMessage(MSG_LOAD_FAVOURITE_INFO);

		// All quick UI updates are done: Time to update the cover
		// and parse additional info
		if (mExtraInfoVisible) {
			mHandler.sendEmptyMessage(MSG_LOAD_EXTRA_INFO);
		}
		super.onSongChange(song);
	}

	/**
	 * Update the queue position display. mQueuePos must not be null.
	 */
	private void updateQueuePosition()
	{
		if (PlaybackService.finishAction(mState) == SongTimeline.FINISH_RANDOM) {
			// Not very useful in random mode; it will always show something
			// like 11/13 since the timeline is trimmed to 10 previous songs.
			// So just hide it.
			mQueuePosView.setText(null);
		} else {
			PlaybackService service = PlaybackService.get(this);
			mQueuePosView.setText((service.getTimelinePosition() + 1) + "/" + service.getTimelineLength());
		}
		mQueuePosView.requestLayout(); // ensure queue pos column has enough room
	}

	@Override
	public void onPositionInfoChanged()
	{
		if (mQueuePosView != null)
			mUiHandler.sendEmptyMessage(MSG_UPDATE_POSITION);
	}

	@Override
	public boolean onCreateOptionsMenu(Menu menu)
	{
		super.onCreateOptionsMenu(menu);
		menu.add(0, MENU_DELETE, 30, R.string.delete);
		SubMenu enqueueMenu = menu.addSubMenu(0, MENU_ENQUEUE, 30, R.string.enqueue_current);
		SubMenu moreMenu = menu.addSubMenu(0, MENU_MORE, 30, R.string.more_from_current);
		menu.addSubMenu(0, MENU_ADD_TO_PLAYLIST, 30, R.string.add_to_playlist);
		menu.add(0, MENU_SHARE, 30, R.string.share);

		// Built-in add-ons: one tap away, no nested plugins menu
		menu.add(0, MENU_TAG_EDITOR, 25, R.string.aio_tag_editor);
		menu.add(0, MENU_FETCH_LYRICS, 26, R.string.aio_fetch_lyrics);
		menu.add(0, MENU_FETCH_COVER, 27, R.string.aio_fetch_cover);
		menu.add(0, MENU_FETCH_METADATA, 28, R.string.aio_fetch_metadata);

		mFavorites = menu.add(0, MENU_SONG_FAVORITE, 0, R.string.add_to_favorites)
			.setIcon(R.drawable.btn_rating_star_off_mtrl_alpha)
			.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_IF_ROOM);

		// Subitems of 'enqueue...'
		enqueueMenu.add(0, MENU_ENQUEUE_ALBUM, 30, R.string.album);
		enqueueMenu.add(0, MENU_ENQUEUE_ARTIST, 30, R.string.artist);
		enqueueMenu.add(0, MENU_ENQUEUE_GENRE, 30, R.string.genre);

		// Subitems of 'more from...'
		moreMenu.add(0, MENU_MORE_ALBUM, 30, R.string.album);
		moreMenu.add(0, MENU_MORE_ARTIST, 30, R.string.artist);
		moreMenu.add(0, MENU_MORE_GENRE, 30, R.string.genre);
		moreMenu.add(0, MENU_MORE_FOLDER, 30, R.string.folder);

		// ensure that mFavorites is updated
		mHandler.sendEmptyMessage(MSG_LOAD_FAVOURITE_INFO);
		return true;
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item)
	{
		final Song song = mCurrentSong;

		switch (item.getItemId()) {
		case android.R.id.home:
			openLibrary(null, -1);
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
			PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_ALBUM);
			break;
		case MENU_ENQUEUE_ARTIST:
			PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_ARTIST);
			break;
		case MENU_ENQUEUE_GENRE:
			PlaybackService.get(this).enqueueFromSong(song, MediaUtils.TYPE_GENRE);
			break;
		case MENU_SONG_FAVORITE:
			long playlistId = Playlist.getFavoritesId(this, true);
			if (song != null) {
				PlaylistTask playlistTask = new PlaylistTask(playlistId, getString(R.string.playlist_favorites));
				playlistTask.audioIds = new ArrayList<Long>();
				playlistTask.audioIds.add(song.id);
				int action = Playlist.isInPlaylist(this, playlistId, song) ? MSG_REMOVE_FROM_PLAYLIST : MSG_ADD_TO_PLAYLIST;
				mHandler.sendMessage(mHandler.obtainMessage(action, playlistTask));
			}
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
			final PlaybackService playbackService = PlaybackService.get(this);
			final PlaybackActivity activity = this;

			if (song != null) {
				String delete_message = getString(R.string.delete_file, song.title);
				AlertDialog.Builder dialog = new AlertDialog.Builder(this);
				dialog.setTitle(R.string.delete);
				dialog
					.setMessage(delete_message)
					.setPositiveButton(R.string.delete, new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int id) {
							// MSG_DELETE expects an intent (usually called from listview)
							Intent intent = new Intent();
							intent.putExtra(LibraryAdapter.DATA_TYPE, MediaUtils.TYPE_SONG);
							intent.putExtra(LibraryAdapter.DATA_ID, song.id);
							mHandler.sendMessage(mHandler.obtainMessage(MSG_DELETE, intent));
						}
					})
					.setNegativeButton(android.R.string.cancel, new DialogInterface.OnClickListener() {
						public void onClick(DialogInterface dialog, int id) {
						}
					});
				dialog.create().show();
			}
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
		default:
			return super.onOptionsItemSelected(item);
		}

		return true;
	}

	@Override
	public boolean onSearchRequested()
	{
		openLibrary(null, -1);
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
			Intent librarySearch = new Intent(this, LibraryActivity.class);
			librarySearch.putExtra("launch_search", true);
			startActivity(librarySearch);
			break;
		default:
			return super.onKeyDown(keyCode, event);
		}
		return true;
	}

	@Override
	public boolean onKeyUp(int keyCode, KeyEvent event)
	{
		switch (keyCode) {
			case KeyEvent.KEYCODE_DPAD_CENTER:
			case KeyEvent.KEYCODE_ENTER:
				setControlsVisible(!mControlsVisible);
				mHandler.sendEmptyMessage(MSG_SAVE_CONTROLS);
				return true;
			case KeyEvent.KEYCODE_BACK:
				if (mAioLyricsVisible) {
					hideLyricsPanel();
					return true;
				}
				if (mSlidingView.isShrinkable()) {
					mSlidingView.hideSlide();
					return true;
				}
		}

		return super.onKeyUp(keyCode, event);
	}

	/**
	 * Open the library activity and finish this screen so Library always ends
	 * up as the root of the back stack (no Now Playing &lt;-&gt; Library loop).
	 */
	@Override
	public void openLibrary(Song song, int type) {
		super.openLibrary(song, type);
		finish();
	}

	@Override
	public void onBackPressed() {
		if (mAioLyricsVisible) {
			hideLyricsPanel();
			return;
		}
		if (mSlidingView != null && mSlidingView.isShrinkable()) {
			mSlidingView.hideSlide();
			return;
		}
		// Now Playing is the launcher entry point, so Back goes to the library
		// instead of leaving the app.
		openLibrary(null, -1);
	}

	/**
	 * Set the visibility of the controls views.
	 *
	 * @param visible True to show, false to hide
	 */
	private void setControlsVisible(boolean visible)
	{
		int mode = visible ? View.VISIBLE : View.GONE;
		mSlidingView.setVisibility(mode);
		mControlsVisible = visible;

		if (visible) {
			mPlayPauseButton.requestFocus();
		}
	}

	/**
	 * Set the visibility of the extra metadata view.
	 *
	 * @param visible True to show, false to hide
	 */
	private void setExtraInfoVisible(boolean visible)
	{
		TableLayout table = mInfoTable;
		if (table == null)
			return;

		table.setColumnCollapsed(0, !visible);
		// Make title, album, and artist multi-line when extra info is visible
		boolean singleLine = !visible;
		for (int i = 0; i != 3; ++i) {
			TableRow row = (TableRow)table.getChildAt(i);
			((TextView)row.getChildAt(1)).setSingleLine(singleLine);
		}
		// toggle visibility of all but the first three rows (the title/artist/
		// album rows)
		int visibility = visible ? View.VISIBLE : View.GONE;
		for (int i = table.getChildCount() - 1; i > 2 ; i--) {
			table.getChildAt(i).setVisibility(visibility);
		}
		mExtraInfoVisible = visible;
		if (visible && !mHandler.hasMessages(MSG_LOAD_EXTRA_INFO)) {
			mHandler.sendEmptyMessage(MSG_LOAD_EXTRA_INFO);
		}
	}

	/**
	 * Retrieve the extra metadata for the current song.
	 */
	private void loadExtraInfo()
	{
		Song song = mCurrentSong;

		mGenre = null;
		mTrack = null;
		mYear = null;
		mComposer = null;
		mPath = null;
		mFormat = null;
		mReplayGain = null;

		if(song != null) {
			MediaMetadataExtractor data = new MediaMetadataExtractor(song.path);

			mGenre = data.getFirst(MediaMetadataExtractor.GENRE);
			mTrack = song.getTrackAndDiscNumber();
			mComposer = data.getFirst(MediaMetadataExtractor.COMPOSER);
			mYear = data.getFirst(MediaMetadataExtractor.YEAR);
			mPath = song.path;

			mFormat = data.getFormat();

			BastpUtil.GainValues rg = PlaybackService.get(this).getReplayGainValues(song.path);
			mReplayGain = String.format("found=%s, track=%.2f, album=%.2f", rg.found, rg.track, rg.album);
		}

		mUiHandler.sendEmptyMessage(MSG_COMMIT_INFO);
	}

	/**
	 * Save the hidden_controls preference to storage.
	 */
	private static final int MSG_SAVE_CONTROLS = 10;
	/**
	 * Call {@link #loadExtraInfo()}.
	 */
	private static final int MSG_LOAD_EXTRA_INFO = 11;
	/**
	 * Pass obj to mExtraInfo.setText()
	 */
	private static final int MSG_COMMIT_INFO = 12;
	/**
	 * Calls {@link #updateQueuePosition()}.
	 */
	private static final int MSG_UPDATE_POSITION = 13;
	/**
	 * Check if passed song is a favorite
	 */
	private static final int MSG_LOAD_FAVOURITE_INFO = 14;
	/**
	 * Updates the favorites state
	 */
	private static final int MSG_COMMIT_FAVOURITE_INFO = 15;

	@Override
	public boolean handleMessage(Message message)
	{
		switch (message.what) {
		case MSG_SAVE_CONTROLS: {
			SharedPreferences.Editor editor = SharedPrefHelper.getSettings(this).edit();
			editor.putBoolean(PrefKeys.VISIBLE_CONTROLS, mControlsVisible);
			editor.putBoolean(PrefKeys.VISIBLE_EXTRA_INFO, mExtraInfoVisible);
			editor.apply();
			break;
		}
		case MSG_LOAD_EXTRA_INFO:
			loadExtraInfo();
			break;
		case MSG_COMMIT_INFO: {
			mGenreView.setText(mGenre);
			mTrackView.setText(mTrack);
			mYearView.setText(mYear);
			mComposerView.setText(mComposer);
			mPathView.setText(mPath);
			mFormatView.setText(mFormat);
			mReplayGainView.setText(mReplayGain);
			break;
		}
		case MSG_UPDATE_POSITION:
			updateQueuePosition();
			break;
		case MSG_NOTIFY_PLAYLIST_CHANGED: // triggers a fav-refresh
		case MSG_LOAD_FAVOURITE_INFO:
			if (mCurrentSong != null) {
				boolean found = Playlist.isInPlaylist(this, Playlist.getFavoritesId(this, false), mCurrentSong);
				mUiHandler.sendMessage(mUiHandler.obtainMessage(MSG_COMMIT_FAVOURITE_INFO, found));
			}
			break;
		case MSG_COMMIT_FAVOURITE_INFO:
			if (mFavorites != null) {
				boolean found = (boolean)message.obj;
				mFavorites.setIcon(found ? R.drawable.btn_rating_star_on_mtrl_alpha: R.drawable.btn_rating_star_off_mtrl_alpha);
				mFavorites.setTitle(found ? R.string.remove_from_favorites : R.string.add_to_favorites);
			}
			break;
		case MSG_AIO_TICK:
			updateLyricsTick();
			break;
		default:
			return super.handleMessage(message);
		}

		return true;
	}

	@Override
	protected void performAction(Action action) {
		switch (action) {
			case ToggleControls:
				setControlsVisible(!mControlsVisible);
				mHandler.sendEmptyMessage(MSG_SAVE_CONTROLS);
				break;
			case ShowQueue:
				mSlidingView.expandSlide();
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
		} else if (view.getId() == R.id.aio_np_back_thumb) {
			hideLyricsPanel();
		} else if (view.getId() == R.id.aio_np_search || view.getId() == R.id.aio_np_fetch) {
			if (mCurrentSong != null) {
				AioTools.openLyrics(this, mCurrentSong, true);
			}
		} else if (view.getId() == R.id.info_table) {
			openLibrary(mCurrentSong, MediaUtils.TYPE_ALBUM);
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
		case R.id.info_table:
			setExtraInfoVisible(!mExtraInfoVisible);
			mHandler.sendEmptyMessage(MSG_SAVE_CONTROLS);
			break;
		default:
			return false;
		}

		return true;
	}

	@Override
	public void onSlideExpansionChanged(int expansion) {
		super.onSlideExpansionChanged(expansion);

		setControlsVisible(true);
		if (expansion != SlidingView.EXPANSION_PARTIAL) {
			setExtraInfoVisible(false);
		} else {
			SharedPreferences settings = SharedPrefHelper.getSettings(this);
			setExtraInfoVisible(settings.getBoolean(PrefKeys.VISIBLE_EXTRA_INFO, PrefDefaults.VISIBLE_EXTRA_INFO));
		}
	}


	// ------------------------------------------------------------------
	// Built-in synced lyrics panel (tap album art to flip)
	// ------------------------------------------------------------------

	private void toggleLyricsPanel() {
		if (mAioLyricsVisible) {
			hideLyricsPanel();
		} else {
			showLyricsPanel();
		}
	}

	private void showLyricsPanel() {
		if (mAioPanel == null) return;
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
						if (mCurrentSong != null && !path.equals(mCurrentSong.path)) return;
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
		if (mAioLyricsVisible && mAioController != null) {
			mAioController.setStyle(AioPrefs.lyricsTextSizeSp(this), AioPrefs.lyricsAutoScroll(this));
			mUiHandler.removeMessages(MSG_AIO_TICK);
			mUiHandler.sendEmptyMessage(MSG_AIO_TICK);
		}
	}

	@Override
	public void onPause() {
		super.onPause();
		mUiHandler.removeMessages(MSG_AIO_TICK);
	}

	@Override
	public void onDestroy() {
		super.onDestroy();
		mAioExec.shutdownNow();
	}

}
