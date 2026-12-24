package com.custom.fastinstaller;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;

/**
 * Minimal zero-dependency QR Code generator (Byte mode, ECC level L, versions 1-4).
 * Easily encodes Wi-Fi receiver URLs up to 78 UTF-8 bytes without pulling in ZXing.
 */
public final class QrCode {
    private static final int[] TOTAL_CODEWORDS = {0, 26, 44, 70, 100};
    private static final int[] DATA_CODEWORDS  = {0, 19, 34, 55, 80};
    private static final int[] ECC_CODEWORDS   = {0,  7, 10, 15, 20};
    private static final int[][] ALIGN_POS = {
            {},
            {},
            {6, 18},
            {6, 22},
            {6, 26}
    };

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if (x >= 256) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }

    private QrCode() {}

    public static Bitmap renderBitmap(String text, int targetPx) {
        boolean[][] m = encode(text);
        int size = m.length;
        int quiet = 4;
        int total = size + quiet * 2;
        int scale = Math.max(2, targetPx / total);
        int dim = total * scale;
        int[] pixels = new int[dim * dim];
        for (int i = 0; i < pixels.length; i++) pixels[i] = Color.WHITE;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (m[y][x]) {
                    int px0 = (x + quiet) * scale;
                    int py0 = (y + quiet) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOff = (py0 + dy) * dim + px0;
                        for (int dx = 0; dx < scale; dx++) {
                            pixels[rowOff + dx] = Color.BLACK;
                        }
                    }
                }
            }
        }
        Bitmap bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, dim, 0, 0, dim, dim);
        return bmp;
    }

    public static boolean[][] encode(String text) {
        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        int ver = 0;
        for (int v = 1; v <= 4; v++) {
            // Byte mode: 4 bits mode + 8 bits length + 8*N data + up to 4 terminator bits
            if (raw.length + 2 <= DATA_CODEWORDS[v]) {
                ver = v;
                break;
            }
        }
        if (ver == 0) {
            throw new IllegalArgumentException("QR text too long: " + raw.length);
        }

        int dataCap = DATA_CODEWORDS[ver];
        int eccLen = ECC_CODEWORDS[ver];
        byte[] data = new byte[dataCap];
        int bitPos = 0;
        bitPos = appendBits(data, bitPos, 0b0100, 4); // Byte mode
        bitPos = appendBits(data, bitPos, raw.length, 8);
        for (byte b : raw) bitPos = appendBits(data, bitPos, b & 0xFF, 8);
        int maxBits = dataCap * 8;
        int term = Math.min(4, maxBits - bitPos);
        bitPos = appendBits(data, bitPos, 0, term);
        while (bitPos % 8 != 0) bitPos = appendBits(data, bitPos, 0, 1);
        int idx = bitPos / 8;
        int padToggle = 0;
        while (idx < dataCap) {
            data[idx++] = (byte) (padToggle == 0 ? 0xEC : 0x11);
            padToggle ^= 1;
        }

        byte[] ecc = computeEcc(data, eccLen);
        byte[] all = new byte[TOTAL_CODEWORDS[ver]];
        System.arraycopy(data, 0, all, 0, data.length);
        System.arraycopy(ecc, 0, all, data.length, ecc.length);

        int size = 17 + 4 * ver;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunc = new boolean[size][size];

        drawFinder(modules, isFunc, 0, 0);
        drawFinder(modules, isFunc, size - 7, 0);
        drawFinder(modules, isFunc, 0, size - 7);
        for (int i = 0; i < size; i++) {
            setFunc(modules, isFunc, 6, i, (i % 2) == 0);
            setFunc(modules, isFunc, i, 6, (i % 2) == 0);
        }
        int[] ap = ALIGN_POS[ver];
        for (int ax : ap) {
            for (int ay : ap) {
                if ((ax == 6 && ay == 6) || (ax == 6 && ay == size - 7) || (ax == size - 7 && ay == 6)) continue;
                drawAlignment(modules, isFunc, ax, ay);
            }
        }
        // Dark module
        setFunc(modules, isFunc, 8, size - 8, true);

        // Reserve format info areas
        for (int i = 0; i <= 8; i++) {
            if (!isFunc[8][i]) isFunc[8][i] = true;
            if (!isFunc[i][8]) isFunc[i][8] = true;
        }
        for (int i = size - 8; i < size; i++) {
            isFunc[8][i] = true;
            isFunc[i][8] = true;
        }

        // Place data bits in zig-zag columns
        int bitIdx = 0;
        int totalBits = all.length * 8;
        int dir = -1;
        for (int x = size - 1; x >= 1; x -= 2) {
            if (x == 6) x--;
            for (int step = 0; step < size; step++) {
                int y = (dir == -1) ? (size - 1 - step) : step;
                for (int dx = 0; dx < 2; dx++) {
                    int col = x - dx;
                    if (!isFunc[y][col]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            int byteVal = all[bitIdx / 8] & 0xFF;
                            dark = ((byteVal >>> (7 - (bitIdx % 8))) & 1) == 1;
                            bitIdx++;
                        }
                        // Mask pattern 0: (row + col) % 2 == 0
                        if (((y + col) & 1) == 0) dark = !dark;
                        modules[y][col] = dark;
                    }
                }
            }
            dir = -dir;
        }

        // Format info for ECC level L (01) + Mask 0 (000) => 0x77C4 (bit 14 = MSB, bit 0 = LSB)
        int fmtBits = computeFormatBits(0b01000);
        // Copy 1: top-left finder
        for (int i = 0; i <= 5; i++) modules[8][i] = bit(fmtBits, 14 - i);
        modules[8][7] = bit(fmtBits, 8);
        modules[8][8] = bit(fmtBits, 7);
        modules[7][8] = bit(fmtBits, 6);
        for (int i = 0; i <= 5; i++) modules[5 - i][8] = bit(fmtBits, 5 - i);
        // Copy 2: bottom-left vertical + top-right horizontal
        for (int i = 0; i < 7; i++) modules[size - 1 - i][8] = bit(fmtBits, 14 - i);
        for (int i = 0; i < 8; i++) modules[8][size - 8 + i] = bit(fmtBits, 7 - i);
        modules[size - 8][8] = true;

        return modules;
    }

    private static boolean bit(int v, int pos) {
        return ((v >>> pos) & 1) == 1;
    }

    private static int computeFormatBits(int data5) {
        int d = data5 << 10;
        int g = 0x537;
        for (int i = 4; i >= 0; i--) {
            if (((d >>> (i + 10)) & 1) != 0) d ^= (g << i);
        }
        return ((data5 << 10) | d) ^ 0x5412;
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int x0, int y0) {
        int size = m.length;
        for (int dy = -1; dy <= 7; dy++) {
            for (int dx = -1; dx <= 7; dx++) {
                int x = x0 + dx, y = y0 + dy;
                if (x < 0 || y < 0 || x >= size || y >= size) continue;
                boolean dark = dx >= 0 && dx <= 6 && dy >= 0 && dy <= 6 &&
                        (dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4));
                setFunc(m, f, x, y, dark);
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] f, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int adx = Math.abs(dx), ady = Math.abs(dy);
                boolean dark = (adx == 2 || ady == 2 || (adx == 0 && ady == 0));
                setFunc(m, f, cx + dx, cy + dy, dark);
            }
        }
    }

    private static void setFunc(boolean[][] m, boolean[][] f, int x, int y, boolean dark) {
        m[y][x] = dark;
        f[y][x] = true;
    }

    private static int appendBits(byte[] buf, int bitPos, int val, int count) {
        for (int i = count - 1; i >= 0; i--) {
            int b = (val >>> i) & 1;
            if (b == 1) buf[bitPos / 8] |= (byte) (1 << (7 - (bitPos % 8)));
            bitPos++;
        }
        return bitPos;
    }

    private static byte[] computeEcc(byte[] data, int eccLen) {
        int[] gen = new int[eccLen + 1];
        gen[0] = 1;
        int deg = 1;
        for (int i = 0; i < eccLen; i++) {
            int root = EXP[i];
            int[] next = new int[deg + 1];
            for (int j = 0; j < deg; j++) {
                next[j] ^= gen[j];
                next[j + 1] ^= gfMul(gen[j], root);
            }
            System.arraycopy(next, 0, gen, 0, deg + 1);
            deg++;
        }
        int[] rem = new int[eccLen];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, eccLen - 1);
            rem[eccLen - 1] = 0;
            if (factor != 0) {
                for (int i = 0; i < eccLen; i++) {
                    rem[i] ^= gfMul(gen[i + 1], factor);
                }
            }
        }
        byte[] out = new byte[eccLen];
        for (int i = 0; i < eccLen; i++) out[i] = (byte) rem[i];
        return out;
    }

    private static int gfMul(int a, int b) {
        if (a == 0 || b == 0) return 0;
        return EXP[LOG[a] + LOG[b]];
    }
}
