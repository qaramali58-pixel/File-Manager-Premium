package com.filemanager.premium;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ErrorLogManager {

    private static final String LOG_FILE_NAME = "app_error_report.txt";
    private static final int MAX_LOG_CHARS = 12000;

    public static void installCrashHandler(final Context context) {
        final Context appCtx = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            logError(appCtx, "CRASH [" + thread.getName() + "]", throwable);
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, throwable);
            }
        });
    }

    public static void logError(Context context, String tag, Throwable throwable) {
        StringWriter sw = new StringWriter();
        if (throwable != null) {
            throwable.printStackTrace(new PrintWriter(sw));
        }
        logMessage(context, tag + ": " + sw.toString());
    }

    public static synchronized void logMessage(Context context, String message) {
        if (context == null) return;
        try {
            String pkg = context.getPackageName();
            String safeMsg = sanitize(message, pkg);
            String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            String entry = "[" + timestamp + "] (SDK " + Build.VERSION.SDK_INT + ") " + safeMsg + "\n\n";

            String existing = readRaw(context);
            String combined = entry + existing;
            if (combined.length() > MAX_LOG_CHARS) {
                combined = combined.substring(0, MAX_LOG_CHARS);
            }

            File logFile = new File(context.getFilesDir(), LOG_FILE_NAME);
            FileOutputStream fos = new FileOutputStream(logFile, false);
            fos.write(combined.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.close();
        } catch (Exception ignored) {
        }
    }

    public static synchronized String getReport(Context context) {
        if (context == null) return "No errors recorded.";
        String raw = readRaw(context);
        if (raw.trim().isEmpty()) {
            return "No errors recorded.\nAndroid API: " + Build.VERSION.SDK_INT
                    + "\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL;
        }
        return sanitize(raw, context.getPackageName());
    }

    public static synchronized void clearReport(Context context) {
        if (context == null) return;
        try {
            File logFile = new File(context.getFilesDir(), LOG_FILE_NAME);
            if (logFile.exists()) {
                logFile.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private static String readRaw(Context context) {
        File logFile = new File(context.getFilesDir(), LOG_FILE_NAME);
        if (!logFile.exists()) return "";
        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(logFile);
             BufferedReader reader = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    public static String sanitize(String input, String packageName) {
        if (input == null) return "";
        String out = input;
        if (packageName != null && !packageName.isEmpty()) {
            out = out.replace(packageName, "[app]");
        }
        return out;
    }
}
