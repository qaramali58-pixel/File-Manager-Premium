package com.filemanager.premium;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.Build;
import android.os.StrictMode;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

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

    public static List<StorageItem> getAvailableStorages(Context ctx) {
        List<StorageItem> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // Always add Internal Storage first
        String internalPath = "/storage/emulated/0";
        try {
            internalPath = Environment.getExternalStorageDirectory().getAbsolutePath();
        } catch (Exception ignored) {
        }
        addStorage(list, seen, "Internal Storage", internalPath);

        // Method 1: StorageManager.getStorageVolumes() (Official API 24+ way for SD Card & USB OTG)
        if (ctx != null) {
            try {
                StorageManager sm = (StorageManager) ctx.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    List<StorageVolume> volumes = sm.getStorageVolumes();
                    if (volumes != null) {
                        for (StorageVolume vol : volumes) {
                            if (vol == null || vol.isPrimary()) continue;
                            String state = vol.getState();
                            if (!Environment.MEDIA_MOUNTED.equals(state)
                                    && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                                continue;
                            }
                            String volPath = null;
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                File dir = vol.getDirectory();
                                if (dir != null) volPath = dir.getAbsolutePath();
                            }
                            if ((volPath == null || volPath.isEmpty()) && vol.getUuid() != null) {
                                String candidate = "/storage/" + vol.getUuid();
                                if (new File(candidate).exists()) {
                                    volPath = candidate;
                                }
                            }
                            if (volPath == null || volPath.isEmpty()) {
                                try {
                                    java.lang.reflect.Method m = vol.getClass().getMethod("getPath");
                                    Object res = m.invoke(vol);
                                    if (res instanceof String) volPath = (String) res;
                                } catch (Exception ignored) {
                                }
                            }
                            if (volPath != null && !volPath.isEmpty()) {
                                String desc = "";
                                try {
                                    desc = vol.getDescription(ctx);
                                } catch (Exception ignored) {
                                }
                                String lowerDesc = (desc == null ? "" : desc).toLowerCase(Locale.US);
                                String uuid = vol.getUuid() != null ? vol.getUuid() : new File(volPath).getName();
                                String lowerUuid = uuid.toLowerCase(Locale.US);
                                boolean isUsb = lowerDesc.contains("usb") || lowerDesc.contains("otg")
                                        || lowerDesc.contains("flash") || lowerUuid.contains("usb")
                                        || lowerUuid.contains("otg");
                                String label = isUsb
                                        ? "USB Storage (" + uuid + ")"
                                        : "SD Card (" + uuid + ")";
                                addStorage(list, seen, label, volPath);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                ErrorLogManager.logError(ctx, "StorageManager", e);
            }

            // Method 2: Context.getExternalFilesDirs(null) (Works reliably even when /storage listing is blocked)
            try {
                File[] extDirs = ctx.getExternalFilesDirs(null);
                if (extDirs != null) {
                    for (File d : extDirs) {
                        if (d == null) continue;
                        String abs = d.getAbsolutePath();
                        int idx = abs.indexOf("/Android/");
                        if (idx > 0) {
                            String root = abs.substring(0, idx);
                            String name = new File(root).getName();
                            String lower = name.toLowerCase(Locale.US);
                            if (!"0".equals(name) && !lower.contains("emulated")) {
                                String label = (lower.contains("usb") || lower.contains("otg"))
                                        ? "USB Storage (" + name + ")"
                                        : "SD Card (" + name + ")";
                                addStorage(list, seen, label, root);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                ErrorLogManager.logError(ctx, "getExternalFilesDirs", e);
            }
        }

        // Method 3: Fallback scan of /storage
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
                            String label = (lowerName.contains("usb") || lowerName.contains("otg"))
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

    public static List<StorageItem> getAvailableStorages() {
        return getAvailableStorages(null);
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
        return copyToCacheForShare(ctx, srcFile, srcFile.getName());
    }

    public static File copyToCacheForShare(Context ctx, File srcFile, String targetFileName) {
        try {
            File cacheRoot = ctx.getExternalCacheDir();
            if (cacheRoot == null) cacheRoot = ctx.getCacheDir();
            if (cacheRoot == null) return srcFile;

            File shareDir = new File(cacheRoot, "share_tmp");
            if (!shareDir.exists()) shareDir.mkdirs();

            String safeName = (targetFileName != null && !targetFileName.trim().isEmpty())
                    ? targetFileName.replaceAll("[\\\\/:*?\"<>|]", "_")
                    : srcFile.getName();
            File outFile = new File(shareDir, safeName);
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
        boolean allDeleted = true;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        allDeleted = false;
                    }
                }
            }
        }
        if (!target.delete()) {
            allDeleted = false;
        }
        return allDeleted;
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

    public static String detectExtensionFromHeader(File file) {
        if (file == null || !file.exists() || !file.isFile()) return "";
        try (InputStream in = new FileInputStream(file)) {
            byte[] h = new byte[16];
            int n = in.read(h);
            if (n < 4) return "";

            // MP4 / M4A / MOV (ISO BMFF "ftyp" at offset 4)
            if (n >= 8 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p') {
                if (n >= 12 && h[8] == 'M' && h[9] == '4' && h[10] == 'A') {
                    return ".m4a";
                }
                return ".mp4";
            }
            // MP3 (ID3 tag or MPEG frame sync)
            if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') return ".mp3";
            if ((h[0] & 0xFF) == 0xFF && (h[1] & 0xE0) == 0xE0) return ".mp3";

            // WAV (RIFF....WAVE)
            if (n >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                    && h[8] == 'W' && h[9] == 'A' && h[10] == 'V' && h[11] == 'E') {
                return ".wav";
            }
            // OGG / OPUS
            if (h[0] == 'O' && h[1] == 'g' && h[2] == 'g' && h[3] == 'S') return ".ogg";
            // FLAC
            if (h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C') return ".flac";
            // PDF
            if (h[0] == '%' && h[1] == 'P' && h[2] == 'D' && h[3] == 'F') return ".pdf";
            // JPEG
            if ((h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) return ".jpg";
            // PNG
            if ((h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') return ".png";
        } catch (Exception ignored) {
        }
        return "";
    }
}
