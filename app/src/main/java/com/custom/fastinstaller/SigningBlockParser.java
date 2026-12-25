package com.custom.fastinstaller;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pure-JVM APK Signing Block parser (v2/v3/v3.1, Source Stamp, Play Frosting).
 * Reads only the ZIP EOCD and Signing Block region with strict bounds checks.
 */
final class SigningBlockParser {
    static final int ID_SIG_V2 = 0x7109871a;
    static final int ID_SIG_V3 = 0xf05368c0;
    static final int ID_SIG_V31 = 0x1b93ad61;
    static final int ID_SOURCE_STAMP_V2 = 0x6dff800d;
    static final int ID_PLAY_FROSTING = 0x2146444e;
    static final int ID_V3_ROTATION_ATTR = 0x3ba06f8c;

    private static final int EOCD_SIG = 0x06054b50;
    private static final int EOCD_MIN_LEN = 22;
    private static final int MAX_EOCD_SEARCH = 65535 + EOCD_MIN_LEN;
    private static final int MAX_BLOCK_BYTES = 16 * 1024 * 1024;
    private static final byte[] APK_SIG_BLOCK_MAGIC =
            "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII);

    static final class Info {
        static final Info EMPTY = new Info(false, false, false, false, false, false, false);

        final boolean hasBlock;
        final boolean v2;
        final boolean v3;
        final boolean v31;
        final boolean sourceStampV2;
        final boolean playFrosting;
        final boolean hasRotationLineage;

        Info(boolean hasBlock, boolean v2, boolean v3, boolean v31,
             boolean sourceStampV2, boolean playFrosting, boolean hasRotationLineage) {
            this.hasBlock = hasBlock;
            this.v2 = v2;
            this.v3 = v3;
            this.v31 = v31;
            this.sourceStampV2 = sourceStampV2;
            this.playFrosting = playFrosting;
            this.hasRotationLineage = hasRotationLineage;
        }

        String schemesLabel() {
            List<String> parts = new ArrayList<>();
            if (v2) parts.add("v2");
            if (v3) parts.add("v3");
            if (v31) parts.add("v3.1");
            if (parts.isEmpty()) return hasBlock ? "unknown" : "v1/none";
            return String.join("/", parts);
        }
    }

    private SigningBlockParser() {}

    static Info inspect(File apkFile) {
        if (apkFile == null || !apkFile.isFile()) return Info.EMPTY;
        try (RandomAccessFile raf = new RandomAccessFile(apkFile, "r")) {
            long fileLen = raf.length();
            if (fileLen < EOCD_MIN_LEN + 32) return Info.EMPTY;
            long cdOffset = findCentralDirectoryOffset(raf, fileLen);
            if (cdOffset < 32 || cdOffset > fileLen) return Info.EMPTY;
            return parseBlockBefore(raf, cdOffset);
        } catch (IOException ignored) {
            return Info.EMPTY;
        }
    }

    private static long findCentralDirectoryOffset(RandomAccessFile raf, long fileLen) throws IOException {
        int searchLen = (int) Math.min(fileLen, MAX_EOCD_SEARCH);
        long start = fileLen - searchLen;
        byte[] buf = new byte[searchLen];
        raf.seek(start);
        raf.readFully(buf);
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = searchLen - EOCD_MIN_LEN; i >= 0; i--) {
            if (bb.getInt(i) == EOCD_SIG) {
                int commentLen = bb.getShort(i + 20) & 0xFFFF;
                if (i + EOCD_MIN_LEN + commentLen == searchLen) {
                    return bb.getInt(i + 16) & 0xFFFFFFFFL;
                }
            }
        }
        return -1L;
    }

    private static Info parseBlockBefore(RandomAccessFile raf, long cdOffset) throws IOException {
        byte[] footer = new byte[24];
        raf.seek(cdOffset - 24);
        raf.readFully(footer);
        if (!Arrays.equals(Arrays.copyOfRange(footer, 8, 24), APK_SIG_BLOCK_MAGIC)) {
            return Info.EMPTY;
        }
        long footerSize = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        if (footerSize < 24 || footerSize > MAX_BLOCK_BYTES) return Info.EMPTY;
        long totalSize = footerSize + 8;
        long blockStart = cdOffset - totalSize;
        if (blockStart < 0) return Info.EMPTY;

        byte[] block = new byte[(int) totalSize];
        raf.seek(blockStart);
        raf.readFully(block);
        ByteBuffer bb = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN);
        long headerSize = bb.getLong(0);
        if (headerSize != footerSize) return Info.EMPTY;

        int pos = 8;
        int pairsEnd = block.length - 24;
        boolean v2 = false;
        boolean v3 = false;
        boolean v31 = false;
        boolean sourceStamp = false;
        boolean frosting = false;
        boolean rotation = false;

        while (pos + 12 <= pairsEnd) {
            long pairLen = bb.getLong(pos);
            if (pairLen < 4 || pairLen > pairsEnd - pos - 8) break;
            int id = bb.getInt(pos + 8);
            int valStart = pos + 12;
            int valLen = (int) (pairLen - 4);
            switch (id) {
                case ID_SIG_V2:
                    v2 = true;
                    break;
                case ID_SIG_V3:
                    v3 = true;
                    rotation |= containsIntLE(block, valStart, valLen, ID_V3_ROTATION_ATTR);
                    break;
                case ID_SIG_V31:
                    v31 = true;
                    rotation |= containsIntLE(block, valStart, valLen, ID_V3_ROTATION_ATTR);
                    break;
                case ID_SOURCE_STAMP_V2:
                    sourceStamp = true;
                    break;
                case ID_PLAY_FROSTING:
                    frosting = true;
                    break;
                default:
                    break;
            }
            pos += 8 + (int) pairLen;
        }
        return new Info(true, v2, v3, v31, sourceStamp, frosting, rotation);
    }

    private static boolean containsIntLE(byte[] buf, int offset, int len, int needle) {
        if (len < 4) return false;
        byte b0 = (byte) (needle & 0xFF);
        byte b1 = (byte) ((needle >>> 8) & 0xFF);
        byte b2 = (byte) ((needle >>> 16) & 0xFF);
        byte b3 = (byte) ((needle >>> 24) & 0xFF);
        int end = offset + len - 4;
        for (int i = offset; i <= end; i++) {
            if (buf[i] == b0 && buf[i + 1] == b1 && buf[i + 2] == b2 && buf[i + 3] == b3) {
                return true;
            }
        }
        return false;
    }
}
