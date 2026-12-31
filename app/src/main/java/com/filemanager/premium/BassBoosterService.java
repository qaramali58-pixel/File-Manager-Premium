package com.filemanager.premium;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public class BassBoosterService extends Service {

    private static final String PREFS_NAME = "fm_premium_prefs";
    private static final String KEY_BASS_ENABLED = "global_bass_enabled";
    private static final String KEY_BASS_LEVEL = "global_bass_level"; // 0..100 (50 = normal)

    public static final String ACTION_APPLY = "com.filemanager.premium.ACTION_APPLY_BASS";
    public static final String ACTION_STOP = "com.filemanager.premium.ACTION_STOP_BASS";
    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";

    private static final String CHANNEL_ID = "bass_booster_channel";
    private static final int NOTIFICATION_ID = 2042;

    private BassBoost globalBass;
    private Equalizer globalEq;
    private Virtualizer globalVirt;
    private LoudnessEnhancer globalLoudness;

    private final Handler watchdogHandler = new Handler(Looper.getMainLooper());
    private Runnable watchdogRunnable;
    private BroadcastReceiver volumeReceiver;
    private int currentLevel = 0;

    public static boolean isEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_BASS_ENABLED, false);
    }

    public static int getLevel(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_BASS_LEVEL, 0);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
        ed.putBoolean(KEY_BASS_ENABLED, enabled);
        if (enabled && !ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).contains(KEY_BASS_LEVEL)) {
            ed.putInt(KEY_BASS_LEVEL, 0);
        }
        ed.apply();
    }

    public static void setLevel(Context ctx, int level) {
        int clamped = Math.max(0, Math.min(100, level));
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_BASS_LEVEL, clamped)
                .apply();
    }

    public static void startOrUpdate(Context ctx) {
        try {
            Intent intent = new Intent(ctx, BassBoosterService.class);
            intent.setAction(ACTION_APPLY);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent);
            } else {
                ctx.startService(intent);
            }
        } catch (Exception e) {
            ErrorLogManager.logError(ctx, "BassBoosterStart", e);
        }
    }

    public static void stopService(Context ctx) {
        try {
            Intent intent = new Intent(ctx, BassBoosterService.class);
            intent.setAction(ACTION_STOP);
            ctx.startService(intent);
        } catch (Exception e) {
            try {
                ctx.stopService(new Intent(ctx, BassBoosterService.class));
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        registerVolumeWatcher();
        startWatchdog();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            cleanupAndStop();
            return START_NOT_STICKY;
        }

        if (!isEnabled(this)) {
            cleanupAndStop();
            return START_NOT_STICKY;
        }

        currentLevel = getLevel(this);
        Notification notif = buildNotification(currentLevel);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "BassStartForeground", e);
        }

        applyGlobalEffects(currentLevel, true);
        return START_STICKY;
    }

    private void registerVolumeWatcher() {
        if (volumeReceiver != null) return;
        volumeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!isEnabled(context)) return;
                // Re-assert bass & EQ immediately after any volume up/down or audio route change
                watchdogHandler.postDelayed(() -> {
                    if (isEnabled(BassBoosterService.this)) {
                        applyGlobalEffects(getLevel(BassBoosterService.this), true);
                    }
                }, 120);
            }
        };
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(ACTION_VOLUME_CHANGED);
            filter.addAction("android.media.AUDIO_BECOMING_NOISY");
            filter.addAction(Intent.ACTION_HEADSET_PLUG);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(volumeReceiver, filter);
            }
        } catch (Exception ignored) {
        }
    }

    private void startWatchdog() {
        if (watchdogRunnable != null) {
            watchdogHandler.removeCallbacks(watchdogRunnable);
        }
        watchdogRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isEnabled(BassBoosterService.this)) return;
                try {
                    int lvl = getLevel(BassBoosterService.this);
                    boolean needsReassert = (globalEq == null || !globalEq.getEnabled())
                            || (lvl > 50 && (globalBass == null || !globalBass.getEnabled()));
                    if (needsReassert) {
                        applyGlobalEffects(lvl, true);
                    }
                } catch (Exception ignored) {
                    applyGlobalEffects(getLevel(BassBoosterService.this), true);
                }
                watchdogHandler.postDelayed(this, 2500);
            }
        };
        watchdogHandler.postDelayed(watchdogRunnable, 2500);
    }

    private void applyGlobalEffects(int level, boolean forceReenable) {
        // 1. BassBoost capped at 520 to prevent hardware limiter from ducking voice/screen-reader volume
        try {
            if (globalBass == null) {
                globalBass = new BassBoost(100, 0);
            }
            if (forceReenable || globalBass.getEnabled() != (level > 50)) {
                globalBass.setEnabled(level > 50);
            }
            if (globalBass.getStrengthSupported()) {
                short strength = (short) (level <= 50 ? 0 : Math.min(520, ((level - 50) * 520) / 50));
                globalBass.setStrength(strength);
            }
        } catch (Exception e) {
            try {
                if (globalBass != null) globalBass.release();
            } catch (Exception ignored) {}
            globalBass = null;
        }

        // 2. Equalizer (Boom-boom sound-system bass + FULL loud vocals & crisp treble)
        try {
            if (globalEq == null) {
                globalEq = new Equalizer(100, 0);
            }
            if (forceReenable || !globalEq.getEnabled()) {
                globalEq.setEnabled(true);
            }
            applyCleanContourToEqualizer(globalEq, level);
        } catch (Exception e) {
            try {
                if (globalEq != null) globalEq.release();
            } catch (Exception ignored) {}
            globalEq = null;
        }

        // 3. LoudnessEnhancer makeup gain (0 to +750 mB) so overall volume NEVER drops when bass rises
        try {
            if (globalLoudness == null) {
                globalLoudness = new LoudnessEnhancer(0);
            }
            boolean useLoudness = level > 50;
            globalLoudness.setEnabled(useLoudness);
            if (useLoudness) {
                int gainMb = Math.min(750, ((level - 50) * 750) / 50);
                globalLoudness.setTargetGain(gainMb);
            } else {
                globalLoudness.setTargetGain(0);
            }
        } catch (Exception ignored) {
        }

        // Virtualizer intentionally disabled to keep voice loud, centered, and clear on speakers & headphones
        try {
            if (globalVirt != null) {
                globalVirt.setEnabled(false);
                globalVirt.release();
                globalVirt = null;
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Sound-system tuned contour (keeps voices & screen reader loud & crisp at all levels):
     * - 0%       : Deep bass cleanly removed
     * - 50%      : Normal flat default (0 dB)
     * - 51%-100% : Heavy punchy woofer bass + compensated vocal presence + crisp treble clarity
     */
    public static void applyCleanContourToEqualizer(Equalizer eq, int level) {
        if (eq == null) return;
        try {
            short[] range = eq.getBandLevelRange();
            if (range == null || range.length < 2) return;
            short minLevel = range[0];
            short maxLevel = range[1];
            short bands = eq.getNumberOfBands();

            for (short b = 0; b < bands; b++) {
                int centerHz = eq.getCenterFreq(b) / 1000;
                short targetLevel = 0;

                if (level == 50) {
                    targetLevel = 0;
                } else if (level < 50) {
                    float cutFactor = (50 - level) / 50.0f;
                    if (centerHz <= 160) {
                        targetLevel = (short) Math.round(minLevel * 0.65f * cutFactor);
                    } else if (centerHz <= 350) {
                        targetLevel = (short) Math.round(minLevel * 0.30f * cutFactor);
                    } else {
                        targetLevel = 0;
                    }
                } else {
                    float f = (level - 50) / 50.0f;
                    if (centerHz <= 90) {
                        // Deep boom-boom sound-system sub-bass punch
                        targetLevel = (short) Math.round(maxLevel * 0.78f * f);
                    } else if (centerHz <= 200) {
                        // Tight kick punch
                        targetLevel = (short) Math.round(maxLevel * 0.55f * f);
                    } else if (centerHz <= 450) {
                        // Keep low-mids flat so bass never muddies or covers vocals
                        targetLevel = 0;
                    } else if (centerHz <= 1200) {
                        // Strong full voice body (prevents voice dipping)
                        targetLevel = (short) Math.round(maxLevel * 0.42f * f);
                    } else if (centerHz <= 3500) {
                        // Loud crisp vocal & screen reader presence
                        targetLevel = (short) Math.round(maxLevel * 0.52f * f);
                    } else {
                        // Clean sound-system treble sparkle
                        targetLevel = (short) Math.round(maxLevel * 0.42f * f);
                    }
                }

                targetLevel = (short) Math.max(minLevel, Math.min(maxLevel, targetLevel));
                eq.setBandLevel(b, targetLevel);
            }
        } catch (Exception ignored) {
        }
    }

    private void cleanupAndStop() {
        if (watchdogRunnable != null) {
            watchdogHandler.removeCallbacks(watchdogRunnable);
            watchdogRunnable = null;
        }
        if (volumeReceiver != null) {
            try {
                unregisterReceiver(volumeReceiver);
            } catch (Exception ignored) {}
            volumeReceiver = null;
        }
        releaseGlobalEffects();
        stopForeground(true);
        stopSelf();
    }

    private void releaseGlobalEffects() {
        try {
            if (globalBass != null) {
                globalBass.setEnabled(false);
                globalBass.release();
                globalBass = null;
            }
        } catch (Exception ignored) {}
        try {
            if (globalEq != null) {
                globalEq.setEnabled(false);
                globalEq.release();
                globalEq = null;
            }
        } catch (Exception ignored) {}
        try {
            if (globalLoudness != null) {
                globalLoudness.setEnabled(false);
                globalLoudness.release();
                globalLoudness = null;
            }
        } catch (Exception ignored) {}
        try {
            if (globalVirt != null) {
                globalVirt.setEnabled(false);
                globalVirt.release();
                globalVirt = null;
            }
        } catch (Exception ignored) {}
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Global Bass Booster",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps Global Sound-System Bass Booster active for all media");
            channel.setSound(null, null);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(int level) {
        Intent openIntent = new Intent(this, MainActivity.class);
        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        String modeText = level == 50 ? "Normal (50%)" : (level < 50 ? "Low Bass (" + level + "%)" : "Sound-System Bass (" + level + "%)");

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setContentTitle("File Manager Premium - Bass Booster")
                .setContentText("Active: " + modeText)
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        if (watchdogRunnable != null) {
            watchdogHandler.removeCallbacks(watchdogRunnable);
            watchdogRunnable = null;
        }
        if (volumeReceiver != null) {
            try {
                unregisterReceiver(volumeReceiver);
            } catch (Exception ignored) {}
            volumeReceiver = null;
        }
        releaseGlobalEffects();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
