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

package com.damsmcfly.radioscrobble.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.exoplayer.ExoPlayer;

import com.damsmcfly.radioscrobble.model.Radio;

class LocalSessionDevice extends SessionDevice {
  private static final String LOG_TAG = LocalSessionDevice.class.getSimpleName();
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final float MEDIA_VOLUME_DEFAULT = 1.0f;
  private static final float MEDIA_VOLUME_DUCK = 0.2f;
  private static final long FADE_STEP_MS = 100;
  // Alarm fade-in: from silence to full volume once the station plays (0: none)
  private final long fadeMs;
  private long fadeStart = 0;
  private boolean isFading = false;
  private final Runnable fadeStep = new Runnable() {
    @Override
    public void run() {
      final float progress = Math.min(1f, (System.currentTimeMillis() - fadeStart) / (float) fadeMs);
      // Squared: gentle start, as loudness is perceived
      exoPlayer.setVolume(MEDIA_VOLUME_DEFAULT * progress * progress);
      if (progress < 1f) {
        HANDLER.postDelayed(this, FADE_STEP_MS);
      } else {
        isFading = false;
      }
    }
  };
  private static final IntentFilter AUDIO_NOISY_INTENT_FILTER =
    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
  @NonNull
  private final AudioManager audioManager;
  @NonNull
  private final AudioFocusRequest audioFocusRequest;
  private final BroadcastReceiver audioNoisyReceiver = new BroadcastReceiver() {
    @Override
    public void onReceive(Context context, Intent intent) {
      if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
        pause();
      }
    }
  };
  private boolean audioNoisyReceiverRegistered;
  private boolean playOnAudioFocus;

  LocalSessionDevice(
    @NonNull Context context,
    @NonNull Listener listener,
    @NonNull Radio radio,
    boolean isAlarm) {
    super(context, Mode.LOCAL, listener, radio);
    // Android 17 mutes background playback without while-in-use FGS; alarm usage is exempted
    final AudioAttributes audioAttributes = new AudioAttributes.Builder()
      .setUsage(isAlarm ? C.USAGE_ALARM : C.USAGE_MEDIA)
      .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
      .build();
    exoPlayer.setAudioAttributes(audioAttributes, false);
    fadeMs = isAlarm ? AlarmService.getFadeSeconds(context) * 1000L : 0;
    if (fadeMs > 0) {
      exoPlayer.setVolume(0f);
    }
    audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
    final AudioManager.OnAudioFocusChangeListener audioManagerOnAudioFocusChangeListener = focusChange -> {
      Log.d(LOG_TAG, "onAudioFocusChange: " + focusChange);
      switch (focusChange) {
        case AudioManager.AUDIOFOCUS_GAIN:
          // A running fade-in sets the volume itself
          if (isPlaying() && !isFading) {
            setVolume(MEDIA_VOLUME_DEFAULT);
          } else if (playOnAudioFocus) {
            play();
          }
          playOnAudioFocus = false;
          break;
        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
          setVolume(MEDIA_VOLUME_DUCK);
          break;
        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
          if (isPlayingOrBuffering()) {
            playOnAudioFocus = true;
            pause();
          }
          break;
        case AudioManager.AUDIOFOCUS_LOSS:
          playOnAudioFocus = false;
          // Pause, not stop: stop leads to STATE_IDLE, reported as ERROR
          pause();
          break;
      }
    };
    audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
      .setAudioAttributes(audioAttributes.getPlatformAudioAttributes())
      .setOnAudioFocusChangeListener(audioManagerOnAudioFocusChangeListener, HANDLER)
      .build();
  }

  @Override
  public void onPlaybackStateChanged(int playbackState) {
    Log.d(LOG_TAG, "onPlaybackStateChanged: state = " + playbackState);
    switch (playbackState) {
      case ExoPlayer.STATE_BUFFERING:
        onState(State.BUFFERING);
        break;
      case ExoPlayer.STATE_READY:
        break;
      case ExoPlayer.STATE_IDLE:
      case ExoPlayer.STATE_ENDED:
        onState(State.ERROR);
        break;
      default:
        Log.e(LOG_TAG, "onPlaybackStateChanged: bad state = " + playbackState);
        onState(State.ERROR);
    }
  }

  @Override
  public void onIsPlayingChanged(boolean isPlaying) {
    // Fade-in starts with the sound, once
    if (isPlaying && (fadeMs > 0) && (fadeStart == 0)) {
      fadeStart = System.currentTimeMillis();
      isFading = true;
      HANDLER.post(fadeStep);
    }
    if (exoPlayer.getPlaybackState() == ExoPlayer.STATE_READY) {
      onState(isPlaying ? State.PLAYING : State.PAUSED);
    }
  }

  @Override
  void play() {
    restartExoPlayer();
  }

  @Override
  void pause() {
    // While buffering, ExoPlayer pause keeps it from starting once ready
    if (!isPlayingOrBuffering()) {
      return;
    }
    if (!playOnAudioFocus) {
      releaseAudioFocus();
    }
    onState(State.PAUSED);
    super.pause();
  }

  @Override
  void stop() {
    releaseAudioAndListeners();
    super.stop();
  }

  @Override
  void release() {
    HANDLER.removeCallbacks(fadeStep);
    releaseAudioAndListeners();
    super.release();
  }

  @Override
  boolean isRemote() {
    return false;
  }

  @Override
  void adjustVolume(int direction) {
  }

  @Override
  void onAndroidAutoDisconnected() {
    pause();
  }

  // Runs on main thread — audio focus requested here for thread safety
  @Override
  void startExoPlayer() {
    if (requestAudioFocus()) {
      if (!audioNoisyReceiverRegistered) {
        context.registerReceiver(audioNoisyReceiver, AUDIO_NOISY_INTENT_FILTER);
        audioNoisyReceiverRegistered = true;
      }
      super.startExoPlayer();
    } else {
      onState(State.ERROR);
    }
  }

  @Override
  void onState(@NonNull State state) {
    if (state == State.PLAYING) {
      allowRewind();
    }
    super.onState(state);
  }

  private void setVolume(float volume) {
    exoPlayer.setVolume(volume);
  }

  private boolean requestAudioFocus() {
    final boolean granted = (AudioManager.AUDIOFOCUS_REQUEST_GRANTED == audioManager.requestAudioFocus(audioFocusRequest));
    Log.d(LOG_TAG, "Audio focus request " + (granted ? "succeeded" : "failed"));
    return granted;
  }

  private void releaseAudioAndListeners() {
    releaseAudioFocus();
    if (audioNoisyReceiverRegistered) {
      try {
        context.unregisterReceiver(audioNoisyReceiver);
      } catch (IllegalArgumentException ignored) {
      }
      audioNoisyReceiverRegistered = false;
    }
  }

  private void releaseAudioFocus() {
    Log.d(LOG_TAG, "Audio focus released");
    audioManager.abandonAudioFocusRequest(audioFocusRequest);
  }
}