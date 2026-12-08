package com.trinitheo.lc105.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns ELM327 text replies into frames.
 *
 * With headers on the truck answers one frame per line, e.g. "83F113410B3003":
 * 83 = 0x80 + data length, F1 = to the tool, 13 = from the engine ECU,
 * 41 0B 30 = data, 03 = checksum (low byte of the sum of everything before it).
 * With headers off the line is just the data ("410B30").
 */
public final class Kwp {
    private Kwp() {}

    public static final int ENGINE_ECU = 0x13;

    public static final class Frame {
        public final byte[] data;        // service byte first
        public final int source;         // -1 when headers are off
        public final Boolean checksumOk; // null when not shown

        Frame(byte[] data, int source, Boolean checksumOk) {
            this.data = data;
            this.source = source;
            this.checksumOk = checksumOk;
        }

        public int u(int i) {
            return data[i] & 0xFF;
        }

        public int length() {
            return data.length;
        }
    }

    public static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    public static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02X", x & 0xFF));
        }
        return sb.toString();
    }

    public static Frame parseLine(String line) {
        String s = line.trim().replace(" ", "");
        if (s.isEmpty() || s.length() % 2 != 0) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.digit(s.charAt(i), 16) < 0) {
                return null;
            }
        }
        byte[] b = hex(s);
        int fmt = b[0] & 0xFF;
        if (fmt == 0x80 && b.length >= 5 && b.length == 4 + (b[3] & 0xFF) + 1) {
            // long frame: the length is in its own byte after the addresses
            int sum = 0;
            for (int i = 0; i < b.length - 1; i++) {
                sum += b[i] & 0xFF;
            }
            return new Frame(Arrays.copyOfRange(b, 4, b.length - 1), b[2] & 0xFF, (sum & 0xFF) == (b[b.length - 1] & 0xFF));
        }
        if ((fmt & 0xC0) == 0x80 && b.length >= 4) {
            int n = fmt & 0x3F;
            if (n > 0 && b.length == 3 + n + 1) {
                int sum = 0;
                for (int i = 0; i < b.length - 1; i++) {
                    sum += b[i] & 0xFF;
                }
                boolean ok = (sum & 0xFF) == (b[b.length - 1] & 0xFF);
                return new Frame(Arrays.copyOfRange(b, 3, 3 + n), b[2] & 0xFF, ok);
            }
            if (n > 0 && b.length == 3 + n) {
                return new Frame(Arrays.copyOfRange(b, 3, b.length), b[2] & 0xFF, null);
            }
        }
        return new Frame(b, -1, null);
    }

    /** Frames from the engine ECU (or with no header) whose checksum isn't wrong. */
    public static List<Frame> parse(List<String> lines) {
        List<Frame> out = new ArrayList<Frame>();
        for (String l : lines) {
            Frame f = parseLine(l);
            if (f != null && (f.source == -1 || f.source == ENGINE_ECU) && !Boolean.FALSE.equals(f.checksumOk)) {
                out.add(f);
            }
        }
        return out;
    }

    /** Build a frame the way the truck sends it (demo truck and tests). */
    public static String buildFrame(byte[] data) {
        byte[] b = new byte[data.length + 4];
        b[0] = (byte) (0x80 | data.length);
        b[1] = (byte) 0xF1;
        b[2] = (byte) ENGINE_ECU;
        System.arraycopy(data, 0, b, 3, data.length);
        int sum = 0;
        for (int i = 0; i < b.length - 1; i++) {
            sum += b[i] & 0xFF;
        }
        b[b.length - 1] = (byte) sum;
        return toHex(b);
    }
}
