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

import static android.content.Context.BIND_AUTO_CREATE;

import android.app.AlarmManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.icu.text.DateFormatSymbols;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.Manifest;
import android.content.pm.PackageManager;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.ImageView;
import android.widget.TextView;
import com.damsmcfly.radioscrobble.adapter.UiUtils;
import java.util.Locale;
import java.util.Calendar;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;

import com.damsmcfly.radioscrobble.R;
import java.util.stream.Collectors;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;
import com.damsmcfly.radioscrobble.service.AlarmService;

class AlarmController {
  private static final String LOG_TAG = AlarmController.class.getSimpleName();
  @NonNull
  private final MainActivity mainActivity;
  @NonNull
  // Alarm time, shown in big; tapped, it opens the clock dial
  private final TextView timeTextView;
  private int hour;
  private int minute;
  private final TextView nextAlarmTextView;
  private final android.widget.RadioGroup snoozeRadioGroup;
  private static final int[] SNOOZE_MINUTES = {5, 10, 15};
  private static final int[] SNOOZE_BUTTONS = {R.id.snooze_5_radio_button, R.id.snooze_10_radio_button, R.id.snooze_15_radio_button};
  private final android.widget.RadioGroup fadeRadioGroup;
  private static final int[] FADE_SECONDS = {0, 30, 60};
  private static final int[] FADE_BUTTONS = {R.id.fade_off_radio_button, R.id.fade_30_radio_button, R.id.fade_60_radio_button};
  private static final long NEXT_ALARM_REFRESH_MS = 30 * 1000L;
  // Countdown kept right while the page is shown
  private final Runnable nextAlarmRefresher = new Runnable() {
    @Override
    public void run() {
      if (page.isShowing) {
        updateNextAlarm();
        HANDLER.postDelayed(this, NEXT_ALARM_REFRESH_MS);
      }
    }
  };
  @NonNull
  private final ImageView imageView;
  @NonNull
  private final Spinner radioSpinner;
  // Station change: alarm follows if it is on
  private final AdapterView.OnItemSelectedListener radioSpinnerListener = new AdapterView.OnItemSelectedListener() {
    @Override
    public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
      final Radios radios = Radios.getInstance();
      if ((position < 0) || (position >= radios.size()) || (radios.get(position) == radio)) {
        return;
      }
      radio = radios.get(position);
      imageView.setImageBitmap(radio.getIcon());
      if (onOffButton.isChecked()) {
        setAlarm();
      }
    }

    @Override
    public void onNothingSelected(AdapterView<?> parent) {
    }
  };
  @NonNull
  private final TextView textView;
  @NonNull
  private final SwitchCompat onOffButton;
  @NonNull
  private final ActivityResultLauncher<String> notificationPermissionLauncher;
  // Index is Calendar.DAY_OF_WEEK - 1
  @NonNull
  private final ToggleButton[] dayButtons = new ToggleButton[7];
  @NonNull
  private final Page page;
  @NonNull
  private final UserHint batteryOptimisationUserHint;
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final long SERVICE_WAIT_MS = 3000;
  private boolean isLaunchPending = false;
  private final ServiceConnection alarmConnection = new ServiceConnection() {
    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
      alarmService = (AlarmService.AlarmServiceBinder) service;
      alarmService.setListener(() -> {
        if (page.isShowing) {
          onOffButton.setChecked(false);
        }
      });
      // Alarm page asked before the service was back (e.g. return from Android settings)
      if (isLaunchPending) {
        isLaunchPending = false;
        launch();
      }
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
      if (alarmService != null) {
        alarmService.setListener(null);
      }
      alarmService = null;
    }
  };
  @Nullable
  private Radio radio;
  @Nullable
  private AlarmService.AlarmServiceBinder alarmService;

  AlarmController(@NonNull MainActivity mainActivity) {
    this.mainActivity = mainActivity;
    // Build alert dialogs
    batteryOptimisationUserHint = new UserHint(mainActivity, R.string.key_battery_optimization_press_got_it, R.string.battery_optimization);
    final View view = LayoutInflater.from(mainActivity).inflate(R.layout.view_alarm, null);
    timeTextView = view.findViewById(R.id.alarm_time_text_view);
    timeTextView.setOnClickListener(v -> new android.app.TimePickerDialog(
      mainActivity,
      (dialog, newHour, newMinute) -> {
        hour = newHour;
        minute = newMinute;
        showTime();
        // Running alarm follows time changes (switch set up below)
        if (AlarmController.this.onOffButton.isChecked()) {
          setAlarm();
        }
        updateNextAlarm();
      },
      hour,
      minute,
      android.text.format.DateFormat.is24HourFormat(mainActivity)).show());
    nextAlarmTextView = view.findViewById(R.id.next_alarm_text_view);
    snoozeRadioGroup = view.findViewById(R.id.snooze_radio_group);
    for (int i = 0; i < SNOOZE_BUTTONS.length; i++) {
      ((android.widget.RadioButton) view.findViewById(SNOOZE_BUTTONS[i])).setText(String.valueOf(SNOOZE_MINUTES[i]));
    }
    fadeRadioGroup = view.findViewById(R.id.fade_radio_group);
    for (int i = 0; i < FADE_BUTTONS.length; i++) {
      ((android.widget.RadioButton) view.findViewById(FADE_BUTTONS[i])).setText(
        (FADE_SECONDS[i] == 0) ? mainActivity.getString(R.string.alarm_fade_off) : String.valueOf(FADE_SECONDS[i]));
    }
    onOffButton = view.findViewById(R.id.on_off_button);
    // Alarm notification needs the notification permission (Android 13+)
    notificationPermissionLauncher = mainActivity.registerForActivityResult(
      new ActivityResultContracts.RequestPermission(),
      isGranted -> {
        if (!isGranted) {
          // Refused, or no prompt any more: offer the app's notification settings
          mainActivity.hint(mainActivity.getString(R.string.alarm_notification_off), R.string.action_settings, () ->
            mainActivity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
              .putExtra(Settings.EXTRA_APP_PACKAGE, mainActivity.getPackageName())));
        }
      });
    onOffButton.setOnClickListener(v -> {
      if (!onOffButton.isChecked()) {
        cancelAlarm();
        updateNextAlarm();
      } else if (setAlarm()) {
        // Confirmation: when it will ring
        mainActivity.tell(updateNextAlarm());
        batteryOptimisationUserHint.show();
        remindFullScreenPermission();
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) &&
          (mainActivity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)) {
          notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
      }
    });
    imageView = view.findViewById(R.id.imageView);
    radioSpinner = view.findViewById(R.id.alarm_radio_spinner);
    textView = view.findViewById(R.id.text_view);
    // Day buttons are labelled in locale order
    final ViewGroup daysLayout = view.findViewById(R.id.days);
    final DateFormatSymbols dateFormatSymbols = DateFormatSymbols.getInstance();
    final String[] narrowDays = dateFormatSymbols.getWeekdays(DateFormatSymbols.STANDALONE, DateFormatSymbols.NARROW);
    final String[] fullDays = dateFormatSymbols.getWeekdays();
    // Last child is onOffButton
    for (int i = 0; i < dayButtons.length; i++) {
      final int day = AlarmService.getDayOfWeek(i);
      final ToggleButton dayButton = (ToggleButton) daysLayout.getChildAt(i);
      dayButton.setTextOn(narrowDays[day]);
      dayButton.setTextOff(narrowDays[day]);
      dayButton.setContentDescription(fullDays[day]);
      dayButton.setOnClickListener(v -> onDaysChanged());
      dayButtons[day - 1] = dayButton;
    }
    page = new Page(mainActivity, R.string.title_alarm).setView(view);
  }

  void launch() {
    if (alarmService == null) {
      // Service is (re)connecting, e.g. just back from Android settings: open once connected
      if (!isLaunchPending) {
        isLaunchPending = true;
        HANDLER.postDelayed(() -> {
          if (isLaunchPending) {
            isLaunchPending = false;
            mainActivity.tell(R.string.alarm_not_available);
          }
        }, SERVICE_WAIT_MS);
      }
      return;
    }
    final AlarmManager alarmManager = (AlarmManager) mainActivity.getSystemService(Context.ALARM_SERVICE);
    if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && (!alarmManager.canScheduleExactAlarms())) {
      mainActivity.showPermissionDialog(
        R.string.alarm_not_allowed,
        () -> mainActivity.startActivity(
          new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + mainActivity.getPackageName()))),
        // Back from Android settings: open the alarm page if now allowed
        () -> {
          if (alarmManager.canScheduleExactAlarms()) {
            launch();
          }
        });
      return;
    }
    // Alarm radio: the one set, else last played, else first of the list
    final Radios radios = Radios.getInstance();
    radio = alarmService.isStarted() ? alarmService.getRadio() : radios.getLastPlayedRadio(mainActivity);
    if ((radio == null) && !radios.isEmpty()) {
      radio = radios.get(0);
    }
    final boolean isPossible = (radio != null);
    radioSpinner.setOnItemSelectedListener(null);
    final ArrayAdapter<String> radioAdapter = new ArrayAdapter<>(
      mainActivity, R.layout.view_spinner_item, radios.stream().map(Radio::getName).collect(Collectors.toList()));
    radioSpinner.setAdapter(radioAdapter);
    if (isPossible) {
      radioSpinner.setSelection(Math.max(0, radios.indexOf(radio)), false);
    }
    radioSpinner.setEnabled(isPossible);
    radioSpinner.setOnItemSelectedListener(radioSpinnerListener);
    imageView.setImageBitmap(isPossible ? radio.getIcon() : MainActivity.getDefaultIcon(mainActivity));
    textView.setVisibility(isPossible ? View.GONE : View.VISIBLE);
    textView.setText(R.string.no_radio_for_alarm);
    // Snooze duration
    snoozeRadioGroup.setOnCheckedChangeListener(null);
    final int snoozeMinutes = alarmService.getSnoozeMinutes();
    for (int i = 0; i < SNOOZE_MINUTES.length; i++) {
      if (SNOOZE_MINUTES[i] == snoozeMinutes) {
        snoozeRadioGroup.check(SNOOZE_BUTTONS[i]);
      }
    }
    snoozeRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      for (int i = 0; i < SNOOZE_BUTTONS.length; i++) {
        if ((SNOOZE_BUTTONS[i] == checkedId) && (alarmService != null)) {
          alarmService.setSnoozeMinutes(SNOOZE_MINUTES[i]);
        }
      }
    });
    // Fade-in
    fadeRadioGroup.setOnCheckedChangeListener(null);
    final int fadeSeconds = alarmService.getFadeSeconds();
    for (int i = 0; i < FADE_SECONDS.length; i++) {
      if (FADE_SECONDS[i] == fadeSeconds) {
        fadeRadioGroup.check(FADE_BUTTONS[i]);
      }
    }
    fadeRadioGroup.setOnCheckedChangeListener((group, checkedId) -> {
      for (int i = 0; i < FADE_BUTTONS.length; i++) {
        if ((FADE_BUTTONS[i] == checkedId) && (alarmService != null)) {
          alarmService.setFadeSeconds(FADE_SECONDS[i]);
        }
      }
    });
    final int days = alarmService.getDays();
    for (int i = 0; i < dayButtons.length; i++) {
      dayButtons[i].setChecked((days & (1 << i)) != 0);
      dayButtons[i].setEnabled(isPossible);
    }
    onOffButton.setChecked(alarmService.isStarted());
    // No day checked disables alarm
    onOffButton.setEnabled(isPossible && (getDays() != 0));
    timeTextView.setEnabled(isPossible);
    // Never set: current time, as the former picker did
    final Calendar now = Calendar.getInstance();
    hour = (alarmService.getHour() >= 0) ? alarmService.getHour() : now.get(Calendar.HOUR_OF_DAY);
    minute = (alarmService.getMinute() >= 0) ? alarmService.getMinute() : now.get(Calendar.MINUTE);
    showTime();
    page.show();
    if (onOffButton.isChecked()) {
      remindFullScreenPermission();
    }
    HANDLER.removeCallbacks(nextAlarmRefresher);
    nextAlarmRefresher.run();
  }

  // "Rings tomorrow at 07:00, in 8 h 12 min" when on, "Alarm off" otherwise; returns the text
  @NonNull
  private String updateNextAlarm() {
    final int days = getDays();
    final String text;
    if (!onOffButton.isChecked() || (days == 0)) {
      text = mainActivity.getString(R.string.alarm_next_off);
      nextAlarmTextView.setTextColor(UiUtils.getThemeAttributeColor(mainActivity, android.R.attr.textColorSecondary));
      nextAlarmTextView.setAlpha(0.6f);
    } else {
      final Calendar next = AlarmService.getNextAlarm(hour, minute, days, false);
      final String time = android.text.format.DateFormat.getTimeFormat(mainActivity).format(next.getTime());
      // Rounded up: "in 1 min" until it rings
      final long minutes = Math.max(1, (next.getTimeInMillis() - System.currentTimeMillis() + 59999) / 60000);
      final String in = (minutes < 60) ?
        mainActivity.getString(R.string.alarm_in_minutes, (int) minutes) :
        (minutes < 24 * 60) ?
          mainActivity.getString(R.string.alarm_in_hours, (int) (minutes / 60), (int) (minutes % 60)) :
          mainActivity.getString(R.string.alarm_in_days, (int) (minutes / (24 * 60)), (int) ((minutes / 60) % 24));
      final Calendar today = Calendar.getInstance();
      final Calendar tomorrow = Calendar.getInstance();
      tomorrow.add(Calendar.DAY_OF_YEAR, 1);
      if (isSameDay(next, today)) {
        text = mainActivity.getString(R.string.alarm_next_today, time, in);
      } else if (isSameDay(next, tomorrow)) {
        text = mainActivity.getString(R.string.alarm_next_tomorrow, time, in);
      } else {
        text = mainActivity.getString(R.string.alarm_next_day,
          next.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.getDefault()), time, in);
      }
      nextAlarmTextView.setTextColor(UiUtils.getThemeAttributeColor(mainActivity, R.attr.appAccent));
      nextAlarmTextView.setAlpha(1f);
    }
    nextAlarmTextView.setText(text);
    return text;
  }

  // Android 14+: the ringing screen over the lock screen needs this permission
  private void remindFullScreenPermission() {
    final android.app.NotificationManager notificationManager = mainActivity.getSystemService(android.app.NotificationManager.class);
    if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) && !notificationManager.canUseFullScreenIntent()) {
      mainActivity.hint(mainActivity.getString(R.string.alarm_full_screen_off), R.string.action_settings, () ->
        mainActivity.startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
          Uri.parse("package:" + mainActivity.getPackageName()))));
    }
  }

    // Phone's 12/24-hour setting
  private void showTime() {
    final Calendar time = Calendar.getInstance();
    time.set(Calendar.HOUR_OF_DAY, hour);
    time.set(Calendar.MINUTE, minute);
    timeTextView.setText(android.text.format.DateFormat.getTimeFormat(mainActivity).format(time.getTime()));
  }

  private static boolean isSameDay(@NonNull Calendar first, @NonNull Calendar second) {
    return (first.get(Calendar.YEAR) == second.get(Calendar.YEAR)) &&
      (first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR));
  }

  void onActivityStart() {
    if (!mainActivity.bindService(new Intent(mainActivity, AlarmService.class), alarmConnection, BIND_AUTO_CREATE)) {
      Log.e(LOG_TAG, "Internal failure; AlarmService not bound");
    }
  }

  void onActivityStop() {
    mainActivity.unbindService(alarmConnection);
    // Force suspended connection
    alarmConnection.onServiceDisconnected(null);
  }

  // No day checked cancels alarm; running alarm follows days changes
  private void onDaysChanged() {
    final boolean hasDays = (getDays() != 0);
    onOffButton.setEnabled(hasDays);
    if (onOffButton.isChecked()) {
      if (hasDays) {
        setAlarm();
      } else {
        cancelAlarm();
      }
    }
    updateNextAlarm();
  }

  private void cancelAlarm() {
    onOffButton.setChecked(false);
    if (alarmService == null) {
      abort(R.string.alarm_not_available);
    } else {
      alarmService.cancelAlarm();
    }
  }

  // On failure, alarm is cancelled
  private boolean setAlarm() {
    assert radio != null;
    if (alarmService == null) {
      onOffButton.setChecked(false);
      abort(R.string.alarm_not_available);
      return false;
    }
    if (alarmService.setAlarm(hour, minute, getDays(), radio.getId())) {
      return true;
    }
    onOffButton.setChecked(false);
    alarmService.cancelAlarm();
    abort(R.string.alarm_can_not_be_set);
    return false;
  }

  // Closes the dialog, which would hide the message
  private void abort(int message) {
    page.dismiss();
    mainActivity.tell(message);
  }

  // Bit index is Calendar.DAY_OF_WEEK - 1
  private int getDays() {
    int days = 0;
    for (int i = 0; i < dayButtons.length; i++) {
      if (dayButtons[i].isChecked()) {
        days |= 1 << i;
      }
    }
    return days;
  }
}