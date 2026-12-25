package com.henry.righteousthoughtbell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Foreground service that plays the gong sequence file.
 *
 * Only a single gong (a few seconds, extracted from Henry's
 * 15-minute file) is embedded. The service plays it at the start
 * and every 5 minutes up to and including the duration:
 * 15 min = gongs at 0/5/10/15, 20 min = 0/5/10/15/20.
 * Manual play (duration <= 0) defaults to 15 minutes.
 *
 * Audio uses USAGE_ALARM so it rings like an alarm clock (audible in
 * silent mode, volume follows the alarm stream). A partial wake lock
 * is held during playback. The notification has a 停止 action.
 *
 * The sound is the single resource R.raw.gong — swapping in Henry's
 * own audio is a one-file replacement of res/raw/gong.* (transcoded
 * to compressed m4a/ogg first) plus a rebuild.
 */
public class GongService extends Service {

    public static final String ACTION_STOP =
            "com.henry.righteousthoughtbell.STOP_GONG";
    public static final String EXTRA_DURATION_MINUTES = "duration_minutes";
    public static final String EXTRA_LABEL = "label";
    public static final String EXTRA_SINGLE_GONG = "single_gong";
    public static final String EXTRA_REMINDER_URI = "reminder_uri";
    public static final String EXTRA_REMINDER_TONE = "reminder_tone";
    public static final String EXTRA_START_OFFSET_MS = "start_offset_ms";
    public static final String EXTRA_VOLUME_PERCENT = "volume_percent";

    private static final String CHANNEL_ID = "gong_playback";
    private static final int NOTIFICATION_ID = 2001;

    /** Playback state for the 钟声 tab UI. */
    public interface StateListener {
        void onPlayingChanged(boolean playing);
    }

    private static volatile boolean playingState;
    private static StateListener stateListener;
    private static volatile MediaPlayer currentPlayer;

    /** Apply the unified volume to playback already in progress. */
    public static void applyVolumePercent(int percent) {
        MediaPlayer mp = currentPlayer;
        if (mp != null) {
            float volume = Math.max(0, Math.min(100, percent)) / 100f;
            try {
                mp.setVolume(volume, volume);
            } catch (Exception ignored) {
            }
        }
    }

    public static boolean isPlaying() {
        return playingState;
    }

    // Progress for the 钟声 tab.
    private static volatile long playbackStartElapsed;
    private static volatile long playbackTotalMillis;

    public static long progressElapsedMillis() {
        if (!playingState) {
            return 0L;
        }
        long elapsed = android.os.SystemClock.elapsedRealtime()
                - playbackStartElapsed;
        return Math.max(0L, Math.min(elapsed, playbackTotalMillis));
    }

    public static long progressTotalMillis() {
        return playbackTotalMillis > 0
                ? playbackTotalMillis : 15L * 60L * 1000L;
    }

    private static volatile GongService instance;

    /** Seek within the current gong session (钟声 page progress drag). */
    public static void seekToSession(long elapsedMillis) {
        GongService service = instance;
        if (service != null) {
            service.seekSession(elapsedMillis);
        }
    }

    public static void setStateListener(StateListener listener) {
        stateListener = listener;
    }

    private final Handler handler = new Handler();
    private MediaPlayer player;
    private PowerManager.WakeLock wakeLock;
    private boolean playing;
    private String label = "";

    private final Runnable stopTimer = new Runnable() {
        @Override
        public void run() {
            finish();
        }
    };

    private int gongsRemaining;
    private int sessionDurationMinutes;
    private int sessionVolumePercent = -1;

    private float effectiveVolume() {
        int percent = sessionVolumePercent >= 0
                ? sessionVolumePercent : Store.volumePercent(this);
        return Math.max(0, Math.min(100, percent)) / 100f;
    }
    private boolean sessionIsGong;

    private final Runnable gongTimer = new Runnable() {
        @Override
        public void run() {
            playOneGong();
            gongsRemaining--;
            if (gongsRemaining > 0) {
                handler.postDelayed(this, 5L * 60L * 1000L);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Lang.init(this);
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            // Stop requested from the notification or the 钟声 tab.
            // If we were started as a foreground service we still owe
            // a startForeground call before stopping.
            startForegroundWithNotification();
            finish();
            return START_NOT_STICKY;
        }
        // Must call startForeground promptly on every
        // startForegroundService.
        if (intent != null) {
            String extraLabel = intent.getStringExtra(EXTRA_LABEL);
            if (extraLabel != null && extraLabel.length() > 0) {
                label = extraLabel;
            }
        }
        startForegroundWithNotification();
        if (playing) {
            return START_NOT_STICKY;
        }
        int durationMinutes = intent == null
                ? 0
                : intent.getIntExtra(EXTRA_DURATION_MINUTES, 0);
        boolean singleGong = intent != null
                && intent.getBooleanExtra(EXTRA_SINGLE_GONG, false);
        String reminderUri = intent == null
                ? null : intent.getStringExtra(EXTRA_REMINDER_URI);
        if (durationMinutes <= 0) {
            durationMinutes = 15;
        }
        playing = true;
        instance = this;
        sessionVolumePercent = intent == null ? -1
                : intent.getIntExtra(EXTRA_VOLUME_PERCENT, -1);
        sessionDurationMinutes = durationMinutes;
        playbackTotalMillis = singleGong
                ? 10000L : durationMinutes * 60L * 1000L;
        playbackStartElapsed = android.os.SystemClock.elapsedRealtime();
        setPlayingState(true);
        acquireWakeLock(durationMinutes);
        int reminderTone = intent == null
                ? 0 : intent.getIntExtra(EXTRA_REMINDER_TONE, 0);
        if (reminderTone == 1 || reminderTone == 2
                || reminderTone == 4 || reminderTone == 5) {
            playBuiltInTone(reminderTone);
            handler.postDelayed(stopTimer, 15000L);
            return START_NOT_STICKY;
        }
        if (reminderUri != null && reminderUri.length() > 0) {
            playReminderTone(reminderUri);
            handler.postDelayed(stopTimer, 20000L);
            return START_NOT_STICKY;
        }
        // Gongs at 0, 5, 10, ... up to and including the duration.
        sessionIsGong = true;
        long startOffset = intent == null ? 0L
                : intent.getLongExtra(EXTRA_START_OFFSET_MS, 0L);
        if (startOffset > 0 && !singleGong) {
            seekSession(startOffset);
        } else {
            gongsRemaining = singleGong ? 1 : durationMinutes / 5 + 1;
            handler.post(gongTimer);
            // Finish shortly after the final gong's tail.
            handler.postDelayed(stopTimer,
                    playbackTotalMillis + 12000L);
        }
        return START_NOT_STICKY;
    }

    private void seekSession(final long elapsedMillis) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (!playing || !sessionIsGong) {
                    return;
                }
                long total = playbackTotalMillis;
                long target = Math.max(0L,
                        Math.min(elapsedMillis, total));
                handler.removeCallbacks(gongTimer);
                handler.removeCallbacks(stopTimer);
                playbackStartElapsed =
                        android.os.SystemClock.elapsedRealtime() - target;
                long interval = 5L * 60L * 1000L;
                int totalGongs = sessionDurationMinutes / 5 + 1;
                int nextIndex = (int) ((target + interval - 1)
                        / interval);
                if (nextIndex >= totalGongs) {
                    // Dragged to the end: final gong now, then stop.
                    gongsRemaining = 1;
                    handler.post(gongTimer);
                    handler.postDelayed(stopTimer, 12000L);
                    return;
                }
                gongsRemaining = totalGongs - nextIndex;
                long delay = nextIndex * interval - target;
                handler.postDelayed(gongTimer, Math.max(0L, delay));
                handler.postDelayed(stopTimer,
                        total - target + 12000L);
            }
        });
    }

    private void setPlayingState(boolean value) {
        playingState = value;
        StateListener listener = stateListener;
        if (listener != null) {
            listener.onPlayingChanged(value);
        }
    }

    private void startForegroundWithNotification() {
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null
                && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, Lang.t("钟声播放", "Bell playback"), NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(Lang.t("正念钟声响铃时显示，可停止播放", "Shown while the bell plays; tap to stop"));
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 2002, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, GongService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 2005, stop,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        String text = label.length() > 0
                ? label + Lang.t(" · 钟声播放中", " · Bell playing")
                : Lang.t("钟声播放中", "Bell playing");
        Notification notification = builder
                .setContentTitle(Lang.t("正念钟声", "Righteous Thought Bell"))
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        null, Lang.t("停止", "Stop"), stopPi).build())
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void acquireWakeLock(int durationMinutes) {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                    "righteousthoughtbell:gong");
            wakeLock.setReferenceCounted(false);
            long minutes = durationMinutes > 0 ? durationMinutes + 2L : 20L;
            wakeLock.acquire(minutes * 60L * 1000L);
        }
    }

    private void playOneGong() {
        releasePlayer();
        player = new MediaPlayer();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        player.setAudioAttributes(attrs);
        float volume = effectiveVolume();
        player.setVolume(volume, volume);
        currentPlayer = player;
        try {
            android.content.res.AssetFileDescriptor afd =
                    getResources().openRawResourceFd(R.raw.gong);
            if (afd == null) {
                return;
            }
            player.setDataSource(afd.getFileDescriptor(),
                    afd.getStartOffset(), afd.getLength());
            afd.close();
            player.prepare();
            player.start();
        } catch (Exception ignored) {
            // A failed gong must not break the remaining schedule.
        }
    }

    private int toneRepeatsLeft;

    private void playBuiltInTone(int tone) {
        toneRepeatsLeft = (tone == 4 || tone == 5) ? 3 : 1;
        releasePlayer();
        player = new MediaPlayer();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        player.setAudioAttributes(attrs);
        float volume = effectiveVolume();
        player.setVolume(volume, volume);
        currentPlayer = player;
        player.setOnCompletionListener(
                new MediaPlayer.OnCompletionListener() {
                    @Override
                    public void onCompletion(MediaPlayer mp) {
                        toneRepeatsLeft--;
                        if (toneRepeatsLeft > 0) {
                            try {
                                mp.seekTo(0);
                                mp.start();
                                return;
                            } catch (Exception ignored) {
                            }
                        }
                        finish();
                    }
                });
        try {
            android.content.res.AssetFileDescriptor afd =
                    getResources().openRawResourceFd(
                            (tone == 1 || tone == 4)
                                    ? R.raw.reminder_classic
                                    : R.raw.reminder_didi);
            if (afd == null) {
                finish();
                return;
            }
            player.setDataSource(afd.getFileDescriptor(),
                    afd.getStartOffset(), afd.getLength());
            afd.close();
            player.prepare();
            player.start();
        } catch (Exception e) {
            finish();
        }
    }

    private void playReminderTone(String uriString) {
        releasePlayer();
        player = new MediaPlayer();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        player.setAudioAttributes(attrs);
        currentPlayer = player;
        player.setOnCompletionListener(
                new MediaPlayer.OnCompletionListener() {
                    @Override
                    public void onCompletion(MediaPlayer mp) {
                        finish();
                    }
                });
        try {
            player.setDataSource(this, android.net.Uri.parse(uriString));
            player.prepare();
            player.start();
        } catch (Exception e) {
            finish();
        }
    }

    private void releasePlayer() {
        if (currentPlayer == player) {
            currentPlayer = null;
        }
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
    }

    private void finish() {
        if (instance == this) {
            instance = null;
        }
        sessionIsGong = false;
        handler.removeCallbacks(stopTimer);
        handler.removeCallbacks(gongTimer);
        releasePlayer();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
        boolean wasPlaying = playing;
        playing = false;
        if (wasPlaying) {
            setPlayingState(false);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(stopTimer);
        handler.removeCallbacks(gongTimer);
        releasePlayer();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
        if (playing) {
            playing = false;
            setPlayingState(false);
        }
        super.onDestroy();
    }
}
