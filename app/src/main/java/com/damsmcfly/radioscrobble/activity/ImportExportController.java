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

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;

import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Backup;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

// Backup of the user's own data (see Backup): one JSON file, saved to and read from a chosen place
class ImportExportController {
  private static final String LOG_TAG = ImportExportController.class.getSimpleName();
  private static final String MIME_JSON = "application/json";
  @NonNull
  private final MainActivity mainActivity;
  // One launcher per action, indexed by ordinal: the result callback knows its action, even after process death
  @NonNull
  private final List<ActivityResultLauncher<Intent>> launchers = new ArrayList<>();

  @NonNull
  private final Page exportPage;
  @NonNull
  private final Page importPage;

  // Must be called before activity is started
  ImportExportController(@NonNull MainActivity mainActivity) {
    this.mainActivity = mainActivity;
    exportPage = new Page(mainActivity, R.string.title_export)
      .setMessage(R.string.export_message)
      .addAction(R.string.action_backup_export, true, () -> launch(Action.EXPORT));
    importPage = new Page(mainActivity, R.string.title_import)
      .setMessage(R.string.import_message)
      .addAction(R.string.action_backup_import, true, () -> launch(Action.IMPORT));
    for (final Action action : Action.values()) {
      launchers.add(mainActivity.registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(),
        result -> onResult(action, result)));
    }
  }

  void launchExport() {
    exportPage.show();
  }

  void launchImport() {
    importPage.show();
  }

  private void launch(@NonNull Action action) {
    final Intent intent = (action == Action.IMPORT) ?
      new Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        // Some file managers don't tag .json files as JSON
        .setType("*/*") :
      new Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(MIME_JSON)
        .putExtra(Intent.EXTRA_TITLE, "radioscrobble-backup-" +
          new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".json");
    try {
      launchers.get(action.ordinal()).launch(intent);
    } catch (ActivityNotFoundException activityNotFoundException) {
      mainActivity.tell(R.string.no_file_picker_found);
    }
  }

  private void onResult(@NonNull Action action, @NonNull ActivityResult result) {
    final Intent data = result.getData();
    final Uri uri = (data == null) ? null : data.getData();
    if ((result.getResultCode() == Activity.RESULT_OK) && (uri != null)) {
      if (action == Action.IMPORT) {
        importFrom(uri);
      } else {
        exportTo(uri);
      }
    }
  }

  private void exportTo(@NonNull Uri fileUri) {
    final String content;
    try {
      // Snapshot on the UI thread
      content = Backup.export(mainActivity);
    } catch (JSONException jsonException) {
      Log.e(LOG_TAG, "exportTo: internal failure", jsonException);
      mainActivity.tell(R.string.export_failed);
      return;
    }
    new Thread(() -> {
      try (final OutputStream outputStream = mainActivity.getContentResolver().openOutputStream(fileUri, "wt")) {
        if (outputStream == null) {
          throw new IOException("No output stream");
        }
        outputStream.write(content.getBytes(StandardCharsets.UTF_8));
        mainActivity.runSafelyOnUiThread(() -> mainActivity.tell(R.string.backup_saved));
      } catch (Exception exception) {
        Log.e(LOG_TAG, "exportTo: I/O failure", exception);
        mainActivity.runSafelyOnUiThread(() -> mainActivity.tell(R.string.export_failed));
      }
    }).start();
  }

  private void importFrom(@NonNull Uri uri) {
    new Thread(() -> {
      try (final InputStream inputStream = mainActivity.getContentResolver().openInputStream(uri)) {
        if (inputStream == null) {
          throw new IOException("No input stream");
        }
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[16384];
        int count;
        while ((count = inputStream.read(buffer)) > 0) {
          bytes.write(buffer, 0, count);
        }
        final String content = bytes.toString(StandardCharsets.UTF_8.name());
        // Stations and settings are changed on the UI thread
        mainActivity.runSafelyOnUiThread(() -> {
          try {
            final Backup.Result result = Backup.restore(mainActivity, content);
            mainActivity.tell(mainActivity.getString(R.string.backup_restored, result.customStations, result.favorites));
            if (result.isThemeChanged) {
              mainActivity.recreate();
            }
          } catch (Exception exception) {
            Log.e(LOG_TAG, "importFrom: not a backup", exception);
            mainActivity.tell(R.string.backup_not_valid);
          }
        });
      } catch (Exception exception) {
        Log.e(LOG_TAG, "importFrom: I/O failure", exception);
        mainActivity.runSafelyOnUiThread(() -> mainActivity.tell(R.string.import_failed));
      }
    }).start();
  }

  private enum Action {
    IMPORT,
    EXPORT
  }
}
