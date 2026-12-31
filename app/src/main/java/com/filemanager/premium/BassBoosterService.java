package com.filemanager.premium;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.IBinder;

public class BassBoosterService extends Service {

    private static final String PREFS_NAME = "fm_premium_prefs";
    private static final String KEY_BASS_ENABLED = "global_bass_enabled";
    private static final String KEY_BASS_LEVEL = "global_bass_level"; // 0..100 (50 = normal)

    public static final String ACTION_APPLY = "com.filemanager.premium.ACTION_APPLY_BASS";
    public static final String ACTION_STOP = "com.filemanager.premium.ACTION_STOP_BASS";

    private static final String CHANNEL_ID = "bass_booster_channel";
    private static final int NOTIFICATION_ID = 2042;

    private BassBoost globalBass;
    private Equalizer globalEq;
    private Virtualizer globalVirt;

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
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            releaseGlobalEffects();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!isEnabled(this)) {
            releaseGlobalEffects();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        int level = getLevel(this);
        Notification notif = buildNotification(level);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "BassStartForeground", e);
        }

        applyGlobalEffects(level);
        return START_STICKY;
    }

    private void applyGlobalEffects(int level) {
        try {
            if (globalBass == null) {
                globalBass = new BassBoost(0, 0);
            }
            if (globalBass.getStrengthSupported()) {
                globalBass.setEnabled(level > 50);
                short strength = (short) (level <= 50 ? 0 : Math.min(1000, ((level - 50) * 1000) / 50));
                globalBass.setStrength(strength);
            } else {
                globalBass.setEnabled(level > 50);
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "GlobalBassBoost", e);
        }

        try {
            if (globalEq == null) {
                globalEq = new Equalizer(0, 0);
            }
            globalEq.setEnabled(true);
            applyCleanContourToEqualizer(globalEq, level);
        } catch (Exception e) {
            ErrorLogManager.logError(this, "GlobalEqualizer", e);
        }

        try {
            if (globalVirt == null) {
                globalVirt = new Virtualizer(0, 0);
            }
            if (globalVirt.getStrengthSupported()) {
                globalVirt.setEnabled(level > 50);
                short virtStrength = (short) (level <= 50 ? 0 : Math.min(450, ((level - 50) * 450) / 50));
                globalVirt.setStrength(virtStrength);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Tuned curve for clean, heavy bass WITHOUT muddying voice or music:
     * - 0%   : Bass cut cleanly (flat/reduced low end)
     * - 50%  : Normal default (0 dB across all bands)
     * - 51-100%: Deep heavy punch in sub/low bass + gentle vocal clarity lift (1-4 kHz)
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
                    float cutFactor = (50 - level) / 50.0f; // 0..1
                    if (centerHz <= 150) {
                        targetLevel = (short) Math.round(minLevel * 0.70f * cutFactor);
                    } else if (centerHz <= 350) {
                        targetLevel = (short) Math.round(minLevel * 0.35f * cutFactor);
                    } else {
                        targetLevel = 0;
                    }
                } else {
                    float boostFactor = (level - 50) / 50.0f; // 0..1
                    if (centerHz <= 120) {
                        // Deep, heavy bass punch (controlled to prevent distortion)
                        targetLevel = (short) Math.round(maxLevel * 0.85f * boostFactor);
                    } else if (centerHz <= 280) {
                        // Warm mid-bass body
                        targetLevel = (short) Math.round(maxLevel * 0.45f * boostFactor);
                    } else if (centerHz >= 1000 && centerHz <= 4000) {
                        // Crystal-clear vocal & screen reader clarity lift
                        targetLevel = (short) Math.round(maxLevel * 0.22f * boostFactor);
                    } else if (centerHz > 4000) {
                        // Crisp air/detail
                        targetLevel = (short) Math.round(maxLevel * 0.14f * boostFactor);
                    } else {
                        // Keep low-mids flat so sound never turns muddy
                        targetLevel = 0;
                    }
                }

                targetLevel = (short) Math.max(minLevel, Math.min(maxLevel, targetLevel));
                eq.setBandLevel(b, targetLevel);
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseGlobalEffects() {
        try {
            if (globalBass != null) {
                globalBass.setEnabled(false);
                globalBass.release();
                globalBass = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (globalEq != null) {
                globalEq.setEnabled(false);
                globalEq.release();
                globalEq = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (globalVirt != null) {
                globalVirt.setEnabled(false);
                globalVirt.release();
                globalVirt = null;
            }
        } catch (Exception ignored) {
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Global Bass Booster",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Keeps Global Bass Booster active for all media");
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

        String modeText = level == 50 ? "Normal (50%)" : (level < 50 ? "Low Bass (" + level + "%)" : "Heavy Bass (" + level + "%)");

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
        releaseGlobalEffects();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
