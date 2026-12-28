/*
 * Copyright (c) 2026. Damien Gosset
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
 * rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit
 * persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
 * Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
 * WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
 * OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.damsmcfly.radioscrobble.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.damsmcfly.radioscrobble.BuildConfig;
import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.RadioURL;
import com.damsmcfly.radioscrobble.model.Radios;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

// The app isn't on a store: tells when a newer GitHub release is out
final class UpdateChecker {
  private static final String LOG_TAG = UpdateChecker.class.getSimpleName();
  private static final String LATEST_URL = "https://api.github.com/repos/damsmcfly/radioscrobble/releases/latest";
  private static final long INTERVAL_MS = TimeUnit.DAYS.toMillis(1);
  // Not over the loading of the radios at launch
  private static final long LAUNCH_DELAY_MS = 4000;
  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final OkHttpClient CLIENT = RadioURL.getOkHttpClient().newBuilder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build();

  private UpdateChecker() {
  }

  static boolean isEnabled(@NonNull MainActivity mainActivity) {
    return getPreferences(mainActivity).getBoolean(mainActivity.getString(R.string.key_update_check), true);
  }

  // At launch, at most once a day, if allowed
  static void checkIfDue(@NonNull MainActivity mainActivity) {
    final long last = getPreferences(mainActivity).getLong(mainActivity.getString(R.string.key_update_last_check), 0);
    if (isEnabled(mainActivity) && (System.currentTimeMillis() - last > INTERVAL_MS)) {
      HANDLER.postDelayed(() -> check(mainActivity, false), LAUNCH_DELAY_MS);
    }
  }

  // Manual: also tells when up to date or failed, and shows a skipped version again
  static void check(@NonNull MainActivity mainActivity, boolean isManual) {
    EXECUTOR.execute(() -> {
      Release fetched = null;
      try {
        fetched = fetch();
      } catch (Exception exception) {
        Log.d(LOG_TAG, "Update check failed: " + exception.getMessage());
      }
      final Release release = fetched;
      HANDLER.post(() -> {
        if (mainActivity.isFinishing() || mainActivity.isDestroyed()) {
          return;
        }
        if (release == null) {
          if (isManual) {
            mainActivity.tell(R.string.update_check_failed);
          }
          return;
        }
        final SharedPreferences sharedPreferences = getPreferences(mainActivity);
        sharedPreferences.edit().putLong(mainActivity.getString(R.string.key_update_last_check), System.currentTimeMillis()).apply();
        if (compare(release.version, BuildConfig.VERSION_NAME) <= 0) {
          if (isManual) {
            mainActivity.tell(R.string.update_up_to_date);
          }
          return;
        }
        final String skippedKey = mainActivity.getString(R.string.key_update_skipped);
        if (!isManual && release.version.equals(sharedPreferences.getString(skippedKey, ""))) {
          return;
        }
        new AlertDialog.Builder(mainActivity)
          .setTitle(R.string.update_available_title)
          .setMessage(mainActivity.getString(R.string.update_available_message, release.version, BuildConfig.VERSION_NAME))
          .setPositiveButton(R.string.update_download, (dialog, which) -> open(mainActivity, release.downloadUrl))
          .setNegativeButton(R.string.update_later, null)
          .setNeutralButton(R.string.update_skip, (dialog, which) ->
            sharedPreferences.edit().putString(skippedKey, release.version).apply())
          .show();
      });
    });
  }

  @NonNull
  private static SharedPreferences getPreferences(@NonNull MainActivity mainActivity) {
    return Radios.getAppPreferences(mainActivity);
  }

  private static void open(@NonNull MainActivity mainActivity, @NonNull String url) {
    try {
      mainActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (Exception exception) {
      Log.d(LOG_TAG, "Download link not opened", exception);
    }
  }

  @Nullable
  private static Release fetch() throws Exception {
    final Request request = new Request.Builder()
      .url(LATEST_URL)
      .header("Accept", "application/vnd.github+json")
      .build();
    try (final Response response = CLIENT.newCall(request).execute()) {
      final ResponseBody body = response.body();
      if (!response.isSuccessful() || (body == null)) {
        return null;
      }
      final JSONObject json = new JSONObject(body.string());
      // "v1.02.00" -> "1.02.00"
      final String version = json.optString("tag_name").replaceFirst("^[vV]\\.?", "");
      if (version.isEmpty()) {
        return null;
      }
      // The APK itself when attached, else the release page
      String downloadUrl = json.optString("html_url");
      final JSONArray assets = json.optJSONArray("assets");
      if (assets != null) {
        for (int i = 0; i < assets.length(); i++) {
          final JSONObject asset = assets.getJSONObject(i);
          if (asset.optString("name").endsWith(".apk")) {
            downloadUrl = asset.optString("browser_download_url", downloadUrl);
            break;
          }
        }
      }
      return downloadUrl.isEmpty() ? null : new Release(version, downloadUrl);
    }
  }

  // Number by number: "1.10.00" is newer than "1.9.00"
  static int compare(@NonNull String version, @NonNull String other) {
    final String[] parts = version.split("\\D+");
    final String[] otherParts = other.split("\\D+");
    for (int i = 0; i < Math.max(parts.length, otherParts.length); i++) {
      final int result = Integer.compare(toInt(parts, i), toInt(otherParts, i));
      if (result != 0) {
        return result;
      }
    }
    return 0;
  }

  private static int toInt(@NonNull String[] parts, int index) {
    try {
      return (index < parts.length) ? Integer.parseInt(parts[index]) : 0;
    } catch (NumberFormatException numberFormatException) {
      return 0;
    }
  }

  private static final class Release {
    @NonNull
    final String version;
    @NonNull
    final String downloadUrl;

    Release(@NonNull String version, @NonNull String downloadUrl) {
      this.version = version;
      this.downloadUrl = downloadUrl;
    }
  }
}
