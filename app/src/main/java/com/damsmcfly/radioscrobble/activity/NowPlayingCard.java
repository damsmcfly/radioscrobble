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

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.model.StationCatalog;
import com.damsmcfly.radioscrobble.service.ListenHistory;
import com.damsmcfly.radioscrobble.service.Scrobbler;
import com.damsmcfly.radioscrobble.service.TrackInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Full now-playing card: blurred logo, title, artist, album and Last.fm stats
class NowPlayingCard {
  private static final String LOG_TAG = NowPlayingCard.class.getSimpleName();
  private static final String LAST_FM_URL = "https://ws.audioscrobbler.com/2.0/";
  @NonNull
  private final MainActivity mainActivity;
  @NonNull
  private final View cardView;
  @NonNull
  private final ImageView backgroundImageView;
  @NonNull
  private final ImageView logoImageView;
  @NonNull
  private final TextView titleTextView;
  @NonNull
  private final TextView artistTextView;
  @NonNull
  private final TextView albumTextView;
  @NonNull
  private final TextView statsTextView;
  @NonNull
  private final TextView stationTextView;
  @NonNull
  private final TextView sourceTextView;
  @NonNull
  private final TextView timeTextView;
  @NonNull
  private final TextView scrobbledTextView;
  // Listen from the history shown instead of the live track, if any
  @Nullable
  private ListenHistory.Listen shownListen = null;
  @NonNull
  private final View dividerView;
  @NonNull
  private final SharedPreferences sharedPreferences;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());
  @Nullable
  private Radio radio = null;
  @NonNull
  private String information = "";
  // Network answers for an older track are dropped
  private int requestId = 0;


  NowPlayingCard(@NonNull MainActivity mainActivity) {
    this.mainActivity = mainActivity;
    cardView = mainActivity.findViewById(R.id.now_playing_card);
    backgroundImageView = cardView.findViewById(R.id.now_playing_background);
    logoImageView = cardView.findViewById(R.id.now_playing_logo);
    titleTextView = cardView.findViewById(R.id.now_playing_title);
    artistTextView = cardView.findViewById(R.id.now_playing_artist);
    albumTextView = cardView.findViewById(R.id.now_playing_album);
    statsTextView = cardView.findViewById(R.id.now_playing_stats);
    stationTextView = cardView.findViewById(R.id.now_playing_station);
    sourceTextView = cardView.findViewById(R.id.now_playing_source);
    timeTextView = cardView.findViewById(R.id.now_playing_time);
    scrobbledTextView = cardView.findViewById(R.id.now_playing_scrobbled);
    dividerView = cardView.findViewById(R.id.now_playing_divider);
    sharedPreferences = Radios.getAppPreferences(mainActivity);
    // Rounded logo, like the buttons
    final GradientDrawable logoBackground = new GradientDrawable();
    logoBackground.setCornerRadius(5 * mainActivity.getResources().getDisplayMetrics().density);
    logoImageView.setClipToOutline(true);
    logoImageView.setBackground(logoBackground);
  }

  boolean isShowing() {
    return cardView.getVisibility() == View.VISIBLE;
  }

  void toggle() {
    if (isShowing()) {
      hide();
    } else {
      show();
    }
  }

  void showFor(@NonNull Radio radio) {
    setRadio(radio);
    show();
  }

  void show() {
    // Showing a past listen: back to the live track
    if (shownListen != null) {
      shownListen = null;
      if (radio == null) {
        hide();
      } else {
        refresh();
      }
      return;
    }
    // Already open (e.g. Play after Pause): nothing to do, no fade again
    if ((radio == null) || isShowing()) {
      return;
    }
    setVisible();
    refresh();
  }

  void hide() {
    final boolean wasShowing = isShowing();
    cardView.setVisibility(View.GONE);
    shownListen = null;
    if (wasShowing) {
      mainActivity.invalidateOptionsMenu();
    }
  }

  private void setVisible() {
    cardView.setVisibility(View.VISIBLE);
    cardView.setAlpha(0f);
    cardView.animate().alpha(1f).setDuration(150).start();
    mainActivity.invalidateOptionsMenu();
  }

  // A listen from the history: artwork, track, album, stats, station, time, scrobbles
  void showListen(@NonNull ListenHistory.Listen listen) {
    shownListen = listen;
    final int id = ++requestId;
    if (!isShowing()) {
      setVisible();
    }
    final Bitmap icon = HistoryFragment.getRadioIcon(mainActivity, listen.radioId);
    final Radio listenRadio = (listen.radioId == null) ? null : Radios.getInstance().getRadioFromId(listen.radioId);
    setStation(icon, stationLabel((listenRadio == null) ? null : listenRadio.getCatalogId(), listen.radioName));
    setLine(titleTextView, listen.title);
    setLine(artistTextView, listen.artist);
    setLine(timeTextView, mainActivity.getString(R.string.listened_at, HistoryFragment.formatTime(mainActivity, listen.time)));
    setLine(scrobbledTextView, listen.scrobbledTo.isEmpty() ? null :
      mainActivity.getString(R.string.scrobbled_to, String.join(", ", listen.scrobbledTo)));
    final TrackInfo cached = ((listen.artist == null) || (listen.title == null)) ? null : TrackInfo.getCached(listen.artist, listen.title);
    show(cached, null, icon);
    if (listen.album != null) {
      setLine(albumTextView, listen.album);
    }
    final String apiKey = sharedPreferences.getString(mainActivity.getString(R.string.key_lastfm_api_key), "").trim();
    executor.execute(() -> {
      final TrackInfo trackInfo = ((listen.artist == null) || (listen.title == null)) ? null :
        TrackInfo.lookup(apiKey, listen.artist, listen.title);
      final Bitmap artwork = TrackInfo.getBitmap((listen.artworkUrl != null) ? listen.artworkUrl :
        ((trackInfo == null) ? null : trackInfo.artworkUrl));
      handler.post(() -> {
        if ((id == requestId) && (shownListen == listen)) {
          show(trackInfo, artwork, icon);
          if (listen.album != null) {
            setLine(albumTextView, listen.album);
          }
        }
      });
    });
  }

  @Nullable
  private String stationLabel(@Nullable String catalogId, @Nullable String name) {
    final StationCatalog.Entry entry = StationCatalog.get(mainActivity).getEntry(catalogId);
    if ((entry == null) || (entry.location == null)) {
      return name;
    }
    return (name == null) ? entry.location : name + "  ·  " + entry.location;
  }

  private void setStation(@NonNull Bitmap icon, @Nullable String name) {
    final int iconSize = Math.round(24 * mainActivity.getResources().getDisplayMetrics().density);
    stationTextView.setCompoundDrawablesRelativeWithIntrinsicBounds(
      new BitmapDrawable(mainActivity.getResources(), Bitmap.createScaledBitmap(icon, iconSize, iconSize, true)), null, null, null);
    setLine(stationTextView, name);
  }

  void setRadio(@Nullable Radio radio) {
    if (this.radio != radio) {
      this.radio = radio;
      information = "";
      if (radio == null) {
        hide();
      } else if (isShowing()) {
        refresh();
      }
    }
  }

  void setInformation(@Nullable CharSequence displayTitle) {
    final String newInformation = (displayTitle == null) ? "" : displayTitle.toString().trim();
    if (!newInformation.equals(information)) {
      information = newInformation;
      if (isShowing()) {
        refresh();
      }
    }
  }

  private void refresh() {
    if ((radio == null) || (shownListen != null)) {
      return;
    }
    setLine(timeTextView, null);
    setLine(scrobbledTextView, null);
    final int id = ++requestId;
    final Bitmap icon = radio.getIcon();
    // Real radio logo before the station name (and its location, if known)
    setStation(icon, stationLabel(radio.getCatalogId(), radio.getName()));
    final String[] parts = Scrobbler.split(information);
    final String artist = (parts == null) ? null : parts[0];
    final String title = (parts == null) ? (information.isEmpty() ? null : information) : parts[1];
    setLine(titleTextView, title);
    setLine(artistTextView, artist);
    // Known already: shown at once, else radio logo until the lookup answers
    final TrackInfo cached = (parts == null) ? null : TrackInfo.getCached(artist, title);
    show(cached, null, icon);
    if (parts == null) {
      return;
    }
    final String apiKey = sharedPreferences.getString(mainActivity.getString(R.string.key_lastfm_api_key), "").trim();
    executor.execute(() -> {
      final TrackInfo trackInfo = TrackInfo.lookup(apiKey, artist, title);
      final Bitmap artwork = TrackInfo.getBitmap(trackInfo.artworkUrl);
      handler.post(() -> {
        if ((id == requestId) && (radio != null)) {
          show(trackInfo, artwork, icon);
        }
      });
    });
  }

  // Album, stats, artwork (radio logo as fallback) and where they come from
  private void show(@Nullable TrackInfo trackInfo, @Nullable Bitmap artwork, @NonNull Bitmap icon) {
    setArtwork((artwork == null) ? icon : artwork);
    setLine(albumTextView, (trackInfo == null) ? null : trackInfo.album);
    String stats = null;
    if ((trackInfo != null) && (trackInfo.listeners >= 0) && (trackInfo.plays >= 0)) {
      final NumberFormat numberFormat = NumberFormat.getInstance();
      stats = mainActivity.getString(R.string.lastfm_stats,
        numberFormat.format(trackInfo.listeners), numberFormat.format(trackInfo.plays));
    }
    setLine(statsTextView, stats);
    // Source line: only what was actually found
    final List<String> sources = new ArrayList<>();
    if ((trackInfo != null) && (artwork != null) && (trackInfo.artworkSource != null)) {
      sources.add(mainActivity.getString(R.string.source_artwork, trackInfo.artworkSource));
    }
    if ((trackInfo != null) && (trackInfo.albumSource != null)) {
      sources.add(mainActivity.getString(R.string.source_album, trackInfo.albumSource));
    }
    if (stats != null) {
      sources.add(mainActivity.getString(R.string.source_stats, TrackInfo.LAST_FM));
    }
    setLine(sourceTextView, sources.isEmpty() ? null : String.join("  ·  ", sources));
  }

  // Front image and blurred, dimmed background
  private void setArtwork(@NonNull Bitmap bitmap) {
    logoImageView.setImageBitmap(bitmap);
    // Cheap strong blur: tiny copy, scaled up with filtering
    backgroundImageView.setImageBitmap(Bitmap.createScaledBitmap(bitmap, 8, 8, true));
  }

  private void setLine(@NonNull TextView textView, @Nullable String text) {
    textView.setText(text);
    textView.setVisibility((text == null) ? View.GONE : View.VISIBLE);
  }
}
