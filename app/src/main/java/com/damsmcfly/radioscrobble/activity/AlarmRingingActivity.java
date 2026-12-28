/*
 * Copyright (c) 2026. damsmcfly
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

import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextClock;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.adapter.AlarmSlider;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.service.AlarmService;
import com.damsmcfly.radioscrobble.service.RadioService;
import com.damsmcfly.radioscrobble.service.Scrobbler;
import com.damsmcfly.radioscrobble.service.TrackInfo;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Ringing alarm, over the lock screen: time, what's playing, Snooze / Dismiss slider
public class AlarmRingingActivity extends AppCompatActivity {
  private static final String LOG_TAG = AlarmRingingActivity.class.getSimpleName();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private ImageView backgroundImageView;
  private ImageView artworkImageView;
  private TextView stationTextView;
  private TextView trackTextView;
  @Nullable
  private Radio radio;
  @NonNull
  private String information = "";
  // Only the latest artwork lookup is shown
  private int requestId = 0;
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController mediaController;
  private final Player.Listener playerListener = new Player.Listener() {
    @Override
    public void onMediaMetadataChanged(@NonNull MediaMetadata mediaMetadata) {
      setInformation(mediaMetadata.displayTitle);
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
      setRadioFrom(mediaItem);
    }
  };

  @Override
  protected void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    // Over the lock screen, screen on
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    } else {
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    setContentView(R.layout.activity_alarm_ringing);
    final View content = findViewById(R.id.ringing_content);
    final int paddingTop = content.getPaddingTop();
    final int paddingBottom = content.getPaddingBottom();
    ViewCompat.setOnApplyWindowInsetsListener(content, (view, windowInsets) -> {
      final Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
      view.setPadding(view.getPaddingLeft(), paddingTop + insets.top, view.getPaddingRight(), paddingBottom + insets.bottom);
      return windowInsets;
    });
    backgroundImageView = findViewById(R.id.ringing_background_image_view);
    artworkImageView = findViewById(R.id.ringing_artwork_image_view);
    stationTextView = findViewById(R.id.ringing_station_text_view);
    trackTextView = findViewById(R.id.ringing_track_text_view);
    // Rounded artwork
    final GradientDrawable rounded = new GradientDrawable();
    rounded.setCornerRadius(14 * getResources().getDisplayMetrics().density);
    artworkImageView.setBackground(rounded);
    artworkImageView.setClipToOutline(true);
    // Date in the locale order, e.g. "Tuesday 29 December"
    final TextClock dateTextClock = findViewById(R.id.ringing_date_text_clock);
    final String datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM");
    dateTextClock.setFormat12Hour(datePattern);
    dateTextClock.setFormat24Hour(datePattern);
    // Slider
    final AlarmSlider slider = findViewById(R.id.ringing_slider);
    slider.setLabels(
      getString(R.string.alarm_snooze),
      getString(R.string.alarm_in_minutes, AlarmService.getSnoozeMinutes(this)),
      getString(R.string.alarm_dismiss));
    slider.setListener(new AlarmSlider.Listener() {
      @Override
      public void onSnooze() {
        tellService(AlarmService.ACTION_SNOOZE);
      }

      @Override
      public void onDismiss() {
        tellService(AlarmService.ACTION_DISMISS);
      }
    });
    // Closed when the alarm stops ringing, whatever stopped it
    AlarmService.isRinging().observe(this, isRinging -> {
      if (!isRinging) {
        finish();
      }
    });
    setRadio(getIntent().getStringExtra(AlarmService.EXTRA_RADIO_ID));
  }

  @Override
  protected void onStart() {
    super.onStart();
    controllerFuture = new MediaController.Builder(this, new SessionToken(this, new ComponentName(this, RadioService.class))).buildAsync();
    controllerFuture.addListener(() -> {
      try {
        assert controllerFuture != null;
        mediaController = controllerFuture.get();
        mediaController.addListener(playerListener);
        setRadioFrom(mediaController.getCurrentMediaItem());
        setInformation(mediaController.getMediaMetadata().displayTitle);
      } catch (Exception exception) {
        Log.e(LOG_TAG, "MediaController connection failed", exception);
      }
    }, handler::post);
  }

  @Override
  protected void onStop() {
    super.onStop();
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

  @Override
  protected void onDestroy() {
    super.onDestroy();
    executor.shutdownNow();
  }

  private void tellService(@NonNull String action) {
    startForegroundService(new Intent(action, null, this, AlarmService.class));
    finish();
  }

  private void setRadioFrom(@Nullable MediaItem mediaItem) {
    if ((mediaItem != null) && !mediaItem.mediaId.isEmpty()) {
      setRadio(mediaItem.mediaId);
    }
  }

  private void setRadio(@Nullable String radioId) {
    final Radio newRadio = ((radioId == null) || !Radios.isInit()) ? null : Radios.getInstance().getRadioFromId(radioId);
    if ((newRadio != null) && (newRadio != radio)) {
      radio = newRadio;
      stationTextView.setText(radio.getName());
      refresh();
    }
  }

  private void setInformation(@Nullable CharSequence displayTitle) {
    final String newInformation = (displayTitle == null) ? "" : displayTitle.toString().trim();
    if (!newInformation.equals(information)) {
      information = newInformation;
      refresh();
    }
  }

  // Track artwork when known, else the station logo
  private void refresh() {
    final String[] parts = Scrobbler.split(information);
    trackTextView.setText((parts == null) ? information : (parts[0] + " – " + parts[1]));
    trackTextView.setVisibility(information.isEmpty() ? View.GONE : View.VISIBLE);
    final Bitmap icon = (radio == null) ? null : radio.getIcon();
    final int id = ++requestId;
    // Logo until the artwork arrives (downloads stay off the main thread)
    setArtwork(icon);
    if (parts == null) {
      return;
    }
    final String apiKey = Radios.getAppPreferences(this).getString(getString(R.string.key_lastfm_api_key), "").trim();
    executor.execute(() -> {
      final TrackInfo trackInfo = TrackInfo.lookup(apiKey, parts[0], parts[1]);
      final Bitmap artwork = TrackInfo.getBitmap(trackInfo.artworkUrl);
      handler.post(() -> {
        if ((id == requestId) && !isFinishing()) {
          setArtwork((artwork == null) ? icon : artwork);
        }
      });
    });
  }

  private void setArtwork(@Nullable Bitmap bitmap) {
    if (bitmap == null) {
      return;
    }
    artworkImageView.setImageBitmap(bitmap);
    // A tiny copy scaled up is a soft blur
    backgroundImageView.setImageBitmap(Bitmap.createScaledBitmap(bitmap, 12, 26, true));
  }
}
