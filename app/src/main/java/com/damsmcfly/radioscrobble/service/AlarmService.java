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

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.icu.text.DateFormat;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.car.app.connection.CarConnection;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Observer;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;
import com.damsmcfly.radioscrobble.R;
import com.damsmcfly.radioscrobble.model.Radio;
import com.damsmcfly.radioscrobble.model.Radios;

import java.util.Calendar;

public class AlarmService extends Service {
  private static final int ALL_DAYS = 0x7F; // One bit per day, bit index is Calendar.DAY_OF_WEEK - 1
  private static final String LOG_TAG = AlarmService.class.getSimpleName();
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());
  private static final int NOTIFICATION_ID = 10;
  private static final int DEFAULT_TIME = -1;
  // Set while an alarm is on: lets it be set again after a reboot or an app update
  private static final String KEY_ARMED = "alarm_armed";
  private static final String KEY_RADIO_NAME = "alarm_radio_name";
  private static final String ALARM_TRIGGERED = "com.damsmcfly.radioscrobble.ALARM_TRIGGERED";
  private static final String ALARM_CANCEL = "com.damsmcfly.radioscrobble.ALARM_CANCEL";
  private static final String ALARM_STOP_BACKUP = "com.damsmcfly.radioscrobble.ALARM_STOP_BACKUP";
  // Backup sound: when the station isn't playing this long after the alarm time
  private static final long BACKUP_DELAY_MS = 30 * 1000L;
  // While the backup sound plays, the station is tried again at this pace
  private static final long STATION_RETRY_MS = 60 * 1000L;
  // Backup sound stops by itself after this time (same as the alarm wake lock)
  private static final long BACKUP_MAX_MS = 10 * 60 * 1000L;
  private final AlarmServiceBinder binder = new AlarmServiceBinder();
  private final NetworkRequest networkRequest = new NetworkRequest.Builder()
    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    .build();
  // Wait for internet connection
  private final ConnectivityManagerNetworkCallback networkCallback = new ConnectivityManagerNetworkCallback();
  private final MediaController.Listener mediaControllerListener = new MediaController.Listener() {
    @Override
    public void onDisconnected(@NonNull MediaController controller) {
      Log.d(LOG_TAG, "onDisconnected");
      mediaController = null;
    }
  };
  private final Observer<Integer> carConnectionObserver = type -> {
    final boolean connected = (type == CarConnection.CONNECTION_TYPE_PROJECTION);
    isAndroidAutoConnected = connected;
    Log.d(LOG_TAG, "Android Auto " + (connected ? "CONNECTED" : "DISCONNECTED"));
  };
  private String channelId;
  // Set from the alarm time until the station plays, or the backup sound is stopped
  private boolean isWaitingForStation = false;
  @Nullable
  private MediaPlayer backupPlayer;
  private final Player.Listener stationListener = new Player.Listener() {
    @Override
    public void onIsPlayingChanged(boolean isPlaying) {
      if (isPlaying) {
        onStationPlaying();
      }
    }
  };
  private final Runnable backupCheck = this::checkStation;
  private final Runnable stationRetry = this::retryStation;
  private final Runnable backupTimeout = this::stopWaitingForStation;
  @Nullable
  private ListenableFuture<MediaController> controllerFuture;
  @Nullable
  private MediaController mediaController;
  private SessionToken sessionToken;
  private AlarmManager alarmManager;
  private ConnectivityManager connectivityManager;
  private boolean isStarted;
  private boolean isAndroidAutoConnected;
  @Nullable
  private CarConnection carConnection;

  // Calendar.DAY_OF_WEEK of day at position in locale order
  public static int getDayOfWeek(int position) {
    return (Calendar.getInstance().getFirstDayOfWeek() - 1 + position) % 7 + 1;
  }

  // Relaunch skips today; at most one week ahead
  @NonNull
  private static Calendar getNextAlarm(int hour, int minute, int days, boolean isRelaunch) {
    final Calendar calendar = Calendar.getInstance();
    calendar.set(Calendar.HOUR_OF_DAY, hour);
    calendar.set(Calendar.MINUTE, minute);
    calendar.set(Calendar.SECOND, 0);
    // If the time is in the past, add one day
    if (isRelaunch || (calendar.getTimeInMillis() <= System.currentTimeMillis())) {
      calendar.add(Calendar.DAY_OF_YEAR, 1);
    }
    // Move to next selected day
    for (int i = 0; (i < 7) && ((days & (1 << (calendar.get(Calendar.DAY_OF_WEEK) - 1))) == 0); i++) {
      calendar.add(Calendar.DAY_OF_YEAR, 1);
    }
    return calendar;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    Log.d(LOG_TAG, "onCreate");
    // Process may be started by the alarm alone
    Radios.setInstance(this, null);
    // Cancel own notification to handle the case where the Service was killed and
    // restarted by the system
    NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID);
    // Create the (mandatory) notification channel
    channelId = NotificationChannels.create(this, LOG_TAG, R.string.alarm_service_notification_name, R.string.alarm_service_description, NotificationManager.IMPORTANCE_HIGH);
    // RadioService session token
    sessionToken = new SessionToken(this, new ComponentName(this, RadioService.class));
    // AlarmManager
    alarmManager = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
    // ConnectivityManager
    connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
    // Android Auto
    carConnection = new CarConnection(this);
    carConnection.getType().observeForever(carConnectionObserver);
  }

  @Override
  public void onDestroy() {
    super.onDestroy();
    Log.d(LOG_TAG, "onDestroy");
    // Robustness
    stopWaitingForStation();
    releaseAlarm();
    releaseController();
    releaseConnectivityManagerCallback();
    if (carConnection != null) {
      carConnection.getType().removeObserver(carConnectionObserver);
    }
    isStarted = false;
  }

  @Override
  @Nullable
  public IBinder onBind(Intent intent) {
    return binder;
  }

  // InlinedApi: FOREGROUND_SERVICE_TYPE_* are compile-time constants, ignored by ServiceCompat before API 29
  @SuppressLint("InlinedApi")
  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    Log.d(LOG_TAG, "onStartCommand");
    if (intent == null) {
      return super.onStartCommand(null, flags, startId);
    }
    // Also refreshes notification when running alarm is changed
    ServiceCompat.startForeground(
      this,
      NOTIFICATION_ID,
      getNotification(ALARM_TRIGGERED.equals(intent.getAction())),
      ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    isStarted = true;
    if (ALARM_CANCEL.equals(intent.getAction())) {
      binder.cancelAlarm();
      return super.onStartCommand(intent, flags, startId);
    } else if (ALARM_STOP_BACKUP.equals(intent.getAction())) {
      stopWaitingForStation();
      return START_STICKY;
    } else if (ALARM_TRIGGERED.equals(intent.getAction())) {
      // Backup sound if the station doesn't play soon
      isWaitingForStation = true;
      HANDLER.removeCallbacks(backupCheck);
      HANDLER.postDelayed(backupCheck, BACKUP_DELAY_MS);
      // Wake lock
      final PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
      final PowerManager.WakeLock wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, LOG_TAG);
      wakeLock.acquire(10 * 60 * 1000L); // 10 min
      // Register network callback
      connectivityManager.registerNetworkCallback(networkRequest, networkCallback);
      // Relaunch alarm
      if (!setAlarmManagerAlarm(binder.getHour(), binder.getMinute(), binder.getDays(), true)) {
        binder.cancelAlarm();
      }
      return super.onStartCommand(intent, flags, startId);
    } else {
      return START_STICKY;
    }
  }

  private boolean setAlarmManagerAlarm(int hour, int minute, int days, boolean isRelaunch) {
    Log.d(LOG_TAG, "setAlarmManagerAlarm");
    // No day selected, no alarm
    if (((days & ALL_DAYS) == 0) ||
      ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && !alarmManager.canScheduleExactAlarms())) {
      return false;
    }
    final PendingIntent pendingIntent = getPendingIntent();
    final AlarmManager.AlarmClockInfo alarmClockInfo =
      new AlarmManager.AlarmClockInfo(getNextAlarm(hour, minute, days, isRelaunch).getTimeInMillis(), pendingIntent);
    try {
      alarmManager.setAlarmClock(alarmClockInfo, pendingIntent);
    } catch (SecurityException securityException) {
      Log.e(LOG_TAG, "setAlarmManagerAlarm: internal failure", securityException);
      return false;
    }
    return true;
  }

  @NonNull
  private Notification getNotification(boolean isRelaunch) {
    final Radio radio = binder.getRadio();
    final String radioName = (radio == null) ? getString(R.string.no_radio_available) : radio.getName();
    final Calendar nextAlarm = getNextAlarm(binder.getHour(), binder.getMinute(), binder.getDays(), isRelaunch);
    return buildNotification(this, channelId, nextAlarm, radioName);
  }

  @NonNull
  private static Notification buildNotification(
    @NonNull Context context, @NonNull String channelId, @NonNull Calendar nextAlarm, @Nullable String radioName) {
    final String time = DateFormat.getInstanceForSkeleton("EEEEHHmm").format(nextAlarm.getTime());
    return new NotificationCompat.Builder(context, channelId)
      .setSmallIcon(R.drawable.ic_mic_white_24dp)
      .setContentTitle(context.getString(R.string.alarm_title))
      .setContentText((radioName == null) ? time : (time + " / " + radioName))
      .addAction(R.drawable.ic_stop_white_24dp, context.getString(android.R.string.cancel), getCancelPendingIntent(context))
      .setOnlyAlertOnce(true)
      .build();
  }

  // Station not playing at the end of the delay: backup sound, station tried again meanwhile
  private void checkStation() {
    if (!isWaitingForStation) {
      return;
    }
    if ((mediaController != null) && mediaController.isPlaying()) {
      onStationPlaying();
      return;
    }
    Log.d(LOG_TAG, "checkStation: station not playing => backup sound");
    startBackupSound();
    HANDLER.postDelayed(stationRetry, STATION_RETRY_MS);
    HANDLER.postDelayed(backupTimeout, BACKUP_MAX_MS);
  }

  // Without connection, the network callback launches the station when it comes back
  private void retryStation() {
    if (!isWaitingForStation) {
      return;
    }
    final Radio radio = binder.getRadio();
    if ((mediaController != null) && (radio != null) && !mediaController.isPlaying()) {
      Log.d(LOG_TAG, "retryStation: " + radio.getName());
      final Bundle args = new Bundle();
      args.putString(getString(R.string.key_alarm_radio), radio.getId());
      mediaController.sendCustomCommand(new SessionCommand(RadioService.ACTION_ALARM_PLAY, Bundle.EMPTY), args);
    }
    HANDLER.postDelayed(stationRetry, STATION_RETRY_MS);
  }

  // Called from the controller listener: the controller is released on the next loop
  private void onStationPlaying() {
    Log.d(LOG_TAG, "onStationPlaying");
    HANDLER.post(this::stopWaitingForStation);
  }

  private void stopWaitingForStation() {
    final boolean wasBackup = (backupPlayer != null);
    isWaitingForStation = false;
    HANDLER.removeCallbacks(backupCheck);
    HANDLER.removeCallbacks(stationRetry);
    HANDLER.removeCallbacks(backupTimeout);
    if (backupPlayer != null) {
      backupPlayer.release();
      backupPlayer = null;
    }
    releaseController();
    // Back to the next alarm notification
    if (wasBackup && isStarted) {
      notifyIfAllowed(getNotification(true));
    }
  }

  // Phone's default alarm sound, on the alarm channel like the station
  private void startBackupSound() {
    if (backupPlayer != null) {
      return;
    }
    Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
    if (uri == null) {
      uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
    }
    if (uri == null) {
      Log.e(LOG_TAG, "startBackupSound: no sound available");
      return;
    }
    final MediaPlayer mediaPlayer = new MediaPlayer();
    try {
      mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build());
      mediaPlayer.setDataSource(this, uri);
      mediaPlayer.setLooping(true);
      mediaPlayer.prepare();
      mediaPlayer.start();
      backupPlayer = mediaPlayer;
      notifyIfAllowed(getBackupNotification());
    } catch (Exception exception) {
      Log.e(LOG_TAG, "startBackupSound: internal failure", exception);
      mediaPlayer.release();
    }
  }

  @NonNull
  private Notification getBackupNotification() {
    return new NotificationCompat.Builder(this, channelId)
      .setSmallIcon(R.drawable.ic_mic_white_24dp)
      .setContentTitle(getString(R.string.alarm_title))
      .setContentText(getString(R.string.alarm_backup_sound))
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .addAction(R.drawable.ic_stop_white_24dp, getString(R.string.alarm_stop_sound), PendingIntent.getForegroundService(
        this,
        1,
        new Intent(ALARM_STOP_BACKUP, null, this, AlarmService.class),
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
      .build();
  }

  private void notifyIfAllowed(@NonNull Notification notification) {
    if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) ||
      (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
      NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
    }
  }

  private void releaseController() {
    // Robustness: force suspended connection
    if (mediaController != null) {
      mediaController.removeListener(stationListener);
      mediaController.release();
      mediaController = null;
    }
    if (controllerFuture != null) {
      MediaController.releaseFuture(controllerFuture);
      controllerFuture = null;
    }
  }

  private void releaseAlarm() {
    alarmManager.cancel(getPendingIntent());
  }

  private void releaseConnectivityManagerCallback() {
    try {
      connectivityManager.unregisterNetworkCallback(networkCallback);
    } catch (IllegalArgumentException illegalArgumentException) {
      Log.d(LOG_TAG, "releaseConnectivityManagerCallback failed");
    }
  }

  @NonNull
  private static PendingIntent getCancelPendingIntent(@NonNull Context context) {
    return PendingIntent.getForegroundService(
      context,
      1,
      new Intent(ALARM_CANCEL, null, context, AlarmService.class),
      PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  @NonNull
  private PendingIntent getPendingIntent() {
    return getPendingIntent(this);
  }

  @NonNull
  private static PendingIntent getPendingIntent(@NonNull Context context) {
    return PendingIntent.getBroadcast(
      context,
      0,
      new Intent(context, AlarmReceiver.class),
      PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  public interface Listener {
    void onAlarmCancelled();
  }

  public static class AlarmReceiver extends BroadcastReceiver {
    private static final String LOG_TAG = AlarmReceiver.class.getSimpleName();

    @Override
    public void onReceive(Context context, Intent intent) {
      Log.d(LOG_TAG, "onReceive");
      context.startForegroundService(new Intent(ALARM_TRIGGERED).setClass(context, AlarmService.class));
    }
  }

  // Alarms are dropped by the system on reboot and app update: set the next one again.
  // A media foreground service can't be started from boot (Android 15+), so the alarm and
  // its notification are set directly; the service starts when the alarm rings, or when
  // the alarm page is opened.
  public static class RearmReceiver extends BroadcastReceiver {
    private static final String LOG_TAG = RearmReceiver.class.getSimpleName();

    @Override
    public void onReceive(Context context, Intent intent) {
      final String action = intent.getAction();
      if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
        return;
      }
      final SharedPreferences preferences = context.getSharedPreferences(AlarmService.LOG_TAG, Context.MODE_PRIVATE);
      if (!preferences.getBoolean(KEY_ARMED, false)) {
        return;
      }
      final int hour = preferences.getInt(context.getString(R.string.key_alarm_hour), DEFAULT_TIME);
      final int minute = preferences.getInt(context.getString(R.string.key_alarm_minute), DEFAULT_TIME);
      final int days = preferences.getInt(context.getString(R.string.key_alarm_days), ALL_DAYS);
      final AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
      if ((hour < 0) || (minute < 0) || ((days & ALL_DAYS) == 0) ||
        ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) && !alarmManager.canScheduleExactAlarms())) {
        Log.d(LOG_TAG, "onReceive: alarm can't be set again");
        return;
      }
      final Calendar nextAlarm = getNextAlarm(hour, minute, days, false);
      final PendingIntent pendingIntent = getPendingIntent(context);
      try {
        alarmManager.setAlarmClock(new AlarmManager.AlarmClockInfo(nextAlarm.getTimeInMillis(), pendingIntent), pendingIntent);
      } catch (SecurityException securityException) {
        Log.e(LOG_TAG, "onReceive: internal failure", securityException);
        return;
      }
      Log.d(LOG_TAG, "onReceive: alarm set again");
      if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) ||
        (ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
        final String channelId = NotificationChannels.create(
          context, AlarmService.LOG_TAG, R.string.alarm_service_notification_name, R.string.alarm_service_description, NotificationManager.IMPORTANCE_HIGH);
        NotificationManagerCompat.from(context).notify(
          NOTIFICATION_ID, buildNotification(context, channelId, nextAlarm, preferences.getString(KEY_RADIO_NAME, null)));
      }
    }
  }

  public class AlarmServiceBinder extends android.os.Binder {
    @Nullable
    private Listener listener;

    public void setListener(@Nullable Listener listener) {
      this.listener = listener;
    }

    public boolean setAlarm(int hour, int minute, int days, @NonNull String radioId) {
      getSharedPreferences()
        .edit()
        .putString(getString(R.string.key_alarm_radio), radioId)
        .putInt(getString(R.string.key_alarm_hour), hour)
        .putInt(getString(R.string.key_alarm_minute), minute)
        .putInt(getString(R.string.key_alarm_days), days)
        .apply();
      releaseAlarm(); // Robustness
      if (setAlarmManagerAlarm(hour, minute, days, false)) {
        final Radio radio = getRadio();
        getSharedPreferences()
          .edit()
          .putBoolean(KEY_ARMED, true)
          .putString(KEY_RADIO_NAME, (radio == null) ? null : radio.getName())
          .apply();
        startForegroundService(new Intent(AlarmService.this, AlarmService.class));
        return true;
      }
      return false;
    }

    public void cancelAlarm() {
      if (isStarted) {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
      }
      isStarted = false;
      getSharedPreferences().edit().putBoolean(KEY_ARMED, false).apply();
      // Notification may have been posted after a reboot, without the service
      NotificationManagerCompat.from(AlarmService.this).cancel(NOTIFICATION_ID);
      stopWaitingForStation();
      releaseAlarm();
      releaseController();
      if (listener != null) {
        listener.onAlarmCancelled();
      }
    }

    public int getHour() {
      return getSharedPreferences().getInt(getString(R.string.key_alarm_hour), DEFAULT_TIME);
    }

    public int getMinute() {
      return getSharedPreferences().getInt(getString(R.string.key_alarm_minute), DEFAULT_TIME);
    }

    // Bit index is Calendar.DAY_OF_WEEK - 1
    public int getDays() {
      return getSharedPreferences().getInt(getString(R.string.key_alarm_days), ALL_DAYS);
    }

    @Nullable
    public Radio getRadio() {
      final Radios radios = Radios.getInstance();
      final Radio radio = radios.getRadioFromId(getSharedPreferences().getString(getString(R.string.key_alarm_radio), ""));
      return (radio == null) ? radios.getLastPlayedRadio(AlarmService.this) : radio;
    }

    public boolean isStarted() {
      // Alarm set again after a reboot or an update: the service takes it over
      // (allowed here, the app is in use)
      if (!isStarted && getSharedPreferences().getBoolean(KEY_ARMED, false)) {
        try {
          startForegroundService(new Intent(AlarmService.this, AlarmService.class));
          isStarted = true;
        } catch (IllegalStateException illegalStateException) {
          Log.e(LOG_TAG, "isStarted: service can't be started", illegalStateException);
        }
      }
      return isStarted;
    }

    @NonNull
    private SharedPreferences getSharedPreferences() {
      return AlarmService.this.getSharedPreferences(LOG_TAG, MODE_PRIVATE);
    }
  }

  private class ConnectivityManagerNetworkCallback extends ConnectivityManager.NetworkCallback {
    @Override
    public void onAvailable(@NonNull Network network) {
      Log.d(LOG_TAG, "onAvailable");
      HANDLER.post(() -> {
        // Build on main thread so MediaController is bound to the main looper
        controllerFuture = new MediaController.Builder(AlarmService.this, sessionToken)
          .setListener(mediaControllerListener)
          .buildAsync();
        controllerFuture.addListener(new MediaBrowserConnectionCallback(), HANDLER::post);
        releaseConnectivityManagerCallback();
      });
    }

    @Override
    public void onLost(@NonNull Network network) {
      Log.d(LOG_TAG, "onLost");
    }
  }

  // Runnable executed when controller future completes
  private class MediaBrowserConnectionCallback implements Runnable {
    @Override
    public void run() {
      if (controllerFuture == null) {
        return;
      }
      try {
        // Get a MediaController for the MediaSession
        mediaController = controllerFuture.get();
        Log.d(LOG_TAG, "onConnected");
        // Launch radio
        if (Radios.isInit()) {
          launch();
        } else {
          // Robustness
          Radios.getInstance().addListener(new Radios.Listener() {
            @Override
            public void onInitEnd() {
              launch();
              Radios.getInstance().removeListener(this);
            }
          });
        }
      } catch (Exception exception) {
        Log.e(LOG_TAG, "MediaController connection failed", exception);
      }
    }

    private void launch() {
      if (isAndroidAutoConnected) {
        // Skipped this time only: next alarm is already set
        Log.d(LOG_TAG, "launch: Android Auto is connected => no launch");
        stopWaitingForStation();
        return;
      }
      final Radio radio = binder.getRadio();
      if (radio == null) {
        Log.e(LOG_TAG, "launch: alarm radio is null");
      } else if (mediaController == null) {
        Log.e(LOG_TAG, "launch: mediaController is null");
      } else {
        Log.d(LOG_TAG, "launch: alarm on radio => " + radio.getName());
        final Bundle args = new Bundle();
        args.putString(getString(R.string.key_alarm_radio), radio.getId());
        mediaController.sendCustomCommand(new SessionCommand(RadioService.ACTION_ALARM_PLAY, Bundle.EMPTY), args);
        if (isWaitingForStation) {
          // Kept until the station plays, to stop the backup sound then
          mediaController.addListener(stationListener);
          if (mediaController.isPlaying()) {
            onStationPlaying();
          }
        } else {
          releaseController();
        }
        return;
      }
      // Something went wrong, cancel alarm
      binder.cancelAlarm();
    }
  }
}