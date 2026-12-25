package com.custom.fastinstaller;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure-JVM pre-install inspector for ELF 16 KB page alignment (`arm64-v8a`),
 * high-risk permission combinations (informational only), and Split Diet savings.
 */
final class CapabilityAndElfInspector {
    static final long PAGE_SIZE_16K = 16_384L;
    private static final int PT_LOAD = 1;
    private static final int MAX_HEADER_READ = 4096;

    static final class Elf16kReport {
        final int arm64LibsChecked;
        final List<String> unalignedLibs;

        Elf16kReport(int arm64LibsChecked, List<String> unalignedLibs) {
            this.arm64LibsChecked = arm64LibsChecked;
            this.unalignedLibs = unalignedLibs;
        }

        boolean isReady() {
            return unalignedLibs.isEmpty();
        }
    }

    static final class SplitDiet {
        final long totalBytes;
        final long selectedBytes;
        final long savedBytes;
        final int savedPercent;

        SplitDiet(long totalBytes, long selectedBytes) {
            this.totalBytes = Math.max(0L, totalBytes);
            this.selectedBytes = Math.max(0L, Math.min(this.totalBytes, selectedBytes));
            this.savedBytes = Math.max(0L, this.totalBytes - this.selectedBytes);
            this.savedPercent = this.totalBytes > 0L
                    ? (int) Math.round((this.savedBytes * 100.0) / this.totalBytes)
                    : 0;
        }
    }

    private CapabilityAndElfInspector() {}

    static Elf16kReport inspectApkElf16k(ZipFile zip) {
        if (zip == null) return new Elf16kReport(0, new ArrayList<>());
        int checked = 0;
        List<String> unaligned = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry e = entries.nextElement();
            String name = e.getName();
            if (name == null || e.isDirectory()) continue;
            if (!name.startsWith("lib/arm64-v8a/") || !name.endsWith(".so")) continue;
            try (InputStream in = zip.getInputStream(e)) {
                byte[] head = readUpTo(in, MAX_HEADER_READ);
                Boolean aligned = isElf64LoadAligned16k(head);
                if (aligned != null) {
                    checked++;
                    if (!aligned) {
                        unaligned.add(name.substring("lib/arm64-v8a/".length()));
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return new Elf16kReport(checked, unaligned);
    }

    /**
     * Returns true if all readable ELF64 PT_LOAD segments have `p_align >= 16384`,
     * false if any segment has smaller alignment, or null if not an ELF64 LE file.
     */
    static Boolean isElf64LoadAligned16k(byte[] buf) {
        if (buf == null || buf.length < 64) return null;
        if (buf[0] != 0x7f || buf[1] != 'E' || buf[2] != 'L' || buf[3] != 'F') return null;
        // EI_CLASS = 2 (64-bit), EI_DATA = 1 (little-endian)
        if (buf[4] != 2 || buf[5] != 1) return null;

        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        long phoff = bb.getLong(32);
        int phentsize = bb.getShort(54) & 0xFFFF;
        int phnum = bb.getShort(56) & 0xFFFF;
        if (phoff < 0 || phentsize < 56 || phnum == 0) return null;

        int loadCount = 0;
        for (int i = 0; i < phnum; i++) {
            long off = phoff + (long) i * phentsize;
            if (off + 56 > buf.length) break;
            int pType = bb.getInt((int) off);
            if (pType == PT_LOAD) {
                loadCount++;
                long pAlign = bb.getLong((int) off + 48);
                if (pAlign < PAGE_SIZE_16K) {
                    return Boolean.FALSE;
                }
            }
        }
        return loadCount > 0 ? Boolean.TRUE : null;
    }

    static List<String> detectRiskyCombos(Collection<String> permissions) {
        List<String> warnings = new ArrayList<>();
        if (permissions == null || permissions.isEmpty()) return warnings;
        Set<String> set = new HashSet<>();
        for (String p : permissions) {
            if (p != null) set.add(p.toUpperCase(Locale.ROOT));
        }
        boolean hasA11y = set.contains("ANDROID.PERMISSION.BIND_ACCESSIBILITY_SERVICE");
        boolean hasSms = set.contains("ANDROID.PERMISSION.READ_SMS")
                || set.contains("ANDROID.PERMISSION.RECEIVE_SMS")
                || set.contains("ANDROID.PERMISSION.SEND_SMS");
        boolean hasNotifListener = set.contains("ANDROID.PERMISSION.BIND_NOTIFICATION_LISTENER_SERVICE");
        boolean hasOverlay = set.contains("ANDROID.PERMISSION.SYSTEM_ALERT_WINDOW");
        boolean hasInstall = set.contains("ANDROID.PERMISSION.REQUEST_INSTALL_PACKAGES");

        if (hasA11y && hasSms) {
            warnings.add("Accessibility + SMS");
        }
        if (hasA11y && hasNotifListener) {
            warnings.add("Accessibility + Notifications");
        }
        if (hasOverlay && hasInstall) {
            warnings.add("Overlay + Sideload");
        }
        return warnings;
    }

    static SplitDiet computeSplitDiet(long totalBytes, long selectedBytes) {
        return new SplitDiet(totalBytes, selectedBytes);
    }

    private static byte[] readUpTo(InputStream in, int maxBytes) throws IOException {
        byte[] buf = new byte[maxBytes];
        int total = 0;
        while (total < maxBytes) {
            int n = in.read(buf, total, maxBytes - total);
            if (n < 0) break;
            total += n;
        }
        if (total == maxBytes) return buf;
        byte[] out = new byte[total];
        System.arraycopy(buf, 0, out, 0, total);
        return out;
    }
}
