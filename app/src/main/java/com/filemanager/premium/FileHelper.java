package com.filemanager.premium;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.StrictMode;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class FileHelper {

    public static class StorageItem {
        public final String label;
        public final String path;

        public StorageItem(String label, String path) {
            this.label = label;
            this.path = path;
        }
    }

    public static String normalizePath(String path) {
        if (path == null || path.trim().isEmpty()) return "";
        String p;
        try {
            p = new File(path).getCanonicalPath();
        } catch (Exception e) {
            p = path;
        }
        if (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    public static String makeItemKey(File fileObj) {
        if (fileObj == null) return "";
        return normalizePath(fileObj.getAbsolutePath());
    }

    public static boolean isReadableDir(String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            File f = new File(normalizePath(path));
            return f.exists() && f.isDirectory();
        } catch (Exception e) {
            return false;
        }
    }

    public static List<StorageItem> getAvailableStorages() {
        List<StorageItem> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        String internalPath = "/storage/emulated/0";
        try {
            internalPath = Environment.getExternalStorageDirectory().getAbsolutePath();
        } catch (Exception ignored) {
        }
        addStorage(list, seen, "Internal Storage", internalPath);

        try {
            File storageRoot = new File("/storage");
            if (storageRoot.exists() && storageRoot.isDirectory()) {
                File[] entries = storageRoot.listFiles();
                if (entries != null) {
                    for (File entry : entries) {
                        String name = entry.getName();
                        String path = entry.getAbsolutePath();
                        String lowerName = name.toLowerCase(Locale.US);
                        if (!"emulated".equals(lowerName) && !"self".equals(lowerName)
                                && !lowerName.contains("emulated") && !"asec".equals(lowerName)
                                && !"obb".equals(lowerName) && isReadableDir(path)) {
                            String lower = name.toLowerCase(Locale.US);
                            String label = (lower.contains("usb") || lower.contains("otg"))
                                    ? "USB Storage (" + name + ")"
                                    : "SD Card (" + name + ")";
                            addStorage(list, seen, label, path);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (list.isEmpty()) {
            list.add(new StorageItem("Internal Storage", "/storage/emulated/0"));
        }
        return list;
    }

    private static void addStorage(List<StorageItem> list, Set<String> seen, String label, String path) {
        String norm = normalizePath(path);
        if (!norm.isEmpty() && !seen.contains(norm) && isReadableDir(norm)) {
            seen.add(norm);
            list.add(new StorageItem(label, norm));
        }
    }

    public static String getFormatStorageLabel(StorageItem storageObj) {
        String lower = (storageObj != null && storageObj.label != null)
                ? storageObj.label.toLowerCase(Locale.US) : "";
        if (lower.contains("usb")) return "Format USB Drive";
        if (lower.contains("sd")) return "Format SD Card";
        return "Format Internal Storage";
    }

    public static boolean copyStream(InputStream inStream, OutputStream outStream) {
        try {
            byte[] buf = new byte[8192];
            int len;
            while ((len = inStream.read(buf)) > 0) {
                outStream.write(buf, 0, len);
            }
            outStream.flush();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static File copyToCacheForShare(Context ctx, File srcFile) {
        try {
            File cacheRoot = ctx.getExternalCacheDir();
            if (cacheRoot == null) cacheRoot = ctx.getCacheDir();
            if (cacheRoot == null) return srcFile;

            File shareDir = new File(cacheRoot, "share_tmp");
            if (!shareDir.exists()) shareDir.mkdirs();

            File outFile = new File(shareDir, srcFile.getName());
            try (InputStream in = new FileInputStream(srcFile);
                 OutputStream out = new FileOutputStream(outFile)) {
                copyStream(in, out);
            }
            if (outFile.exists()) return outFile;
        } catch (Exception e) {
            ErrorLogManager.logError(ctx, "copyToCacheForShare", e);
        }
        return srcFile;
    }

    public static Uri buildShareUri(Context ctx, File fileObj) {
        try {
            return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", fileObj);
        } catch (Exception e) {
            ErrorLogManager.logError(ctx, "FileProvider", e);
        }
        try {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
            return Uri.fromFile(fileObj);
        } catch (Exception ignored) {
        }
        return Uri.parse("file://" + fileObj.getAbsolutePath());
    }

    public static String detectMimeType(File fileObj) {
        if (fileObj == null || fileObj.getName() == null) return "*/*";
        String lower = fileObj.getName().toLowerCase(Locale.US);
        if (lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".ogg")
                || lower.endsWith(".wav") || lower.endsWith(".opus") || lower.endsWith(".aac")
                || lower.endsWith(".flac")) {
            return "audio/*";
        } else if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".3gp")
                || lower.endsWith(".webm") || lower.endsWith(".avi") || lower.endsWith(".mov")) {
            return "video/*";
        } else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp")) {
            return "image/*";
        } else if (lower.endsWith(".pdf")) {
            return "application/pdf";
        } else if (lower.endsWith(".txt") || lower.endsWith(".log") || lower.endsWith(".json")) {
            return "text/plain";
        } else if (lower.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        return "*/*";
    }

    public static boolean isMediaFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".ogg")
                || lower.endsWith(".wav") || lower.endsWith(".opus") || lower.endsWith(".aac")
                || lower.endsWith(".flac") || lower.endsWith(".mp4") || lower.endsWith(".mkv")
                || lower.endsWith(".3gp") || lower.endsWith(".webm") || lower.endsWith(".avi")
                || lower.endsWith(".mov");
    }

    public static String formatTime(long ms) {
        long sec = Math.max(0, ms / 1000L);
        return String.format(Locale.US, "%02d:%02d (%ds)", sec / 60L, sec % 60L, sec);
    }

    public static boolean deleteRecursively(File target) {
        if (target == null || !target.exists()) return false;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) return false;
                }
            }
        }
        return target.delete();
    }

    public static boolean copyRecursively(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) return false;
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    File nextDst = new File(dst, child.getName());
                    if (!copyRecursively(child, nextDst)) return false;
                }
            }
            return true;
        } else {
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = new FileOutputStream(dst)) {
                return copyStream(in, out);
            }
        }
    }

    public static File resolveNonConflictingDestination(File destDir, String name) {
        File candidate = new File(destDir, name);
        if (!candidate.exists()) return candidate;
        int dot = name.lastIndexOf('.');
        String base = (dot > 0) ? name.substring(0, dot) : name;
        String ext = (dot > 0) ? name.substring(dot) : "";
        int index = 1;
        while (candidate.exists()) {
            candidate = new File(destDir, base + "_copy" + index + ext);
            index++;
        }
        return candidate;
    }
}
