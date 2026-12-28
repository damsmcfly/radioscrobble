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

package com.damsmcfly.radioscrobble.model;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.damsmcfly.radioscrobble.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// The user's own data, not the built-in station database:
// custom stations, favorites (in order), removed database stations, settings and alarm.
// Logins (Last.fm session and API keys, ListenBrainz token) are never saved.
public final class Backup {
  private static final String FORMAT = "radioscrobble-backup";
  private static final int VERSION = 1;
  // Same file as AlarmService
  private static final String ALARM_PREFERENCES = "AlarmService";
  // Settings saved, by preference key
  private static final int[] SETTINGS = {
    R.string.key_theme,
    R.string.key_layout,
    R.string.key_start_favorites,
    R.string.key_play_last_radio,
    R.string.key_pcm_mode,
    R.string.key_sleep,
    R.string.key_lastfm_enabled,
    R.string.key_lastfm_username,
    R.string.key_listenbrainz_enabled,
    R.string.key_listenbrainz_server,
    R.string.key_listenbrainz_url,
    R.string.key_listenbrainz_username};
  private static final String CATALOG_KEY = "catalogId";
  private static final String CUSTOM_KEY = "custom";

  private Backup() {
  }

  // A station of the user: custom database entry, or no database entry at all
  private static boolean isOwn(@NonNull Radio radio) {
    final String catalogId = radio.getCatalogId();
    return (catalogId == null) || catalogId.startsWith(StationCatalog.CUSTOM_PREFIX);
  }

  // Station reference that survives a reinstall: database id, or index in the custom stations
  @NonNull
  private static JSONObject reference(@NonNull Radio radio, @NonNull List<Radio> own) throws JSONException {
    return isOwn(radio) ?
      new JSONObject().put(CUSTOM_KEY, own.indexOf(radio)) :
      new JSONObject().put(CATALOG_KEY, radio.getCatalogId());
  }

  @Nullable
  private static Radio resolve(@Nullable JSONObject reference, @NonNull List<Radio> restoredOwn) {
    if (reference == null) {
      return null;
    }
    if (reference.has(CUSTOM_KEY)) {
      final int index = reference.optInt(CUSTOM_KEY, -1);
      return ((index >= 0) && (index < restoredOwn.size())) ? restoredOwn.get(index) : null;
    }
    final String catalogId = reference.optString(CATALOG_KEY, "");
    for (final Radio radio : Radios.getInstance()) {
      if (catalogId.equals(radio.getCatalogId())) {
        return radio;
      }
    }
    return null;
  }

  // Call on the UI thread (snapshot of the list)
  @NonNull
  public static String export(@NonNull Context context) throws JSONException {
    final Radios radios = Radios.getInstance();
    final List<Radio> own = new ArrayList<>();
    final List<Radio> favorites = new ArrayList<>();
    for (final Radio radio : radios) {
      if (isOwn(radio)) {
        own.add(radio);
      }
      if (radio.isPreferred()) {
        favorites.add(radio);
      }
    }
    final JSONObject backup = new JSONObject()
      .put("format", FORMAT)
      .put("version", VERSION);
    // Settings
    final SharedPreferences preferences = Radios.getAppPreferences(context);
    final Map<String, ?> all = preferences.getAll();
    final JSONObject settings = new JSONObject();
    for (final int keyId : SETTINGS) {
      final String key = context.getString(keyId);
      final Object value = all.get(key);
      if ((value instanceof String) || (value instanceof Boolean) || (value instanceof Integer)) {
        settings.put(key, value);
      }
    }
    backup.put("settings", settings);
    // Database stations the user removed
    final JSONArray removed = new JSONArray();
    for (final String id : StationCatalog.getRemoved(context)) {
      removed.put(id);
    }
    backup.put("removedStations", removed);
    // Custom stations, with their logo
    final JSONArray customStations = new JSONArray();
    for (final Radio radio : own) {
      customStations.put(radio.getJSONObject());
    }
    backup.put("customStations", customStations);
    // Favorites, in order
    final JSONArray favoriteReferences = new JSONArray();
    for (final Radio radio : favorites) {
      favoriteReferences.put(reference(radio, own));
    }
    backup.put("favorites", favoriteReferences);
    // Alarm (time, days, station); restored switched off
    final SharedPreferences alarm = context.getSharedPreferences(ALARM_PREFERENCES, Context.MODE_PRIVATE);
    final int hour = alarm.getInt(context.getString(R.string.key_alarm_hour), -1);
    if (hour >= 0) {
      final JSONObject alarmJson = new JSONObject()
        .put("hour", hour)
        .put("minute", alarm.getInt(context.getString(R.string.key_alarm_minute), 0))
        .put("days", alarm.getInt(context.getString(R.string.key_alarm_days), 0x7F))
        .put("snoozeMinutes", alarm.getInt("alarm_snooze_minutes", 10))
        .put("fadeSeconds", alarm.getInt("alarm_fade_seconds", 0));
      final Radio alarmRadio = radios.getRadioFromId(alarm.getString(context.getString(R.string.key_alarm_radio), ""));
      if (alarmRadio != null) {
        alarmJson.put("station", reference(alarmRadio, own));
      }
      backup.put("alarm", alarmJson);
    }
    return backup.toString(2);
  }

  public static final class Result {
    public int customStations;
    public int favorites;
    public boolean isThemeChanged;
  }

  // Call on the UI thread. Throws if the file is not a backup.
  @NonNull
  public static Result restore(@NonNull Context context, @NonNull String content) throws Exception {
    final JSONObject backup = new JSONObject(content);
    if (!FORMAT.equals(backup.optString("format"))) {
      throw new IllegalArgumentException("Not a radioscrobble backup");
    }
    final Result result = new Result();
    final Radios radios = Radios.getInstance();
    final StationCatalog catalog = StationCatalog.get(context);
    // Settings
    final SharedPreferences preferences = Radios.getAppPreferences(context);
    final String themeKey = context.getString(R.string.key_theme);
    final String themeBefore = preferences.getString(themeKey, null);
    final JSONObject settings = backup.optJSONObject("settings");
    if (settings != null) {
      final Set<String> allowed = new HashSet<>();
      for (final int keyId : SETTINGS) {
        allowed.add(context.getString(keyId));
      }
      final SharedPreferences.Editor editor = preferences.edit();
      for (final String key : allowed) {
        final Object value = settings.opt(key);
        if (value instanceof String) {
          editor.putString(key, (String) value);
        } else if (value instanceof Boolean) {
          editor.putBoolean(key, (Boolean) value);
        } else if (value instanceof Integer) {
          editor.putInt(key, (Integer) value);
        }
      }
      editor.commit();
    }
    final String themeAfter = preferences.getString(themeKey, null);
    result.isThemeChanged = (themeAfter != null) && !themeAfter.equals(themeBefore);
    // Database stations the user removed
    final JSONArray removed = backup.optJSONArray("removedStations");
    if (removed != null) {
      final Set<String> ids = new HashSet<>();
      for (int i = 0; i < removed.length(); i++) {
        ids.add(removed.optString(i));
      }
      for (final Radio radio : new ArrayList<>(radios)) {
        if ((radio.getCatalogId() != null) && ids.contains(radio.getCatalogId())) {
          radios.remove(radio);
        }
      }
      StationCatalog.addRemoved(context, ids);
    }
    // Custom stations: added unless the same stream is already there
    final List<Radio> restoredOwn = new ArrayList<>();
    final JSONArray customStations = backup.optJSONArray("customStations");
    if (customStations != null) {
      for (int i = 0; i < customStations.length(); i++) {
        final JSONObject json = customStations.getJSONObject(i);
        final String url = json.optString("url");
        Radio found = null;
        for (final Radio radio : radios) {
          if (radio.getURL().toString().equals(url)) {
            found = radio;
            break;
          }
        }
        if (found == null) {
          json.put("catalog_id", JSONObject.NULL);
          json.put("is_preferred", false);
          final Radio radio = new Radio(json, false);
          radio.setCatalogId(catalog.saveCustom(context, radio));
          radios.add(radio);
          found = radio;
          result.customStations++;
        }
        restoredOwn.add(found);
      }
    }
    // Favorites, in order
    final JSONArray favoriteReferences = backup.optJSONArray("favorites");
    if (favoriteReferences != null) {
      final List<Radio> ordered = new ArrayList<>();
      for (int i = 0; i < favoriteReferences.length(); i++) {
        final Radio radio = resolve(favoriteReferences.optJSONObject(i), restoredOwn);
        if ((radio != null) && !ordered.contains(radio)) {
          if (!radio.isPreferred()) {
            radios.setPreferred(radio, true);
          }
          ordered.add(radio);
        }
      }
      radios.setFavoritesOrder(ordered);
      result.favorites = ordered.size();
    }
    // Alarm settings; the user switches it on
    final JSONObject alarmJson = backup.optJSONObject("alarm");
    if (alarmJson != null) {
      final SharedPreferences.Editor editor = context.getSharedPreferences(ALARM_PREFERENCES, Context.MODE_PRIVATE).edit()
        .putInt(context.getString(R.string.key_alarm_hour), alarmJson.optInt("hour", 7))
        .putInt(context.getString(R.string.key_alarm_minute), alarmJson.optInt("minute", 0))
        .putInt(context.getString(R.string.key_alarm_days), alarmJson.optInt("days", 0x7F))
        .putInt("alarm_snooze_minutes", alarmJson.optInt("snoozeMinutes", 10))
        .putInt("alarm_fade_seconds", alarmJson.optInt("fadeSeconds", 0));
      final Radio alarmRadio = resolve(alarmJson.optJSONObject("station"), restoredOwn);
      if (alarmRadio != null) {
        editor.putString(context.getString(R.string.key_alarm_radio), alarmRadio.getId());
      }
      editor.apply();
    }
    return result;
  }
}
