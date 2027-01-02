package com.custom.fastinstaller;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Pure-JVM security limits and validation guards for Wi-Fi receiver and archive extraction.
 */
public final class SecurityGuards {

    public static final int SOCKET_TIMEOUT_MS = 30_000;
    public static final int MAX_HEADER_LINE_BYTES = 8 * 1024;
    public static final int MAX_HEADERS = 64;
    public static final long MAX_UPLOAD_BYTES = 2L * 1024L * 1024L * 1024L;
    public static final int MAX_PIN_ATTEMPTS = 5;
    public static final long PIN_LOCKOUT_MS = 60_000L;

    public static final int MAX_ARCHIVE_ENTRIES = 2_000;
    public static final long MAX_ARCHIVE_UNCOMPRESSED_BYTES = 4L * 1024L * 1024L * 1024L;

    private SecurityGuards() {}

    public static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Tracks consecutive failed PIN attempts and locks out verification after {@link #MAX_PIN_ATTEMPTS}.
     */
    public static final class PinRateLimiter {
        private final int maxAttempts;
        private final long lockoutMs;
        private int failedAttempts = 0;
        private long lockedUntilMs = 0L;

        public PinRateLimiter() {
            this(MAX_PIN_ATTEMPTS, PIN_LOCKOUT_MS);
        }

        public PinRateLimiter(int maxAttempts, long lockoutMs) {
            this.maxAttempts = maxAttempts;
            this.lockoutMs = lockoutMs;
        }

        public synchronized long remainingLockoutMs(long nowMs) {
            if (nowMs >= lockedUntilMs) {
                return 0L;
            }
            return lockedUntilMs - nowMs;
        }

        public synchronized boolean verify(String expectedToken, String candidateToken, long nowMs) {
            if (nowMs < lockedUntilMs) {
                return false;
            }
            if (expectedToken == null || expectedToken.isEmpty()) {
                return true;
            }
            if (constantTimeEquals(expectedToken, candidateToken)) {
                failedAttempts = 0;
                lockedUntilMs = 0L;
                return true;
            }
            failedAttempts++;
            if (failedAttempts >= maxAttempts) {
                failedAttempts = 0;
                lockedUntilMs = nowMs + lockoutMs;
            }
            return false;
        }

        public synchronized void reset() {
            failedAttempts = 0;
            lockedUntilMs = 0L;
        }
    }

    /**
     * Returns true when Content-Length is absent (-1) or within [0, maxBytes].
     */
    public static boolean isContentLengthAllowed(long contentLength, long maxBytes) {
        if (contentLength == -1L) return true;
        return contentLength >= 0L && contentLength <= maxBytes;
    }

    public static String sanitizeUploadName(String rawName) {
        if (rawName == null) return "upload.apk";
        String name = rawName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        String safe = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        while (safe.contains("..")) {
            safe = safe.replace("..", "_");
        }
        if (safe.isEmpty() || ".".equals(safe) || "_".equals(safe)) {
            return "upload.apk";
        }
        if (safe.length() > 120) {
            safe = safe.substring(safe.length() - 120);
        }
        return safe;
    }

    /**
     * Rejects absolute paths, Windows drive letters, NUL bytes, and zip-slip traversal.
     */
    public static boolean isSafeEntryName(String entryName) {
        if (entryName == null || entryName.isEmpty()) return false;
        if (entryName.indexOf('\0') >= 0) return false;
        String normalized = entryName.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:.*")) {
            return false;
        }
        for (String seg : normalized.split("/")) {
            if ("..".equals(seg)) return false;
        }
        return true;
    }

    public static boolean isSafeArchiveTarget(File destDir, String entryName) {
        if (destDir == null || !isSafeEntryName(entryName)) return false;
        try {
            String base = destDir.getCanonicalPath();
            if (!base.endsWith(File.separator)) base = base + File.separator;
            File target = new File(destDir, entryName);
            return target.getCanonicalPath().startsWith(base);
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean isLocalInstallScheme(String scheme) {
        return "content".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme);
    }

    public static boolean isWebScheme(String scheme) {
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    public static boolean hasInstallableExtension(String path) {
        if (path == null || path.isEmpty()) return false;
        String lower = path.toLowerCase(java.util.Locale.US);
        return lower.endsWith(".apk")
                || lower.endsWith(".apks")
                || lower.endsWith(".apkm")
                || lower.endsWith(".xapk")
                || lower.endsWith(".zip")
                || lower.endsWith(".rar")
                || lower.endsWith(".7z");
    }

    /**
     * Extracts a safe local storage path embedded in file-manager FileProvider paths
     * such as {@code /root/storage/emulated/0/Download/app.apk}. Rejects traversal and
     * paths outside {@code /storage/} (or {@code /sdcard/}).
     */
    public static String extractStoragePathFromProviderPath(String uriPath) {
        if (uriPath == null || uriPath.isEmpty() || uriPath.indexOf('\0') >= 0
                || uriPath.indexOf('\\') >= 0) {
            return null;
        }
        String candidate = null;
        int storageIdx = uriPath.indexOf("/storage/");
        if (storageIdx >= 0) {
            candidate = uriPath.substring(storageIdx);
        } else {
            int sdcardIdx = uriPath.indexOf("/sdcard/");
            if (sdcardIdx >= 0) {
                candidate = "/storage/emulated/0/" + uriPath.substring(sdcardIdx + "/sdcard/".length());
            }
        }
        if (candidate == null || !candidate.startsWith("/storage/")) return null;
        for (String seg : candidate.split("/")) {
            if ("..".equals(seg) || ".".equals(seg)) return null;
        }
        return candidate;
    }

    /**
     * Enforces maximum entry count and total uncompressed byte budget during archive inspection/extraction.
     */
    public static final class ArchiveQuota {
        private final int maxEntries;
        private final long maxBytes;
        private int entries = 0;
        private long totalBytes = 0L;

        public ArchiveQuota() {
            this(MAX_ARCHIVE_ENTRIES, MAX_ARCHIVE_UNCOMPRESSED_BYTES);
        }

        public ArchiveQuota(int maxEntries, long maxBytes) {
            this.maxEntries = maxEntries;
            this.maxBytes = maxBytes;
        }

        public void recordEntry(String entryName) throws IOException {
            if (!isSafeEntryName(entryName)) {
                throw new IOException("Unsafe archive entry path: " + entryName);
            }
            entries++;
            if (entries > maxEntries) {
                throw new IOException("Archive exceeds max entry limit (" + maxEntries + ")");
            }
        }

        public void addBytes(long count) throws IOException {
            if (count <= 0) return;
            if (totalBytes > maxBytes - count) {
                throw new IOException("Archive exceeds uncompressed size limit (" + maxBytes + " bytes)");
            }
            totalBytes += count;
        }
    }
}
