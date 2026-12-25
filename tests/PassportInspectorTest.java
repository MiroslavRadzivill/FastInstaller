package com.custom.fastinstaller;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-JVM tests for SigningBlockParser and CapabilityAndElfInspector.
 */
public class PassportInspectorTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) {
            throw new AssertionError("FAILED: " + msg);
        }
    }

    public static void main(String[] args) throws Exception {
        testSigningBlockDetectsSchemesFrostingAndRotation();
        testSigningBlockHandlesCorruptOrPlainFile();
        testElf64AlignmentChecks();
        testRiskyPermissionCombos();
        testSplitDietCalculation();
        System.out.println("PassportInspectorTest: ALL " + checks + " assertions PASSED");
    }

    private static void testSigningBlockDetectsSchemesFrostingAndRotation() throws Exception {
        File tmp = File.createTempFile("fi_sig_", ".apk");
        try {
            byte[] v3Payload = new byte[12];
            ByteBuffer.wrap(v3Payload).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(4, SigningBlockParser.ID_V3_ROTATION_ATTR);

            ByteArrayOutputStream pairs = new ByteArrayOutputStream();
            writePair(pairs, SigningBlockParser.ID_SIG_V2, new byte[]{1, 2, 3});
            writePair(pairs, SigningBlockParser.ID_SIG_V3, v3Payload);
            writePair(pairs, SigningBlockParser.ID_PLAY_FROSTING, new byte[]{9, 9});
            writePair(pairs, SigningBlockParser.ID_SOURCE_STAMP_V2, new byte[]{7});
            byte[] pairBytes = pairs.toByteArray();

            long blockSizeValue = pairBytes.length + 8L + 16L;
            long cdOffset = 64L + 8L + blockSizeValue;

            ByteArrayOutputStream apk = new ByteArrayOutputStream();
            apk.write(new byte[64]); // fake zip entries
            byte[] sizeLE = new byte[8];
            ByteBuffer.wrap(sizeLE).order(ByteOrder.LITTLE_ENDIAN).putLong(blockSizeValue);
            apk.write(sizeLE);
            apk.write(pairBytes);
            apk.write(sizeLE);
            apk.write("APK Sig Block 42".getBytes(StandardCharsets.US_ASCII));
            // fake CD + EOCD
            byte[] eocd = new byte[22];
            ByteBuffer eb = ByteBuffer.wrap(eocd).order(ByteOrder.LITTLE_ENDIAN);
            eb.putInt(0, 0x06054b50);
            eb.putInt(16, (int) cdOffset);
            apk.write(eocd);

            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(apk.toByteArray());
            }

            SigningBlockParser.Info info = SigningBlockParser.inspect(tmp);
            check(info.hasBlock, "hasBlock");
            check(info.v2 && info.v3 && !info.v31, "v2+v3 detected");
            check(info.playFrosting, "Play Frosting detected");
            check(info.sourceStampV2, "Source Stamp v2 detected");
            check(info.hasRotationLineage, "v3 rotation lineage detected");
            check("v2/v3".equals(info.schemesLabel()), "schemesLabel: " + info.schemesLabel());
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static void writePair(ByteArrayOutputStream out, int id, byte[] val) {
        byte[] hdr = new byte[12];
        ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(0, 4L + val.length)
                .putInt(8, id);
        out.write(hdr, 0, hdr.length);
        out.write(val, 0, val.length);
    }

    private static void testSigningBlockHandlesCorruptOrPlainFile() throws Exception {
        File tmp = File.createTempFile("fi_bad_", ".apk");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write("not an apk".getBytes(StandardCharsets.UTF_8));
        }
        SigningBlockParser.Info info = SigningBlockParser.inspect(tmp);
        check(!info.hasBlock && !info.playFrosting, "plain file returns EMPTY");
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
    }

    private static void testElf64AlignmentChecks() {
        check(Boolean.TRUE.equals(CapabilityAndElfInspector.isElf64LoadAligned16k(makeElf64(16_384L))),
                "16KB aligned accepted");
        check(Boolean.TRUE.equals(CapabilityAndElfInspector.isElf64LoadAligned16k(makeElf64(65_536L))),
                "64KB aligned accepted");
        check(Boolean.FALSE.equals(CapabilityAndElfInspector.isElf64LoadAligned16k(makeElf64(4_096L))),
                "4KB aligned flagged");
        check(CapabilityAndElfInspector.isElf64LoadAligned16k(new byte[]{1, 2, 3}) == null,
                "non-ELF returns null");
    }

    private static byte[] makeElf64(long pAlign) {
        byte[] buf = new byte[128];
        buf[0] = 0x7f;
        buf[1] = 'E';
        buf[2] = 'L';
        buf[3] = 'F';
        buf[4] = 2; // 64-bit
        buf[5] = 1; // LE
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        bb.putLong(32, 64); // e_phoff
        bb.putShort(54, (short) 56); // e_phentsize
        bb.putShort(56, (short) 1); // e_phnum
        bb.putInt(64, 1); // PT_LOAD
        bb.putLong(64 + 48, pAlign);
        return buf;
    }

    private static void testRiskyPermissionCombos() {
        List<String> safe = CapabilityAndElfInspector.detectRiskyCombos(
                Arrays.asList("android.permission.INTERNET", "android.permission.CAMERA"));
        check(safe.isEmpty(), "safe perms produce no warnings");

        List<String> risky = CapabilityAndElfInspector.detectRiskyCombos(Arrays.asList(
                "android.permission.BIND_ACCESSIBILITY_SERVICE",
                "android.permission.READ_SMS",
                "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.REQUEST_INSTALL_PACKAGES"
        ));
        check(risky.contains("Accessibility + SMS"), "A11y+SMS detected");
        check(risky.contains("Accessibility + Notifications"), "A11y+Notif detected");
        check(risky.contains("Overlay + Sideload"), "Overlay+Sideload detected");
    }

    private static void testSplitDietCalculation() {
        CapabilityAndElfInspector.SplitDiet d = CapabilityAndElfInspector.computeSplitDiet(650_000_000L, 182_000_000L);
        check(d.savedBytes == 468_000_000L, "savedBytes exact");
        check(d.savedPercent == 72, "savedPercent 72%: " + d.savedPercent);
    }
}
