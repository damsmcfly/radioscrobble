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


package com.damsmcfly.radioscrobble.model;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// Station database: built-in stations (assets/stations, never modified) and custom
// stations (files/custom_stations), both in the same JavaScript format:
//   js/stations.js           id -> { stationName, tags }   (ids may be grouped: group -> id -> {...})
//   js/stations/<group>.js   group -> { shared fields, id -> {...} } or id -> {...}
//   img/stations/<id>.png    icon
public final class StationCatalog {
  public static final String CUSTOM_PREFIX = "custom-";
  private static final String LOG_TAG = StationCatalog.class.getSimpleName();
  private static final String BUILT_IN_ROOT = "stations";
  private static final String CUSTOM_ROOT = "custom_stations";
  private static final String KEY_REMOVED = "key_removed_catalog_stations";
  // Tags that describe what kind of station it is
  private static final Map<String, String> FORMATS = new LinkedHashMap<>();
  // Tags that are not filters
  private static final Set<String> IGNORED_TAGS = new HashSet<>();
  private static final Map<String, String> GENRE_LABELS = new HashMap<>();
  // Station tags that are not ISO country codes
  private static final Map<String, String> COUNTRY_CODES = new HashMap<>();
  @Nullable
  private static StationCatalog instance = null;

  static {
    FORMATS.put("public", "Public radio");
    FORMATS.put("npr", "NPR");
    FORMATS.put("college", "College radio");
    FORMATS.put("community", "Community radio");
    FORMATS.put("independent", "Independent");
    FORMATS.put("corp", "Commercial");
    FORMATS.put("online", "Online only");
    FORMATS.put("justmusic", "Music only");
    FORMATS.put("soma", "SomaFM");
    FORMATS.put("aaa", "Adult album alternative");
    FORMATS.put("top40", "Top 40");
    FORMATS.put("local", "Local");
    IGNORED_TAGS.add("top");
    IGNORED_TAGS.add("hidden");
    IGNORED_TAGS.add("");
    GENRE_LABELS.put("alt", "Alternative");
    GENRE_LABELS.put("rnb", "R&B");
    GENRE_LABELS.put("r&b", "R&B");
    GENRE_LABELS.put("hiphop", "Hip-hop");
    GENRE_LABELS.put("newwave", "New wave");
    GENRE_LABELS.put("global", "World");
    GENRE_LABELS.put("classic", "Classic hits");
    GENRE_LABELS.put("unsigned", "Unsigned artists");
    GENRE_LABELS.put("80s", "80s");
    GENRE_LABELS.put("60s", "60s");
    COUNTRY_CODES.put("uk", "GB");
  }

  // All entries, built-in first (database order), then custom
  private final Map<String, Entry> entries = new LinkedHashMap<>();

  private StationCatalog(@NonNull Context context) {
    load(context, false);
    load(context, true);
  }

  @NonNull
  public static synchronized StationCatalog get(@NonNull Context context) {
    if (instance == null) {
      instance = new StationCatalog(context.getApplicationContext());
    }
    return instance;
  }

  // Radios not yet in the list are added (built-in removed by the user excepted). Background work.
  private static final List<Runnable> SYNC_LISTENERS = new ArrayList<>();
  private static volatile boolean isSyncing = false;
  // Format filter value for the favourites
  public static final String FAVORITES_FORMAT = "favorites";

  // True while built-in stations are being added to the list
  public static boolean isSyncing() {
    return isSyncing;
  }

  // Told on the main thread when adding stations is over
  public static void addSyncListener(@NonNull Runnable listener) {
    SYNC_LISTENERS.add(listener);
  }

  public static void removeSyncListener(@NonNull Runnable listener) {
    SYNC_LISTENERS.remove(listener);
  }

  public static void sync(@NonNull Context context) {
    final Context appContext = context.getApplicationContext();
    isSyncing = true;
    new Thread(() -> {
      final StationCatalog catalog = get(appContext);
      final Radios radios = Radios.getInstance();
      final Set<String> present = new HashSet<>();
      for (final Radio radio : new ArrayList<>(radios)) {
        if (radio.getCatalogId() != null) {
          present.add(radio.getCatalogId());
        }
      }
      final Set<String> removed = getPreferences(appContext).getStringSet(KEY_REMOVED, Collections.emptySet());
      // Logos are decoded, resized and re-encoded: done on all cores.
      // All stations are added at once, so the list appears complete.
      final Handler handler = new Handler(Looper.getMainLooper());
      final ExecutorService executor = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors()));
      final List<Future<Radio>> futures = new ArrayList<>();
      for (final Entry entry : catalog.getEntries()) {
        if (!present.contains(entry.id) && !removed.contains(entry.id)) {
          futures.add(executor.submit(() -> catalog.toRadio(appContext, entry)));
        }
      }
      final List<Radio> batch = new ArrayList<>();
      for (final Future<Radio> future : futures) {
        try {
          final Radio radio = future.get();
          if (radio != null) {
            batch.add(radio);
          }
        } catch (Exception exception) {
          Log.w(LOG_TAG, "sync: station not converted", exception);
        }
      }
      executor.shutdown();
      // Stations still with the generic icon, and a logo in the database now (shipped later)
      final Map<Radio, Bitmap> newLogos = new HashMap<>();
      final Bitmap genericIcon = Radio.normalize(BitmapFactory.decodeResource(appContext.getResources(), R.drawable.ic_radio_gray));
      for (final Radio radio : new ArrayList<>(radios)) {
        final Entry entry = catalog.getEntry(radio.getCatalogId());
        if ((entry != null) && isSameImage(radio.getIcon(), genericIcon)) {
          final InputStream iconStream = catalog.open(appContext, entry.isCustom, "img/stations/" + entry.id + ".png");
          if (iconStream != null) {
            try (InputStream in = iconStream) {
              final Bitmap logo = BitmapFactory.decodeStream(in);
              if (logo != null) {
                newLogos.put(radio, logo);
              }
            } catch (Exception exception) {
              Log.w(LOG_TAG, "sync: logo not read: " + entry.id, exception);
            }
          }
        }
      }
      final List<Radio> toAdd = batch;
      handler.post(() -> {
        if (!toAdd.isEmpty()) {
          radios.addAll(toAdd);
        }
        for (final Map.Entry<Radio, Bitmap> newLogo : newLogos.entrySet()) {
          newLogo.getKey().setIcon(newLogo.getValue());
          radios.modify(newLogo.getKey());
        }
        // New stream from corrections.json: followed, unless the user changed it
        for (final Radio radio : new ArrayList<>(radios)) {
          final Entry entry = (radio.getCatalogId() == null) ? null : catalog.getEntry(radio.getCatalogId());
          if ((entry != null) && (entry.replacedStreamUrl != null) && (entry.streamUrl != null) &&
            entry.replacedStreamUrl.equals(radio.getURL().toString())) {
            try {
              radio.setURL(new URL(entry.streamUrl));
              radios.modify(radio);
            } catch (Exception exception) {
              Log.w(LOG_TAG, "sync: stream not updated: " + entry.id, exception);
            }
          }
        }
        // Hidden since installed: taken off the list, but not marked as removed by the user, so they come back if shown again
        for (final Radio radio : new ArrayList<>(radios)) {
          final String id = radio.getCatalogId();
          if ((id != null) && catalog.hidden.contains(id)) {
            radios.remove(radio);
            if (!removed.contains(id)) {
              final Set<String> nowRemoved = getRemoved(appContext);
              nowRemoved.remove(id);
              getPreferences(appContext).edit().putStringSet(KEY_REMOVED, nowRemoved).apply();
            }
          }
        }
        isSyncing = false;
        new ArrayList<>(SYNC_LISTENERS).forEach(Runnable::run);
      });
    }).start();
  }

  private static boolean isSameImage(@NonNull Bitmap bitmap, @NonNull Bitmap other) {
    final int width = bitmap.getWidth();
    final int height = bitmap.getHeight();
    if ((width != other.getWidth()) || (height != other.getHeight())) {
      return false;
    }
    final int[] pixels = new int[width * height];
    final int[] otherPixels = new int[width * height];
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
    other.getPixels(otherPixels, 0, width, 0, 0, width, height);
    return java.util.Arrays.equals(pixels, otherPixels);
  }

  // Removed built-in stations still in the database: id -> name, sorted by name
  @NonNull
  public static Map<String, String> getRestorable(@NonNull Context context) {
    final StationCatalog catalog = get(context);
    final List<Entry> restorable = new ArrayList<>();
    for (final String id : getRemoved(context)) {
      final Entry entry = catalog.getEntry(id);
      if ((entry != null) && !entry.isCustom) {
        restorable.add(entry);
      }
    }
    restorable.sort((entry, other) -> entry.name.compareToIgnoreCase(other.name));
    final Map<String, String> result = new java.util.LinkedHashMap<>();
    for (final Entry entry : restorable) {
      result.put(entry.id, entry.name);
    }
    return result;
  }

  // Back in the list at the next sync, done now
  public static void restore(@NonNull Context context, @NonNull Set<String> ids) {
    final Set<String> removed = getRemoved(context);
    removed.removeAll(ids);
    getPreferences(context).edit().putStringSet(KEY_REMOVED, removed).apply();
    sync(context);
  }

  // Database stations the user removed (backup)
  @NonNull
  public static Set<String> getRemoved(@NonNull Context context) {
    return new HashSet<>(getPreferences(context).getStringSet(KEY_REMOVED, Collections.emptySet()));
  }

  public static void addRemoved(@NonNull Context context, @NonNull Set<String> ids) {
    final Set<String> removed = getRemoved(context);
    removed.addAll(ids);
    getPreferences(context).edit().putStringSet(KEY_REMOVED, removed).apply();
  }

  @NonNull
  private static SharedPreferences getPreferences(@NonNull Context context) {
    return Radios.getAppPreferences(context);
  }

  @NonNull
  private static String label(@NonNull String tag) {
    final String known = GENRE_LABELS.get(tag);
    return (known != null) ? known : tag.substring(0, 1).toUpperCase(Locale.ROOT) + tag.substring(1);
  }

  @NonNull
  private static String jsString(@Nullable String value) {
    return "\"" + ((value == null) ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"")) + "\"";
  }

  @NonNull
  private static String read(@NonNull InputStream inputStream) throws Exception {
    try (InputStream in = inputStream) {
      final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      final byte[] buffer = new byte[16384];
      int count;
      while ((count = in.read(buffer)) > 0) {
        out.write(buffer, 0, count);
      }
      return out.toString("UTF-8");
    }
  }

  @Nullable
  private static String string(@Nullable Object value) {
    return (value instanceof String) && !((String) value).isEmpty() ? (String) value : null;
  }

  @NonNull
  public List<Entry> getEntries() {
    return new ArrayList<>(entries.values());
  }

  @Nullable
  public Entry getEntry(@Nullable String id) {
    return (id == null) ? null : entries.get(id);
  }

  // Filter values present in the database, label -> tag
  @NonNull
  public Map<String, String> getCountries() {
    // Sorted by name, shown with the flag first
    final TreeMap<String, Entry> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (final Entry entry : entries.values()) {
      if (entry.country != null) {
        byName.put(entry.getCountryName(), entry);
      }
    }
    final Map<String, String> result = new LinkedHashMap<>();
    for (final Map.Entry<String, Entry> item : byName.entrySet()) {
      final String flag = item.getValue().getCountryFlag();
      result.put((flag.isEmpty() ? "" : flag + "  ") + item.getKey(), item.getValue().country);
    }
    return result;
  }


  @NonNull
  public Map<String, String> getFormats(@NonNull Context context) {
    final Map<String, String> result = new LinkedHashMap<>();
    // Favourites first, as a format of their own
    for (final Radio radio : new ArrayList<>(Radios.getInstance())) {
      if (radio.isPreferred()) {
        result.put(context.getString(R.string.favorites_filter), FAVORITES_FORMAT);
        break;
      }
    }
    for (final Map.Entry<String, String> format : FORMATS.entrySet()) {
      for (final Entry entry : entries.values()) {
        if (entry.formats.contains(format.getKey())) {
          result.put(format.getValue(), format.getKey());
          break;
        }
      }
    }
    return result;
  }

  @NonNull
  public Map<String, String> getGenres() {
    final TreeMap<String, String> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (final Entry entry : entries.values()) {
      for (final String genre : entry.genres) {
        result.put(label(genre), genre);
      }
    }
    return result;
  }

  // Custom station from a radio added by the user; returns its catalogue id
  @NonNull
  public synchronized String saveCustom(@NonNull Context context, @NonNull Radio radio) {
    String id = radio.getCatalogId();
    if ((id == null) || !id.startsWith(CUSTOM_PREFIX)) {
      id = CUSTOM_PREFIX + System.currentTimeMillis();
    }
    final Entry entry = new Entry(id, radio.getName(), true);
    final Entry previous = entries.get(id);
    if (previous != null) {
      entry.tags.addAll(previous.tags);
      entry.location = previous.location;
      entry.timezone = previous.timezone;
    }
    entry.streamUrl = radio.getURL().toString();
    entry.webUrl = (radio.getWebPageURL() == null) ? null : radio.getWebPageURL().toString();
    entries.put(id, entry);
    final File root = new File(context.getFilesDir(), CUSTOM_ROOT);
    try {
      // One file per station...
      final File stationFile = new File(root, "js/stations/" + id + ".js");
      write(stationFile, "const stationData = {\n  " + jsString(id) + ": {\n" +
        "    location: " + jsString(entry.location) + ",\n" +
        "    webUrl: " + jsString(entry.webUrl) + ",\n" +
        "    streamUrl: " + jsString(entry.streamUrl) + ",\n" +
        "    timezone: " + jsString(entry.timezone) + ",\n" +
        "  }\n};\n");
      // ...its icon...
      final File iconFile = new File(root, "img/stations/" + id + ".png");
      //noinspection ResultOfMethodCallIgnored
      iconFile.getParentFile().mkdirs();
      try (OutputStream outputStream = new FileOutputStream(iconFile)) {
        radio.getIcon().compress(Bitmap.CompressFormat.PNG, 100, outputStream);
      }
      // ...and the list
      writeCustomList(root);
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Custom station not saved", exception);
    }
    return id;
  }

  // The user removed a radio: custom files are deleted, a built-in station is not added back
  public synchronized void onRemoved(@NonNull Context context, @NonNull Radio radio) {
    final String id = radio.getCatalogId();
    if (id == null) {
      return;
    }
    if (id.startsWith(CUSTOM_PREFIX)) {
      entries.remove(id);
      final File root = new File(context.getFilesDir(), CUSTOM_ROOT);
      //noinspection ResultOfMethodCallIgnored
      new File(root, "js/stations/" + id + ".js").delete();
      //noinspection ResultOfMethodCallIgnored
      new File(root, "img/stations/" + id + ".png").delete();
      try {
        writeCustomList(root);
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Custom list not saved", exception);
      }
    } else {
      final SharedPreferences preferences = getPreferences(context);
      final Set<String> removed = new HashSet<>(preferences.getStringSet(KEY_REMOVED, Collections.emptySet()));
      removed.add(id);
      preferences.edit().putStringSet(KEY_REMOVED, removed).apply();
    }
  }

  // A radio came back (e.g. Undo after a delete)
  public void onAdded(@NonNull Context context, @NonNull Radio radio) {
    final String id = radio.getCatalogId();
    if (id == null) {
      return;
    }
    if (id.startsWith(CUSTOM_PREFIX)) {
      if (!entries.containsKey(id)) {
        saveCustom(context, radio);
      }
    } else {
      final SharedPreferences preferences = getPreferences(context);
      final Set<String> removed = new HashSet<>(preferences.getStringSet(KEY_REMOVED, Collections.emptySet()));
      if (removed.remove(id)) {
        preferences.edit().putStringSet(KEY_REMOVED, removed).apply();
      }
    }
  }

  private void writeCustomList(@NonNull File root) throws Exception {
    final StringBuilder list = new StringBuilder("const stations = {\n");
    for (final Entry entry : entries.values()) {
      if (entry.isCustom) {
        final StringBuilder tags = new StringBuilder();
        for (final String tag : entry.tags) {
          tags.append((tags.length() == 0) ? "" : ", ").append(jsString(tag));
        }
        list.append("  ").append(jsString(entry.id)).append(": {\n")
          .append("    stationName: ").append(jsString(entry.name)).append(",\n")
          .append("    tags: [").append(tags).append("],\n")
          .append("  },\n");
      }
    }
    list.append("};\nexport default stations;\n");
    write(new File(root, "js/stations.js"), list.toString());
  }

  private void write(@NonNull File file, @NonNull String content) throws Exception {
    //noinspection ResultOfMethodCallIgnored
    file.getParentFile().mkdirs();
    try (OutputStream outputStream = new FileOutputStream(file)) {
      outputStream.write(content.getBytes(StandardCharsets.UTF_8));
    }
  }

  @Nullable
  private InputStream open(@NonNull Context context, boolean isCustom, @NonNull String path) {
    try {
      if (isCustom) {
        final File file = new File(new File(context.getFilesDir(), CUSTOM_ROOT), path);
        return file.exists() ? Files.newInputStream(file.toPath()) : null;
      }
      return context.getAssets().open(BUILT_IN_ROOT + "/" + path);
    } catch (Exception exception) {
      return null;
    }
  }

  // Built-in stations not shown (assets/stations/corrections.json)
  private final Set<String> hidden = new HashSet<>();

  // Fields replaced on built-in stations, and stations missing from the index
  private final Map<String, Map<String, Object>> correctedFields = new HashMap<>();
  private final Map<String, Map<String, Object>> added = new HashMap<>();

  private void loadCorrections(@NonNull Context context) {
    try {
      final org.json.JSONObject corrections = new org.json.JSONObject(read(context.getAssets().open(BUILT_IN_ROOT + "/corrections.json")));
      final org.json.JSONArray array = corrections.optJSONArray("hidden");
      for (int i = 0; (array != null) && (i < array.length()); i++) {
        hidden.add(array.getString(i));
      }
      readStations(corrections.optJSONObject("fields"), correctedFields);
      readStations(corrections.optJSONObject("added"), added);
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Corrections not read", exception);
    }
  }

  private static void readStations(@Nullable org.json.JSONObject json, @NonNull Map<String, Map<String, Object>> stations)
    throws org.json.JSONException {
    if (json == null) {
      return;
    }
    for (final java.util.Iterator<String> ids = json.keys(); ids.hasNext(); ) {
      final String id = ids.next();
      final org.json.JSONObject station = json.getJSONObject(id);
      final Map<String, Object> fields = new HashMap<>();
      for (final java.util.Iterator<String> keys = station.keys(); keys.hasNext(); ) {
        final String key = keys.next();
        final Object value = station.get(key);
        if (value instanceof org.json.JSONArray) {
          final List<Object> list = new ArrayList<>();
          for (int i = 0; i < ((org.json.JSONArray) value).length(); i++) {
            list.add(((org.json.JSONArray) value).get(i));
          }
          fields.put(key, list);
        } else {
          fields.put(key, value);
        }
      }
      stations.put(id, fields);
    }
  }

  private void load(@NonNull Context context, boolean isCustom) {
    if (!isCustom) {
      loadCorrections(context);
    }
    final InputStream listStream = open(context, isCustom, "js/stations.js");
    if (listStream == null) {
      return;
    }
    try {
      final Map<String, Object> list = JsLiteralParser.parseAssignedObject(read(listStream));
      for (final Map.Entry<String, Object> item : list.entrySet()) {
        if (!(item.getValue() instanceof Map) || (!isCustom && hidden.contains(item.getKey()))) {
          continue;
        }
        //noinspection unchecked
        final Map<String, Object> value = (Map<String, Object>) item.getValue();
        final Map<String, Object> data = loadData(context, isCustom, item.getKey());
        if (value.containsKey("stationName")) {
          addEntry(item.getKey(), value, data, null, isCustom);
        } else {
          // Group of stations sharing a file
          for (final Map.Entry<String, Object> child : value.entrySet()) {
            if ((child.getValue() instanceof Map) && ((Map<?, ?>) child.getValue()).containsKey("stationName")) {
              //noinspection unchecked
              addEntry(item.getKey() + "." + child.getKey(), (Map<String, Object>) child.getValue(), data, child.getKey(), isCustom);
            }
          }
        }
      }
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Station list not read (custom: " + isCustom + ")", exception);
    }
    // Stations of our own, missing from the index
    if (!isCustom) {
      for (final Map.Entry<String, Map<String, Object>> station : added.entrySet()) {
        if (!entries.containsKey(station.getKey())) {
          addEntry(station.getKey(), station.getValue(), station.getValue(), null, false);
        }
      }
    }
  }

  // Content of js/stations/<group>.js for the group (or single station)
  @NonNull
  private Map<String, Object> loadData(@NonNull Context context, boolean isCustom, @NonNull String group) {
    final InputStream inputStream = open(context, isCustom, "js/stations/" + group + ".js");
    if (inputStream != null) {
      try {
        final Object data = JsLiteralParser.parseAssignedObject(read(inputStream)).get(group);
        if (data instanceof Map) {
          //noinspection unchecked
          return (Map<String, Object>) data;
        }
      } catch (Exception exception) {
        Log.w(LOG_TAG, "Station data not read: " + group, exception);
      }
    }
    return Collections.emptyMap();
  }

  private void addEntry(@NonNull String id, @NonNull Map<String, Object> listItem, @NonNull Map<String, Object> data,
                        @Nullable String child, boolean isCustom) {
    final Entry entry = new Entry(id, (String) listItem.get("stationName"), isCustom);
    final Object tags = listItem.get("tags");
    if (tags instanceof List) {
      for (final Object tag : (List<?>) tags) {
        if (tag instanceof String) {
          entry.tags.add(((String) tag).toLowerCase(Locale.ROOT).trim());
        }
      }
    }
    // Group fields, then the station's own fields
    final Map<String, Object> fields = new HashMap<>();
    for (final Map.Entry<String, Object> field : data.entrySet()) {
      if (!(field.getValue() instanceof Map)) {
        fields.put(field.getKey(), field.getValue());
      }
    }
    if ((child != null) && (data.get(child) instanceof Map)) {
      //noinspection unchecked
      fields.putAll((Map<String, Object>) data.get(child));
    }
    // Our corrections over the station file; the replaced stream kept to update lists holding it
    final Map<String, Object> corrected = isCustom ? null : correctedFields.get(id);
    if (corrected != null) {
      final String originalStreamUrl = string(fields.get("streamUrl"));
      fields.putAll(corrected);
      if ((originalStreamUrl != null) && !originalStreamUrl.equals(string(fields.get("streamUrl")))) {
        entry.replacedStreamUrl = originalStreamUrl;
      }
    }
    entry.streamUrl = string(fields.get("streamUrl"));
    entry.webUrl = string(fields.get("webUrl"));
    entry.location = string(fields.get("location"));
    entry.timezone = string(fields.get("timezone"));
    if (!isCustom) {
      entry.feed = fields;
    }
    entry.classify();
    if (entry.streamUrl != null) {
      entries.put(id, entry);
    }
  }

  // Radio for an entry (icon from the database, or the generic radio icon)
  @Nullable
  Radio toRadio(@NonNull Context context, @NonNull Entry entry) {
    try {
      Bitmap icon = null;
      final InputStream iconStream = open(context, entry.isCustom, "img/stations/" + entry.id + ".png");
      if (iconStream != null) {
        try (InputStream in = iconStream) {
          icon = BitmapFactory.decodeStream(in);
        }
      }
      if (icon == null) {
        icon = BitmapFactory.decodeResource(context.getResources(), R.drawable.ic_radio_gray);
      }
      final Radio radio = new Radio(entry.name, icon, new URL(entry.streamUrl),
        (entry.webUrl == null) ? null : new URL(entry.webUrl));
      radio.setCatalogId(entry.id);
      return radio;
    } catch (Exception exception) {
      Log.w(LOG_TAG, "Station not usable: " + entry.id, exception);
      return null;
    }
  }

  public static final class Entry {
    @NonNull
    public final String id;
    @NonNull
    public final String name;
    public final boolean isCustom;
    public final List<String> tags = new ArrayList<>();
    // Stream of the station file, replaced by corrections.json
    @Nullable
    String replacedStreamUrl = null;
    public final List<String> formats = new ArrayList<>();
    public final List<String> genres = new ArrayList<>();
    @Nullable
    public String country;
    @Nullable
    public String streamUrl;
    @Nullable
    public String webUrl;
    @Nullable
    public String location;
    @Nullable
    public String timezone;
    // Station's fields (now-playing feed description); empty for custom stations
    @NonNull
    public Map<String, Object> feed = Collections.emptyMap();

    private Entry(@NonNull String id, @Nullable String name, boolean isCustom) {
      this.id = id;
      this.name = (name == null) ? id : name;
      this.isCustom = isCustom;
    }

    // Tags split into country, formats and genres
    private void classify() {
      for (final String tag : tags) {
        if (IGNORED_TAGS.contains(tag)) {
          continue;
        }
        if ((tag.length() == 2) && Character.isLetter(tag.charAt(0)) && Character.isLetter(tag.charAt(1))) {
          if (country == null) {
            country = tag;
          }
        } else if (FORMATS.containsKey(tag)) {
          formats.add(tag);
        } else {
          genres.add(tag.equals("r&b") ? "rnb" : tag);
        }
      }
    }

    @NonNull
    public String getCountryName() {
      if (country == null) {
        return "";
      }
      final String code = getCountryCode();
      final String name = new Locale("", code).getDisplayCountry();
      return name.isEmpty() ? code : name;
    }

    @NonNull
    private String getCountryCode() {
      return (country == null) ? "" :
        COUNTRY_CODES.containsKey(country) ? COUNTRY_CODES.get(country) : country.toUpperCase(Locale.ROOT);
    }

    // Flag emoji from the two-letter code, or empty
    @NonNull
    public String getCountryFlag() {
      final String code = getCountryCode();
      if ((code.length() != 2) || !Character.isLetter(code.charAt(0)) || !Character.isLetter(code.charAt(1))) {
        return "";
      }
      return new String(Character.toChars(0x1F1E6 + code.charAt(0) - 'A')) +
        new String(Character.toChars(0x1F1E6 + code.charAt(1) - 'A'));
    }

    // Formats and genres, as shown to the user
    @NonNull
    public String getTagsLabel() {
      final List<String> labels = new ArrayList<>();
      for (final String format : formats) {
        labels.add(FORMATS.get(format));
      }
      for (final String genre : genres) {
        labels.add(label(genre));
      }
      return String.join(" · ", labels);
    }

    public boolean matches(@Nullable String countryFilter, @Nullable String formatFilter, @Nullable String genreFilter) {
      return ((countryFilter == null) || countryFilter.equals(country)) &&
        ((formatFilter == null) || formats.contains(formatFilter)) &&
        ((genreFilter == null) || genres.contains(genreFilter));
    }
  }
}
