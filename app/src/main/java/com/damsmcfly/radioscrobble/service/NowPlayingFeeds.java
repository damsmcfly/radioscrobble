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

package com.damsmcfly.radioscrobble.service;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.model.StationCatalog;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

// What stations are playing now, from the small now-playing feeds described in the station
// database (as Scrobblerad.io reads them). Audio streams are never opened.
public final class NowPlayingFeeds {
  private static final String LOG_TAG = NowPlayingFeeds.class.getSimpleName();
  // A station is fetched again after this time
  private static final long FRESH_MS = 60 * 1000L;
  // Older results are not shown any more
  private static final long SHOWN_MS = 10 * 60 * 1000L;
  private static final Pattern DEFAULT_TITLE_PATTERN =
    Pattern.compile("^(.*?)\\s+-\\s+(.*?)(?:\\s+-\\s+([^-\\n]*))?(?:\\s+-\\s+(.*))?$");
  private static final Pattern SPINITRON_PATTERN = Pattern.compile("_spinitron\\d+\\(\"(.+)\"\\);", Pattern.DOTALL);
  // Feeds read differently (web pages, XML, special services): not supported yet
  private static final String[] UNSUPPORTED = {
    "htmlString", "xmlString", "phpString", "jsonString", "stringPath", "cadencePath", "reverseArray"};
  private static final Map<String, Result> RESULTS = new ConcurrentHashMap<>();
  private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
  private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4);
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .build();

  private NowPlayingFeeds() {
  }

  // "Artist - Title" if known and recent, else null
  @Nullable
  public static String get(@Nullable StationCatalog.Entry entry) {
    if (entry == null) {
      return null;
    }
    final Result result = RESULTS.get(entry.id);
    return ((result == null) || (System.currentTimeMillis() - result.time > SHOWN_MS)) ? null : result.track;
  }

  // Stream title of the station being listened to, standing in for its web track when there is none
  @Nullable
  private static volatile String streamRadioId = null;
  @NonNull
  private static volatile String streamTitle = "";
  private static final java.util.List<Runnable> STREAM_LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<>();

  // Main thread. radioId null: nothing being listened to.
  public static void setStream(@Nullable String radioId, @Nullable String title) {
    final String newTitle = (radioId == null) ? "" : format(title);
    if (!equals(radioId, streamRadioId) || !newTitle.equals(streamTitle)) {
      streamRadioId = radioId;
      streamTitle = newTitle;
      STREAM_LISTENERS.forEach(Runnable::run);
    }
  }

  public static void addStreamListener(@NonNull Runnable listener) {
    STREAM_LISTENERS.add(listener);
  }

  public static void removeStreamListener(@NonNull Runnable listener) {
    STREAM_LISTENERS.remove(listener);
  }

  // What the pill shows: the web track, else the stream title if this station is the one being listened to
  @Nullable
  public static String getShown(@NonNull com.damsmcfly.radioscrobble.model.Radio radio, @Nullable StationCatalog.Entry entry) {
    final String track = get(entry);
    if (track != null) {
      return track;
    }
    return (radio.getId().equals(streamRadioId) && !streamTitle.isEmpty()) ? streamTitle : null;
  }

  // "Artist - Title" when the text splits that way, else as sent
  @NonNull
  public static String format(@Nullable String information) {
    if (information == null) {
      return "";
    }
    final String[] parts = com.damsmcfly.radioscrobble.service.Scrobbler.split(information);
    return (parts == null) ? information.trim() : (parts[0] + " - " + parts[1]);
  }

  public static boolean hasFeed(@NonNull StationCatalog.Entry entry) {
    return getUrl(entry) != null;
  }

  // Fetches stale stations; listener gets the ids whose track changed, on the main thread, once all are done
  public static void request(@NonNull Collection<StationCatalog.Entry> entries, @NonNull Consumer<Set<String>> listener) {
    final long now = System.currentTimeMillis();
    final Set<String> changed = ConcurrentHashMap.newKeySet();
    final Set<StationCatalog.Entry> toFetch = new HashSet<>();
    for (final StationCatalog.Entry entry : entries) {
      final Result result = RESULTS.get(entry.id);
      if (((result == null) || (now - result.time > FRESH_MS)) && hasFeed(entry) && IN_FLIGHT.add(entry.id)) {
        toFetch.add(entry);
      }
    }
    if (toFetch.isEmpty()) {
      return;
    }
    final AtomicInteger remaining = new AtomicInteger(toFetch.size());
    for (final StationCatalog.Entry entry : toFetch) {
      EXECUTOR.execute(() -> {
        String track = null;
        try {
          track = fetch(entry);
        } catch (Exception exception) {
          Log.d(LOG_TAG, "fetch failed: " + entry.id + ": " + exception.getMessage());
        }
        final Result previous = RESULTS.get(entry.id);
        RESULTS.put(entry.id, new Result(track, System.currentTimeMillis()));
        IN_FLIGHT.remove(entry.id);
        if ((previous == null) ? (track != null) : !equals(previous.track, track)) {
          changed.add(entry.id);
        }
        if ((remaining.decrementAndGet() == 0) && !changed.isEmpty()) {
          HANDLER.post(() -> listener.accept(changed));
        }
      });
    }
  }

  private static boolean equals(@Nullable String first, @Nullable String second) {
    return (first == null) ? (second == null) : first.equals(second);
  }

  @Nullable
  private static String getUrl(@NonNull StationCatalog.Entry entry) {
    final Map<String, Object> feed = entry.feed;
    if (feed.isEmpty() || entry.id.equals("rovr") || entry.id.equals("cbcmusic")) {
      return null;
    }
    for (final String key : UNSUPPORTED) {
      if (feed.containsKey(key)) {
        return null;
      }
    }
    final String spinPath = string(feed.get("spinPath"));
    if (spinPath != null) {
      return "https://widgets.spinitron.com/widget/now-playing-v2?callback=_spinitron206170750999458&station=" + spinPath +
        "&num=0&sharing=0&player=0&cover=0&merch=0&meta=0";
    }
    final String orbPath = string(feed.get("orbPath"));
    if (orbPath != null) {
      return "https://scraper2.onlineradiobox.com/" + orbPath + "?l=0";
    }
    final String nprPath = string(feed.get("nprPath"));
    if ((nprPath != null) && !feed.containsKey("dataPath")) {
      return "https://api.composer.nprstations.org/v1/widget/" + nprPath + "/tracks?format=json&limit=2&hide_amazon=false&hide_itunes=false&hide_arkiv=false&share_format=false";
    }
    // Scrobblerad.io's proxy only works around browser limits: the feed is read directly
    final String apiUrl = string(feed.get("apiUrl"));
    return ((apiUrl != null) && (string(feed.get("song")) != null)) ? apiUrl : null;
  }

  // UTF-8 when valid (whatever the header says), else Windows-1252: some feeds mislabel or mix them
  @NonNull
  private static String decode(@NonNull byte[] bytes) {
    try {
      return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    } catch (java.nio.charset.CharacterCodingException characterCodingException) {
      return new String(bytes, java.nio.charset.Charset.forName("windows-1252"));
    }
  }

  @Nullable
  private static String fetch(@NonNull StationCatalog.Entry entry) throws Exception {
    final String url = getUrl(entry);
    if (url == null) {
      return null;
    }
    final String body;
    try (final Response response = CLIENT.newCall(new Request.Builder().url(url).build()).execute()) {
      final ResponseBody responseBody = response.body();
      if (!response.isSuccessful() || (responseBody == null)) {
        return null;
      }
      body = decode(responseBody.bytes());
    }
    final Map<String, Object> feed = entry.feed;
    String title;
    String artist;
    if (feed.containsKey("spinPath")) {
      // Spinitron: JavaScript call wrapping an HTML fragment
      final Matcher matcher = SPINITRON_PATTERN.matcher(body);
      if (!matcher.find()) {
        return null;
      }
      final String html = matcher.group(1);
      final Document document = Jsoup.parse((html == null) ? "" : html.replace("\\\"", "\"").replace("\\/", "/"));
      title = text(document.selectFirst(".song"));
      artist = text(document.selectFirst(".artist"));
    } else if (feed.containsKey("orbPath")) {
      // Online Radio Box: "Artist - Title" in one field
      final Object json = new JSONTokener(body).nextValue();
      final Object dataPath = feed.get("dataPath");
      final String line = (dataPath instanceof Boolean) && (Boolean) dataPath ?
        string(getPath(json, "data.title")) :
        string(getPath(json, (dataPath instanceof String) ? (String) dataPath : "title"));
      if (line == null) {
        return null;
      }
      final Matcher matcher = getTitlePattern(feed).matcher(line);
      if (!matcher.find()) {
        return null;
      }
      artist = matcher.group(1);
      title = (matcher.groupCount() >= 2) ? matcher.group(2) : null;
    } else {
      // Station's own JSON feed, read with the paths of the station database
      final Object json = new JSONTokener(body).nextValue();
      title = string(getPath(json, string(feed.get("song"))));
      artist = string(getPath(json, string(feed.get("artist"))));
      if ((title == null) && feed.containsKey("altPath")) {
        title = string(getPath(json, string(feed.get("song2"))));
        artist = string(getPath(json, string(feed.get("artist2"))));
      }
    }
    if (Boolean.TRUE.equals(feed.get("flipMeta"))) {
      final String swap = title;
      title = artist;
      artist = swap;
    }
    title = clean(title);
    artist = clean(artist);
    // No artist: air break, talk or jingle
    if ((title == null) || (artist == null) || isFiltered(entry, title, artist)) {
      return null;
    }
    return artist + " - " + title;
  }

  // Words of the station database marking non-music items, and the station's own name
  private static boolean isFiltered(@NonNull StationCatalog.Entry entry, @NonNull String title, @NonNull String artist) {
    final Set<String> words = new HashSet<>();
    final Object filter = entry.feed.get("filter");
    if (filter instanceof List) {
      for (final Object word : (List<?>) filter) {
        if ((word instanceof String) && !((String) word).isEmpty()) {
          words.add(((String) word).toLowerCase());
        }
      }
    }
    words.add(entry.name.toLowerCase());
    final String text = (title + " " + artist).toLowerCase();
    for (final String word : words) {
      if (text.contains(word)) {
        return true;
      }
    }
    return false;
  }

  // Regex literal of the station database ("/.../i"), or the usual "Artist - Title"
  @NonNull
  private static Pattern getTitlePattern(@NonNull Map<String, Object> feed) {
    final String literal = string(feed.get("pathRegex"));
    if ((literal != null) && literal.startsWith("/") && (literal.lastIndexOf('/') > 0)) {
      final int end = literal.lastIndexOf('/');
      try {
        return Pattern.compile(literal.substring(1, end), literal.substring(end + 1).contains("i") ? Pattern.CASE_INSENSITIVE : 0);
      } catch (Exception exception) {
        Log.d(LOG_TAG, "pathRegex not usable: " + literal);
      }
    }
    return DEFAULT_TITLE_PATTERN;
  }

  // Dot path in JSON: "results.0.artist"
  @Nullable
  private static Object getPath(@Nullable Object json, @Nullable String path) {
    if ((json == null) || (path == null) || path.trim().isEmpty()) {
      return null;
    }
    Object current = json;
    for (final String part : path.split("\\.")) {
      if (current instanceof JSONObject) {
        current = ((JSONObject) current).opt(part);
      } else if (current instanceof JSONArray) {
        try {
          current = ((JSONArray) current).opt(Integer.parseInt(part));
        } catch (NumberFormatException numberFormatException) {
          return null;
        }
      } else {
        return null;
      }
      if ((current == null) || (current == JSONObject.NULL)) {
        return null;
      }
    }
    return current;
  }

  @Nullable
  private static String string(@Nullable Object value) {
    if ((value instanceof String) || (value instanceof Number)) {
      final String text = value.toString().trim();
      return text.isEmpty() ? null : text;
    }
    return null;
  }

  @Nullable
  private static String text(@Nullable Element element) {
    return (element == null) ? null : element.text();
  }

  // HTML entities decoded, spaces tidied
  @Nullable
  private static String clean(@Nullable String text) {
    if (text == null) {
      return null;
    }
    // Accents sent as a letter plus a separate mark ("e" + "´") joined into one character
    final String cleaned = java.text.Normalizer.normalize(Jsoup.parse(text).text(), java.text.Normalizer.Form.NFC)
      .replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
    return cleaned.isEmpty() ? null : cleaned;
  }

  private static final class Result {
    @Nullable
    final String track;
    final long time;

    Result(@Nullable String track, long time) {
      this.track = track;
      this.time = time;
    }
  }
}
