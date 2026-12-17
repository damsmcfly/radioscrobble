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

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Listens of all radios, newest first, kept on disk (up to MAX_LISTENS).
// Used from the main thread; disk writes happen on a background thread.
public final class ListenHistory {
  public static final int MAX_LISTENS = 500;
  // Same track again within this delay (e.g. back to the first radio): not a new listen
  private static final long SAME_TRACK_GAP_MS = 10 * 60 * 1000;
  private static final String LOG_TAG = ListenHistory.class.getSimpleName();
  private static final String FILE_NAME = "listen_history.json";
  @Nullable
  private static ListenHistory instance = null;
  @NonNull
  private final File file;
  private final List<Listen> listens = new ArrayList<>();
  private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
  private final ExecutorService writer = Executors.newSingleThreadExecutor();
  private final Handler handler = new Handler(Looper.getMainLooper());

  private ListenHistory(@NonNull Context context) {
    file = new File(context.getFilesDir(), FILE_NAME);
    try {
      if (file.exists()) {
        final JSONArray array = new JSONArray(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        for (int i = 0; (i < array.length()) && (i < MAX_LISTENS); i++) {
          listens.add(Listen.fromJson(array.getJSONObject(i)));
        }
      }
    } catch (Exception exception) {
      Log.w(LOG_TAG, "History could not be read", exception);
    }
  }

  @NonNull
  public static synchronized ListenHistory getInstance(@NonNull Context context) {
    if (instance == null) {
      instance = new ListenHistory(context.getApplicationContext());
    }
    return instance;
  }

  // Copy, newest first
  @NonNull
  public List<Listen> getListens() {
    return new ArrayList<>(listens);
  }

  public void addListener(@NonNull Runnable listener) {
    listeners.add(listener);
  }

  public void removeListener(@NonNull Runnable listener) {
    listeners.remove(listener);
  }

  @NonNull
  public Listen add(@NonNull String information, @Nullable String artist, @Nullable String title,
                    @Nullable String radioId, @Nullable String radioName) {
    final long now = System.currentTimeMillis();
    for (final Listen recent : listens) {
      if (now - recent.time > SAME_TRACK_GAP_MS) {
        break;
      }
      if (recent.information.equalsIgnoreCase(information)) {
        return recent;
      }
    }
    final Listen listen = new Listen();
    listen.time = now;
    listen.information = information;
    listen.artist = artist;
    listen.title = title;
    listen.radioId = radioId;
    listen.radioName = radioName;
    listens.add(0, listen);
    while (listens.size() > MAX_LISTENS) {
      listens.remove(listens.size() - 1);
    }
    changed();
    return listen;
  }

  public void remove(@NonNull Listen listen) {
    if (listens.remove(listen)) {
      changed();
    }
  }

  public void clear() {
    listens.clear();
    changed();
  }

  // Undo: put listens back, newest first
  public void restore(@NonNull List<Listen> restored) {
    for (final Listen listen : restored) {
      if (!listens.contains(listen)) {
        listens.add(listen);
      }
    }
    listens.sort((a, b) -> Long.compare(b.time, a.time));
    while (listens.size() > MAX_LISTENS) {
      listens.remove(listens.size() - 1);
    }
    changed();
  }

  // A listen was completed (album, artwork, scrobbles)
  public void changed() {
    save();
    handler.post(() -> {
      for (final Runnable listener : listeners) {
        listener.run();
      }
    });
  }

  private void save() {
    final JSONArray array = new JSONArray();
    for (final Listen listen : listens) {
      try {
        array.put(listen.toJson());
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Listen not saved", exception);
      }
    }
    final String content = array.toString();
    writer.execute(() -> {
      final File temporary = new File(file.getPath() + ".tmp");
      try (FileOutputStream outputStream = new FileOutputStream(temporary)) {
        outputStream.write(content.getBytes(StandardCharsets.UTF_8));
      } catch (Exception exception) {
        Log.w(LOG_TAG, "History could not be written", exception);
        return;
      }
      if (!temporary.renameTo(file)) {
        Log.w(LOG_TAG, "History could not be replaced");
      }
    });
  }

  public static final class Listen {
    public long time;
    @NonNull
    public String information = "";
    @Nullable
    public String artist;
    @Nullable
    public String title;
    @Nullable
    public String album;
    @Nullable
    public String artworkUrl;
    @Nullable
    public String thumbnailUrl;
    @Nullable
    public String radioId;
    @Nullable
    public String radioName;
    // Platforms the listen was scrobbled to (e.g. "Last.fm")
    @NonNull
    public final List<String> scrobbledTo = new ArrayList<>();

    @NonNull
    private static Listen fromJson(@NonNull JSONObject json) {
      final Listen listen = new Listen();
      listen.time = json.optLong("time");
      listen.information = json.optString("information");
      listen.artist = optString(json, "artist");
      listen.title = optString(json, "title");
      listen.album = optString(json, "album");
      listen.artworkUrl = optString(json, "artworkUrl");
      listen.thumbnailUrl = optString(json, "thumbnailUrl");
      listen.radioId = optString(json, "radioId");
      listen.radioName = optString(json, "radioName");
      final JSONArray scrobbled = json.optJSONArray("scrobbledTo");
      if (scrobbled != null) {
        for (int i = 0; i < scrobbled.length(); i++) {
          listen.scrobbledTo.add(scrobbled.optString(i));
        }
      }
      return listen;
    }

    @Nullable
    private static String optString(@NonNull JSONObject json, @NonNull String name) {
      return (json.isNull(name) || json.optString(name).isEmpty()) ? null : json.optString(name);
    }

    @NonNull
    private JSONObject toJson() throws Exception {
      return new JSONObject()
        .put("time", time)
        .put("information", information)
        .put("artist", artist)
        .put("title", title)
        .put("album", album)
        .put("artworkUrl", artworkUrl)
        .put("thumbnailUrl", thumbnailUrl)
        .put("radioId", radioId)
        .put("radioName", radioName)
        .put("scrobbledTo", new JSONArray(scrobbledTo));
    }
  }
}
