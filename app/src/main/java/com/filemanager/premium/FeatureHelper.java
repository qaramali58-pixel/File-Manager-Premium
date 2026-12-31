package com.filemanager.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class FeatureHelper {

    private static final String PREFS_NAME = "fm_premium_prefs";
    private static final String KEY_HIDDEN = "show_hidden_files";
    private static final String KEY_FAVORITES = "favorites_json";
    private static final String KEY_TRASH = "trash_json";

    public static class FavoriteItem {
        public final String path;
        public final String label;
        public final boolean isDir;

        public FavoriteItem(String path, String label, boolean isDir) {
            this.path = path;
            this.label = label;
            this.isDir = isDir;
        }
    }

    public static class TrashItem {
        public final String id;
        public final String originalPath;
        public final String originalName;
        public final String trashPath;
        public final long deletedAt;

        public TrashItem(String id, String originalPath, String originalName, String trashPath, long deletedAt) {
            this.id = id;
            this.originalPath = originalPath;
            this.originalName = originalName;
            this.trashPath = trashPath;
            this.deletedAt = deletedAt;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // ==================== HIDDEN FILES ====================

    public static boolean isShowHidden(Context ctx) {
        return prefs(ctx).getBoolean(KEY_HIDDEN, false);
    }

    public static void setShowHidden(Context ctx, boolean show) {
        prefs(ctx).edit().putBoolean(KEY_HIDDEN, show).apply();
    }

    // ==================== FORMATTING & INFO ====================

    public static String formatBytes(long bytes) {
        if (bytes < 0) bytes = 0;
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    public static String formatDate(long millis) {
        if (millis <= 0) return "Unknown";
        return new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(new Date(millis));
    }

    public static String getStorageInfoText(List<FileHelper.StorageItem> storages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < storages.size(); i++) {
            FileHelper.StorageItem s = storages.get(i);
            sb.append(s.label).append("\n");
            try {
                StatFs stat = new StatFs(s.path);
                long total = stat.getTotalBytes();
                long free = stat.getAvailableBytes();
                long used = Math.max(0L, total - free);
                int pct = total > 0 ? (int) Math.round((used * 100.0) / total) : 0;
                sb.append("Total: ").append(formatBytes(total)).append("\n");
                sb.append("Used: ").append(formatBytes(used)).append(" (").append(pct).append("%)\n");
                sb.append("Free: ").append(formatBytes(free)).append("\n");
            } catch (Exception e) {
                sb.append("Space info unavailable\n");
            }
            if (i < storages.size() - 1) sb.append("\n");
        }
        return sb.toString().trim();
    }

    public static String getDetailsText(File file) {
        if (file == null || !file.exists()) return "Item not found.";
        StringBuilder sb = new StringBuilder();
        sb.append("Name: ").append(file.getName()).append("\n");
        sb.append("Type: ").append(file.isDirectory() ? "Folder" : "File").append("\n");
        if (file.isDirectory()) {
            long[] stats = new long[3]; // [bytes, files, folders]
            calcDirStats(file, stats, 0);
            sb.append("Size: ").append(formatBytes(stats[0])).append("\n");
            sb.append("Contains: ").append(stats[1]).append(" file(s), ").append(stats[2]).append(" folder(s)\n");
        } else {
            sb.append("Size: ").append(formatBytes(file.length())).append("\n");
            sb.append("Format: ").append(FileHelper.detectMimeType(file)).append("\n");
        }
        sb.append("Modified: ").append(formatDate(file.lastModified())).append("\n");
        sb.append("Path: ").append(file.getAbsolutePath());
        return sb.toString();
    }

    private static void calcDirStats(File dir, long[] stats, int depth) {
        if (dir == null || depth > 12) return;
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) {
                stats[2]++;
                calcDirStats(c, stats, depth + 1);
            } else {
                stats[1]++;
                stats[0] += Math.max(0L, c.length());
            }
        }
    }

    public static boolean isImageFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp");
    }

    public static boolean isZipFile(String name) {
        if (name == null) return false;
        return name.toLowerCase(Locale.US).endsWith(".zip");
    }

    // ==================== ZIP & UNZIP ====================

    public static File extractZipToFolder(File zipFile) throws IOException {
        if (zipFile == null || !zipFile.exists()) {
            throw new IOException("ZIP file not found");
        }
        File parent = zipFile.getParentFile();
        if (parent == null || !parent.exists()) {
            throw new IOException("Parent folder not accessible");
        }
        String baseName = zipFile.getName();
        int dot = baseName.lastIndexOf('.');
        if (dot > 0) baseName = baseName.substring(0, dot);
        baseName = baseName.trim();
        if (baseName.isEmpty()) baseName = "Extracted";

        File outDir = FileHelper.resolveNonConflictingDestination(parent, baseName);
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IOException("Folder nahi ban saka: " + outDir.getName());
        }
        String canonicalBase = outDir.getCanonicalPath();
        String canonicalPrefix = canonicalBase + File.separator;

        byte[] buffer = new byte[8192];
        int extractedFiles = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String rawName = entry.getName().replace('\\', '/');
                while (rawName.startsWith("/")) {
                    rawName = rawName.substring(1);
                }
                if (rawName.isEmpty()) {
                    zis.closeEntry();
                    continue;
                }

                File outFile = new File(outDir, rawName);
                String canonicalOut = outFile.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalPrefix) && !canonicalOut.equals(canonicalBase)) {
                    // Zip-Slip protection
                    zis.closeEntry();
                    continue;
                }

                if (entry.isDirectory() || rawName.endsWith("/")) {
                    outFile.mkdirs();
                } else {
                    File p = outFile.getParentFile();
                    if (p != null && !p.exists()) p.mkdirs();
                    try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outFile))) {
                        int len;
                        while ((len = zis.read(buffer)) > 0) {
                            bos.write(buffer, 0, len);
                        }
                        bos.flush();
                    }
                    extractedFiles++;
                }
                zis.closeEntry();
            }
        }
        if (extractedFiles == 0) {
            throw new IOException("ZIP file khali hai ya supported nahi hai");
        }
        return outDir;
    }

    public static File compressToZip(List<File> sources, File destDir) throws IOException {
        if (sources == null || sources.isEmpty()) throw new IOException("No files selected");
        String first = sources.get(0).getName();
        int dot = first.lastIndexOf('.');
        String base = (sources.size() == 1 && dot > 0) ? first.substring(0, dot) : first;
        if (sources.size() > 1) base = "Archive";
        File outZip = FileHelper.resolveNonConflictingDestination(destDir, base + ".zip");

        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outZip)))) {
            for (File src : sources) {
                if (src != null && src.exists()) {
                    zipNode(src, src.getName(), zos);
                }
            }
            zos.flush();
        }
        return outZip;
    }

    private static void zipNode(File node, String entryName, ZipOutputStream zos) throws IOException {
        if (node.isDirectory()) {
            File[] children = node.listFiles();
            if (children == null || children.length == 0) {
                zos.putNextEntry(new ZipEntry(entryName.endsWith("/") ? entryName : entryName + "/"));
                zos.closeEntry();
                return;
            }
            for (File c : children) {
                zipNode(c, entryName + "/" + c.getName(), zos);
            }
        } else {
            byte[] buf = new byte[8192];
            try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(node))) {
                zos.putNextEntry(new ZipEntry(entryName));
                int len;
                while ((len = bis.read(buf)) > 0) {
                    zos.write(buf, 0, len);
                }
                zos.closeEntry();
            }
        }
    }

    // ==================== FAVORITES ====================

    public static List<FavoriteItem> getFavorites(Context ctx) {
        List<FavoriteItem> list = new ArrayList<>();
        try {
            String raw = prefs(ctx).getString(KEY_FAVORITES, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String path = obj.optString("path", "");
                String label = obj.optString("label", new File(path).getName());
                boolean isDir = obj.optBoolean("isDir", false);
                if (!path.isEmpty() && new File(path).exists()) {
                    list.add(new FavoriteItem(path, label, isDir));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static boolean isFavorite(Context ctx, String path) {
        String norm = FileHelper.normalizePath(path);
        for (FavoriteItem item : getFavorites(ctx)) {
            if (FileHelper.normalizePath(item.path).equals(norm)) return true;
        }
        return false;
    }

    public static void addFavorite(Context ctx, File file) {
        if (file == null || !file.exists()) return;
        String norm = FileHelper.normalizePath(file.getAbsolutePath());
        List<FavoriteItem> items = getFavorites(ctx);
        for (FavoriteItem f : items) {
            if (FileHelper.normalizePath(f.path).equals(norm)) return;
        }
        items.add(new FavoriteItem(norm, file.getName(), file.isDirectory()));
        saveFavorites(ctx, items);
    }

    public static void removeFavorite(Context ctx, String path) {
        String norm = FileHelper.normalizePath(path);
        List<FavoriteItem> items = getFavorites(ctx);
        List<FavoriteItem> next = new ArrayList<>();
        for (FavoriteItem f : items) {
            if (!FileHelper.normalizePath(f.path).equals(norm)) next.add(f);
        }
        saveFavorites(ctx, next);
    }

    private static void saveFavorites(Context ctx, List<FavoriteItem> items) {
        JSONArray arr = new JSONArray();
        try {
            for (FavoriteItem f : items) {
                JSONObject obj = new JSONObject();
                obj.put("path", f.path);
                obj.put("label", f.label);
                obj.put("isDir", f.isDir);
                arr.put(obj);
            }
        } catch (Exception ignored) {
        }
        prefs(ctx).edit().putString(KEY_FAVORITES, arr.toString()).apply();
    }

    // ==================== RECYCLE BIN (TRASH) ====================

    private static File getTrashDirFor(File src, String fallbackStorageRoot) {
        String root = fallbackStorageRoot;
        String abs = FileHelper.normalizePath(src.getAbsolutePath());
        if (abs.startsWith("/storage/emulated/0")) {
            root = "/storage/emulated/0";
        }
        File dir = new File(root, ".fm_trash");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static boolean moveToTrash(Context ctx, File src, String storageRoot) {
        if (src == null || !src.exists()) return false;
        try {
            File trashDir = getTrashDirFor(src, storageRoot);
            String id = UUID.randomUUID().toString();
            File dst = new File(trashDir, id + "_" + src.getName());
            boolean moved = src.renameTo(dst);
            if (!moved) {
                if (FileHelper.copyRecursively(src, dst)) {
                    FileHelper.deleteRecursively(src);
                    moved = dst.exists();
                }
            }
            if (moved) {
                List<TrashItem> items = getTrashItems(ctx);
                items.add(0, new TrashItem(
                        id,
                        FileHelper.normalizePath(src.getAbsolutePath()),
                        src.getName(),
                        FileHelper.normalizePath(dst.getAbsolutePath()),
                        System.currentTimeMillis()
                ));
                saveTrashItems(ctx, items);
                return true;
            }
        } catch (Exception e) {
            ErrorLogManager.logError(ctx, "moveToTrash", e);
        }
        return false;
    }

    public static List<TrashItem> getTrashItems(Context ctx) {
        List<TrashItem> list = new ArrayList<>();
        boolean dirty = false;
        try {
            String raw = prefs(ctx).getString(KEY_TRASH, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String tPath = obj.optString("trashPath", "");
                if (!tPath.isEmpty() && new File(tPath).exists()) {
                    list.add(new TrashItem(
                            obj.optString("id", ""),
                            obj.optString("originalPath", ""),
                            obj.optString("originalName", ""),
                            tPath,
                            obj.optLong("deletedAt", 0L)
                    ));
                } else {
                    dirty = true;
                }
            }
        } catch (Exception ignored) {
        }
        if (dirty) saveTrashItems(ctx, list);
        return list;
    }

    public static boolean restoreTrashItem(Context ctx, TrashItem item) {
        if (item == null) return false;
        File trashed = new File(item.trashPath);
        if (!trashed.exists()) return false;
        try {
            File orig = new File(item.originalPath);
            File parent = orig.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File dst = orig.exists()
                    ? FileHelper.resolveNonConflictingDestination(parent, item.originalName)
                    : orig;
            boolean ok = trashed.renameTo(dst);
            if (!ok && FileHelper.copyRecursively(trashed, dst)) {
                FileHelper.deleteRecursively(trashed);
                ok = dst.exists();
            }
            if (ok) {
                removeTrashRecord(ctx, item.id);
                return true;
            }
        } catch (Exception e) {
            ErrorLogManager.logError(ctx, "restoreTrashItem", e);
        }
        return false;
    }

    public static boolean deleteTrashPermanently(Context ctx, TrashItem item) {
        if (item == null) return false;
        File trashed = new File(item.trashPath);
        boolean ok = !trashed.exists() || FileHelper.deleteRecursively(trashed);
        removeTrashRecord(ctx, item.id);
        return ok;
    }

    public static int emptyTrash(Context ctx) {
        List<TrashItem> items = getTrashItems(ctx);
        int count = 0;
        for (TrashItem item : items) {
            File trashed = new File(item.trashPath);
            if (!trashed.exists() || FileHelper.deleteRecursively(trashed)) {
                count++;
            }
        }
        saveTrashItems(ctx, new ArrayList<>());
        return count;
    }

    private static void removeTrashRecord(Context ctx, String id) {
        List<TrashItem> items = getTrashItems(ctx);
        List<TrashItem> next = new ArrayList<>();
        for (TrashItem t : items) {
            if (!t.id.equals(id)) next.add(t);
        }
        saveTrashItems(ctx, next);
    }

    private static void saveTrashItems(Context ctx, List<TrashItem> items) {
        JSONArray arr = new JSONArray();
        try {
            for (TrashItem t : items) {
                JSONObject obj = new JSONObject();
                obj.put("id", t.id);
                obj.put("originalPath", t.originalPath);
                obj.put("originalName", t.originalName);
                obj.put("trashPath", t.trashPath);
                obj.put("deletedAt", t.deletedAt);
                arr.put(obj);
            }
        } catch (Exception ignored) {
        }
        prefs(ctx).edit().putString(KEY_TRASH, arr.toString()).apply();
    }
}
