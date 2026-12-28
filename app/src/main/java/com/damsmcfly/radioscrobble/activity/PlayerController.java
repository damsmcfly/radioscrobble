/*
 * Copyright (c) 2018-2026. Stephane Treuchot
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to
 * do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES
 * OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT
 * HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
 * FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
 * OTHER DEALINGS IN THE SOFTWARE.
 */

package com.damsmcfly.radioscrobble.activity;

import java.util.Collections;
import com.damsmcfly.radioscrobble.model.StationCatalog;
import com.damsmcfly.radioscrobble.service.NowPlayingFeeds;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Bitmap;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;
import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.service.TrackInfo;
import com.damsmcfly.radioscrobble.service.Scrobbler;
import com.damsmcfly.radioscrobble.adapter.RadiosMainAdapter;
import com.damsmcfly.radioscrobble.adapter.UiUtils;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.service.RadioPlayer;
import com.damsmcfly.radioscrobble.service.RadioService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.stream.Collectors;

class PlayerController implements RadiosMainAdapter.CurrentRadioListenerSetter {
  // Button tag = action to perform on next click
  private static final int TAG_ACTION_PLAY = 0;
  private static final int TAG_ACTION_PAUSE = 1;
  private static final String LOG_TAG = PlayerController.class.getSimpleName();
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  @NonNull
  private final View playerBarView;
  @NonNull
  private final NowPlayingCard nowPlayingCard;
  // Track history lookups, one at a time
  private final java.util.concurrent.ExecutorService historyExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
  @NonNull
  private final ImageButton playImageButton;
  @NonNull
  private final ImageButton preferredImageButton;
  @NonNull
  private final ProgressBar progressBar;
  @NonNull
  private final ImageView albumArtImageView;
  @NonNull
  private final LinearLayout playedRadioLinearLayout;
  @NonNull
  private final TextView playedRadioNameTextView;
  @NonNull
  private final TextView playedRadioInformationTextView;
  @NonNull
  private final TextView playedRadioRateTextView;
  @NonNull
  private final UserHint playLongPressUserHint;
  @NonNull
  private final UserHint informationPressUserHint;
  @NonNull
  private final UserHint informationSelectPressUserHint;
  @NonNull
  private final Page playlistPage;
  @NonNull
  private final LinearLayout playlistLinearLayout;
  @NonNull
  private final MainActivity mainActivity;
  @NonNull
  private final SleepController sleepController;
  private final List<Map<String, String>> playInformations = new ArrayList<>();
  private final MediaController.Listener mediaControllerListener = new MediaController.Listener() {
    @Override
    public void onExtrasChanged(@NonNull MediaController controller, @NonNull Bundle extras) {
      String rate = extras.getString(mainActivity.getString(R.string.key_bitrate));
      rate = ((rate == null) || rate.isEmpty()) ? "" : rate + mainActivity.getString(R.string.kbps);
      String mimeType = extras.getString(mainActivity.getString(R.string.key_mime_type));
      mimeType = ((mimeType == null) || mimeType.isEmpty()) ? "" : mimeType;
      final String text = rate + (rate.isEmpty() ? "" : " - ") + mimeType;
      playedRadioRateTextView.setText(text);
    }

    @Override
    public void onDisconnected(@NonNull MediaController controller) {
      Log.d(LOG_TAG, "onDisconnected");
      mediaController = null;
      setDefaultPlayImageButton();
      setPlayImageButtonVisibility(false, false);
    }
  };
  private final Radios.Listener radiosListener = new Radios.Listener() {
    @Override
    public void onChange(@NonNull Radio radio) {
      if (radio == getCurrentRadio()) {
        setPreferredButton(radio.isPreferred());
      }
    }

    @Override
    public void onInitEnd() {
      handleInit();
    }
  };
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onPlaybackStateChanged(int playbackState) {
      updatePlayButton();
      watchStart();
    }

    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
      updatePlayButton();
      updateNowPlaying();
      watchStart();
    }

    @Override
    public void onPlayerErrorChanged(@Nullable PlaybackException error) {
      updatePlayButton();
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
      // New station: its start is watched again
      hasPlayedSinceStart = false;
      cancelStartTimeout();
      onNewCurrentRadio();
      watchStart();
    }

    // Manage dynamic data
    @Override
    public void onMediaMetadataChanged(@NonNull MediaMetadata mediaMetadata) {
      final CharSequence displayTitle = mediaMetadata.displayTitle;
      streamTitle = (displayTitle == null) ? "" : displayTitle.toString().trim();
      updateNowPlaying();
      if ((displayTitle != null) && !displayTitle.toString().isEmpty()) {
        // User help for first valid information after a few time
        informationPressUserHint.show();
      }
    }
  };
  // A station that never starts: given up after a while instead of spinning forever
  private static final long START_TIMEOUT_MS = 20000;
  private boolean hasPlayedSinceStart = false;
  private boolean isStartTimeoutPending = false;
  private final Runnable startTimeout = new Runnable() {
    @Override
    public void run() {
      isStartTimeoutPending = false;
      // The alarm retries on its own, with its backup sound
      if ((mediaController != null) && !mediaController.isPlaying() &&
        (mediaController.getPlaybackState() == Player.STATE_BUFFERING) &&
        !Boolean.TRUE.equals(com.damsmcfly.radioscrobble.service.AlarmService.isRinging().getValue())) {
        mediaController.stop();
        mainActivity.tell(R.string.station_not_answering);
      }
    }
  };
  // Title sent in the stream; the station's web track stands in when empty
  @NonNull
  private String streamTitle = "";
  @Nullable
  private Radio streamRadio = null;
  private static final long WEB_TRACK_REFRESH_MS = 60000;
  private final Runnable webTrackRefresher = new Runnable() {
    @Override
    public void run() {
      requestWebTrack();
      HANDLER.postDelayed(this, WEB_TRACK_REFRESH_MS);
    }
  };
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  // MediaController once connected
  @Nullable
  private MediaController mediaController;
  @Nullable
  private String pendingRadioName;
  private boolean pendingAutoPlay;
  @Nullable
  private Consumer<Radio> listener;
  private int previousPlaybackState = Player.STATE_IDLE;

  @SuppressLint("ClickableViewAccessibility")
  PlayerController(@NonNull MainActivity mainActivity, @NonNull View view, @NonNull SleepController sleepController) {
    this.mainActivity = mainActivity;
    this.sleepController = sleepController;
    playerBarView = view;
    nowPlayingCard = new NowPlayingCard(mainActivity);
    // Build alert dialogs
    playLongPressUserHint = new UserHint(mainActivity, R.string.key_play_long_press_got_it, R.string.play_long_press);
    informationPressUserHint = new UserHint(mainActivity, R.string.key_information_press_got_it, R.string.information_press, 40);
    informationSelectPressUserHint = new UserHint(mainActivity, R.string.key_information_select_press_got_it, R.string.information_select_press, 2);
    // Recently played: tap copies a title, long press copies all
    playlistLinearLayout = new LinearLayout(mainActivity);
    playlistLinearLayout.setOrientation(LinearLayout.VERTICAL);
    playlistPage = new Page(mainActivity, R.string.title_playlist).setView(playlistLinearLayout);
    // Create view
    albumArtImageView = view.findViewById(R.id.album_art_image_view);
    // Logo and track information open / close the full now-playing card
    albumArtImageView.setOnClickListener(v -> nowPlayingCard.toggle());
    playedRadioLinearLayout = view.findViewById(R.id.played_radio_linear_layout);
    playedRadioLinearLayout.setOnClickListener(v -> nowPlayingCard.toggle());
    playedRadioNameTextView = view.findViewById(R.id.played_radio_name_text_view);
    playedRadioNameTextView.setSelected(true); // For scrolling
    playedRadioInformationTextView = view.findViewById(R.id.played_radio_information_text_view);
    playedRadioInformationTextView.setSelected(true); // For scrolling
    playedRadioRateTextView = view.findViewById(R.id.played_radio_rate_text_view);
    progressBar = view.findViewById(R.id.progress_bar);
    playImageButton = view.findViewById(R.id.play_image_button);
    final GestureDetector gestureDetector = new GestureDetector(mainActivity, new GestureDetector.SimpleOnGestureListener() {
      @Override
      public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
        onPlayClick();
        return true;
      }

      // Double click
      @Override
      public boolean onDoubleTap(@NonNull MotionEvent e) {
        onPlayDoubleClick();
        return true;
      }

      // No single tap is confirmed after a long press
      @Override
      public void onLongPress(@NonNull MotionEvent e) {
        onPlayLongClick();
      }
    });
    playImageButton.setOnTouchListener((v, event) -> gestureDetector.onTouchEvent(event));
    preferredImageButton = view.findViewById(R.id.preferred_image_button);
    preferredImageButton.setOnClickListener(v -> {
      final Radio radio = getCurrentRadio();
      if (radio == null) {
        mainActivity.tell(R.string.radio_not_defined);
      } else {
        Radios.getInstance().setPreferred(radio, !radio.isPreferred());
      }
    });
  }

  // Other screens following the playing station (search results)
  private final List<Consumer<Radio>> currentRadioListeners = new ArrayList<>();

  void addCurrentRadioListener(@NonNull Consumer<Radio> currentRadioListener) {
    currentRadioListeners.add(currentRadioListener);
  }

  void removeCurrentRadioListener(@NonNull Consumer<Radio> currentRadioListener) {
    currentRadioListeners.remove(currentRadioListener);
  }

  @Override
  public void setListener(@Nullable Consumer<Radio> listener) {
    this.listener = listener;
    // Init listener
    if (this.listener != null) {
      this.listener.accept(getCurrentRadio());
    }
  }

  // Must be called on activity create
  void onActivityCreate() {
    // Create MediaController
    final SessionToken token = new SessionToken(mainActivity, new ComponentName(mainActivity, RadioService.class));
    controllerFuture = new MediaController.Builder(mainActivity, token)
      .setListener(mediaControllerListener)
      .buildAsync();
    controllerFuture.addListener(() -> {
      // Activity may have been destroyed before connection completed
      if (controllerFuture == null) {
        return;
      }
      try {
        // Get a MediaController for the MediaSession
        mediaController = controllerFuture.get();
        mediaController.addListener(playerListener);
        // Connect radios to other components
        Radios.getInstance().addListener(radiosListener);
        // Launch any radio?
        handleInit();
        // Link to the callback controller
        onNewCurrentRadio();
        // Sync existing MediaSession state with UI.
        // Order matters here for display coherence.
        playerListener.onPlaybackStateChanged(mediaController.getPlaybackState());
        final MediaMetadata metadata = mediaController.getMediaMetadata();
        playerListener.onMediaMetadataChanged(metadata);
        mediaControllerListener.onExtrasChanged(mediaController, mediaController.getSessionExtras());
      } catch (ExecutionException | InterruptedException exception) {
        Log.e(LOG_TAG, "onActivityCreate: controller connection failed", exception);
      }
    }, HANDLER::post);
  }

  // Must be called on activity destroy.
  // Handles services.
  void onActivityDestroy() {
    HANDLER.removeCallbacks(webTrackRefresher);
    cancelStartTimeout();
    // Disconnect radios to other components
    Radios.getInstance().removeListener(radiosListener);
    // Disconnect controller
    if (mediaController != null) {
      mediaController.removeListener(playerListener);
      mediaController.release();
      mediaController = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
  }

  void enableAutoPlay() {
    pendingAutoPlay = true;
  }

  void startReadingFromName(@NonNull String radioName) {
    pendingRadioName = radioName;
    handleInit();
  }

  void startReading(@NonNull Radio radio) {
    if (mediaController == null) {
      mainActivity.tell(R.string.radio_connection_waiting);
    } else if (mainActivity.getUpnpController().checkLocalNetworkAccessFor(radio.getUri())) {
      mediaController.setMediaItem(new MediaItem.Builder().setMediaId(radio.getId()).build());
      mediaController.play();
    }
  }

  void setSleep(boolean isOn) {
    if (mediaController == null) {
      tellNotAvailableController();
    } else {
      sleepController.set(mediaController, isOn, isPlayButtonPause());
    }
  }

  @Nullable
  Radio getCurrentRadio() {
    if (mediaController == null) return null;
    final MediaItem item = mediaController.getCurrentMediaItem();
    if ((item == null) || item.mediaId.isEmpty()) return null;
    return Radios.getInstance().getRadioFromId(item.mediaId);
  }

  private void handleInit() {
    if (!Radios.isInit() || (mediaController == null)) {
      return;
    }
    if (pendingRadioName == null) {
      if (pendingAutoPlay) {
        pendingAutoPlay = false;
        // Start only if no media item is loaded (never started)
        final MediaItem currentItem = mediaController.getCurrentMediaItem();
        if (currentItem == null) {
          final Radio radio = Radios.getInstance().getLastPlayedRadio(mainActivity);
          if (radio != null) {
            startReading(radio);
          }
        }
      }
    } else {
      final Radio radio = Radios.getInstance().getRadioFromName(pendingRadioName);
      if (radio != null) {
        startReading(radio);
      }
      pendingAutoPlay = false;
      pendingRadioName = null;
    }
  }

  private void tellNotAvailableController() {
    mainActivity.tell(R.string.radio_connection_waiting);
  }

  private void onPlayClick() {
    if (mediaController == null) {
      tellNotAvailableController();
      return;
    }
    final Integer tag = (Integer) playImageButton.getTag();
    if (tag == null) {
      Log.e(LOG_TAG, "Internal failure, no action to perform on play button");
      return;
    }
    if (tag == TAG_ACTION_PLAY) {
      final Radio radio = getCurrentRadio();
      if ((radio == null) || mainActivity.getUpnpController().checkLocalNetworkAccessFor(radio.getUri())) {
        mediaController.play();
        // Full now-playing card opens with playback
        nowPlayingCard.show();
      }
    } else if (tag == TAG_ACTION_PAUSE) {
      mediaController.pause();
      playLongPressUserHint.show();
    }
  }

  private void onPlayLongClick() {
    if (mediaController == null) {
      tellNotAvailableController();
    } else {
      mediaController.stop();
    }
  }

  private void onPlayDoubleClick() {
    if (mediaController == null) {
      tellNotAvailableController();
    } else {
      sleepController.toggle(mediaController, isPlayButtonPause());
    }
  }

  // Pause button shown = playing
  private boolean isPlayButtonPause() {
    return TAG_ACTION_PAUSE == (Integer) playImageButton.getTag();
  }

  private void updatePlayButton() {
    assert mediaController != null;
    final int playbackState = mediaController.getPlaybackState();
    final boolean isPlaying = mediaController.isPlaying();
    final PlaybackException playerError = mediaController.getPlayerError();
    setDefaultPlayImageButton();
    switch (playbackState) {
      case Player.STATE_READY:
        if (isPlaying) {
          playImageButton.setImageResource(R.drawable.ic_pause_white_24dp);
          playImageButton.setTag(TAG_ACTION_PAUSE);
        }
        setPlayImageButtonVisibility(true, false);
        break;
      case Player.STATE_BUFFERING: {
        final boolean isVisible = onNewCurrentRadio();
        setPlayImageButtonVisibility(isVisible, true);
        break;
      }
      default:
        if (playerError != null) {
          if (getCurrentRadio() == null) {
            setPlayImageButtonVisibility(false, false);
          } else {
            playImageButton.setImageResource(R.drawable.ic_play_arrow_white_24dp);
            playImageButton.setTag(TAG_ACTION_PLAY);
            setPlayImageButtonVisibility(true, false);
          }
          mainActivity.tell((playerError.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) ?
            R.string.radio_format_error : R.string.radio_connection_error);
        } else {
          if (previousPlaybackState != Player.STATE_IDLE) {
            mainActivity.tell(R.string.media_session_stopped);
          }
          setPlayImageButtonVisibility(onNewCurrentRadio(), false);
        }
    }
    previousPlaybackState = playbackState;
  }

  // Only the first start of a station is watched: a stream that played and is buffering again may recover
  private void watchStart() {
    if (mediaController == null) {
      return;
    }
    final int playbackState = mediaController.getPlaybackState();
    if (mediaController.isPlaying()) {
      hasPlayedSinceStart = true;
      cancelStartTimeout();
    } else if ((playbackState == Player.STATE_IDLE) || (playbackState == Player.STATE_ENDED)) {
      hasPlayedSinceStart = false;
      cancelStartTimeout();
    } else if ((playbackState == Player.STATE_BUFFERING) && !hasPlayedSinceStart &&
      mediaController.getPlayWhenReady() && !isStartTimeoutPending) {
      isStartTimeoutPending = true;
      HANDLER.postDelayed(startTimeout, START_TIMEOUT_MS);
    }
  }

  private void cancelStartTimeout() {
    isStartTimeoutPending = false;
    HANDLER.removeCallbacks(startTimeout);
  }

  private void requestWebTrack() {
    final Radio radio = getCurrentRadio();
    final StationCatalog.Entry entry = (radio == null) ? null : StationCatalog.get(mainActivity).getEntry(radio.getCatalogId());
    if (entry != null) {
      NowPlayingFeeds.request(Collections.singleton(entry), ids -> updateNowPlaying());
    }
  }

  // Bar and card: stream title, else the web track. Pill: the stream title, for the station being played.
  private void updateNowPlaying() {
    final Radio radio = getCurrentRadio();
    final boolean isPlaying = (mediaController != null) && mediaController.isPlaying();
    String shown = streamTitle;
    if (shown.isEmpty() && (radio != null)) {
      final String track = NowPlayingFeeds.get(StationCatalog.get(mainActivity).getEntry(radio.getCatalogId()));
      if (track != null) {
        shown = track;
      }
    }
    playedRadioInformationTextView.setText(shown);
    nowPlayingCard.setInformation(shown);
    NowPlayingFeeds.setStream(((radio == null) || !isPlaying) ? null : radio.getId(), streamTitle);
    // Web track kept fresh while playing
    HANDLER.removeCallbacks(webTrackRefresher);
    if (isPlaying && (radio != null)) {
      HANDLER.postDelayed(webTrackRefresher, WEB_TRACK_REFRESH_MS);
    }
  }

  // true if valid radio, false otherwise
  private boolean onNewCurrentRadio() {
    final Radio radio = getCurrentRadio();
    nowPlayingCard.setRadio(radio);
    // New station: previous stream title dropped, its web track asked for at once
    if (radio != streamRadio) {
      streamRadio = radio;
      streamTitle = "";
    }
    requestWebTrack();
    updateNowPlaying();
    // Manage radio description
    final boolean isVisible = (radio != null);
    // Bar is hidden until a radio has been selected
    playerBarView.setVisibility(isVisible ? View.VISIBLE : View.GONE);
    albumArtImageView.setVisibility(MainActivityFragment.getVisibleFrom(isVisible));
    playedRadioLinearLayout.setVisibility(MainActivityFragment.getVisibleFrom(isVisible));
    if (isVisible) {
      playedRadioNameTextView.setText(radio.getName());
      albumArtImageView.setImageBitmap(radio.getIcon());
      setPreferredButton(radio.isPreferred());
    } else {
      setDefaultPlayImageButton();
      setPlayImageButtonVisibility(false, false);
    }
    // Tell listener
    if (listener != null) {
      listener.accept(radio);
    }
    new ArrayList<>(currentRadioListeners).forEach(currentRadioListener -> currentRadioListener.accept(radio));
    return isVisible;
  }

  @NonNull
  NowPlayingCard getNowPlayingCard() {
    return nowPlayingCard;
  }

  @NonNull
  private GradientDrawable roundedBackground() {
    final GradientDrawable drawable = new GradientDrawable();
    drawable.setCornerRadius(5 * mainActivity.getResources().getDisplayMetrics().density);
    return drawable;
  }

  private void fillPlaylist() {
    playlistLinearLayout.removeAllViews();
    final LayoutInflater layoutInflater = LayoutInflater.from(mainActivity);
    for (final Map<String, String> playInformation : playInformations) {
      final View row = layoutInflater.inflate(R.layout.row_playlist, playlistLinearLayout, false);
      ((TextView) row.findViewById(R.id.row_playlist_date_text_view)).setText(playInformation.get(RadioPlayer.DATE));
      ((TextView) row.findViewById(R.id.row_playlist_information_text_view)).setText(playInformation.get(RadioPlayer.INFORMATION));
      // Artwork and album, if any; radio logo meanwhile / otherwise
      final ImageView artworkImageView = row.findViewById(R.id.row_playlist_artwork_image_view);
      final TextView albumTextView = row.findViewById(R.id.row_playlist_album_text_view);
      artworkImageView.setClipToOutline(true);
      artworkImageView.setBackground(roundedBackground());
      final Radio currentRadio = getCurrentRadio();
      if (currentRadio != null) {
        artworkImageView.setImageBitmap(currentRadio.getIcon());
      }
      final String[] parts = Scrobbler.split(playInformation.get(RadioPlayer.INFORMATION));
      if (parts != null) {
        final String apiKey = Radios.getAppPreferences(mainActivity)
          .getString(mainActivity.getString(R.string.key_lastfm_api_key), "").trim();
        historyExecutor.execute(() -> {
          final TrackInfo trackInfo = TrackInfo.lookup(apiKey, parts[0], parts[1]);
          final Bitmap thumbnail = TrackInfo.getBitmap(trackInfo.thumbnailUrl);
          artworkImageView.post(() -> {
            if (thumbnail != null) {
              artworkImageView.setImageBitmap(thumbnail);
            }
            if (trackInfo.album != null) {
              albumTextView.setText(trackInfo.album);
              albumTextView.setVisibility(View.VISIBLE);
            }
          });
        });
      }
      row.setOnClickListener(v -> {
        final String selectedInformation = playInformation.get(RadioPlayer.INFORMATION);
        if (selectedInformation != null) {
          copyToClipBoard(selectedInformation);
        }
        playlistPage.dismiss();
      });
      row.setOnLongClickListener(v -> {
        copyToClipBoard(playInformations.stream()
          .map(item -> item.get(RadioPlayer.INFORMATION))
          .collect(Collectors.joining("\n\n")));
        playlistPage.dismiss();
        return true;
      });
      playlistLinearLayout.addView(row);
    }
  }

  private void copyToClipBoard(@NonNull String string) {
    // Copy to clipboard
    final ClipboardManager clipboard = (ClipboardManager) mainActivity.getSystemService(Context.CLIPBOARD_SERVICE);
    clipboard.setPrimaryClip(ClipData.newPlainText(mainActivity.getString(R.string.radio_information), string));
    // Android 13+ confirms the copy itself
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
      mainActivity.tell(R.string.copied_to_clipboard);
    }
  }

  private void setDefaultPlayImageButton() {
    playImageButton.setImageResource(R.drawable.ic_play_arrow_white_24dp);
    playImageButton.setTag(TAG_ACTION_PLAY);
  }

  private void setPlayImageButtonVisibility(boolean isOn, boolean isWaiting) {
    isWaiting = isOn && isWaiting;
    playImageButton.setEnabled(isOn);
    playImageButton.setVisibility(MainActivityFragment.getVisibleFrom(!isWaiting));
    progressBar.setVisibility(MainActivityFragment.getVisibleFrom(isWaiting));
  }

  private void setPreferredButton(boolean isPreferred) {
    preferredImageButton.setImageResource(UiUtils.getStarResource(isPreferred));
  }
}