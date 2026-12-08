package com.trinitheo.lc105.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Who is the engine computer? Part numbers, calibration ID and VIN, if it says (read-only).
 * OBD mode 09 answers in numbered pieces: 49 type n + 4 bytes. KWP service 1A answers
 * 5A option + data, or 7F 1A reason (11 = no service 1A at all). Same as lc105/ident.py.
 */
public final class Ident {
    private Ident() {}

    public static final int[] MODE09 = {0x02, 0x04, 0x06};
    public static final String[] MODE09_LABELS = {"VIN", "Calibration ID", "Calibration check number"};

    public static final int[] KWP_1A = {0x87, 0x8A, 0x90, 0x91, 0x92, 0x94, 0x97};
    public static final String[] KWP_1A_LABELS = {
        "Toyota part number", "Supplier", "VIN (KWP)", "ECU hardware number",
        "Supplier hardware number", "Supplier software number", "System name",
    };

    public static final String NO_IDENTITY_NOTE = "The engine computer didn't answer the identification requests. "
            + "That's common on 1999 Toyotas: read the part number (89661-60…) off the label on the ECU itself.";

    public static final class Item {
        public final String label, value, source;

        Item(String label, String value, String source) {
            this.label = label;
            this.value = value;
            this.source = source;
        }
    }

    /** ASCII if it looks like text (padding stripped), otherwise spaced hex. */
    public static String textOrHex(byte[] b, int off) {
        int s = off, e = b.length;
        while (s < e && pad(b[s])) {
            s++;
        }
        while (e > s && pad(b[e - 1])) {
            e--;
        }
        boolean text = e > s;
        for (int i = s; i < e; i++) {
            int c = b[i] & 0xFF;
            if (c < 32 || c >= 127) {
                text = false;
                break;
            }
        }
        if (text) {
            StringBuilder sb = new StringBuilder();
            for (int i = s; i < e; i++) {
                sb.append((char) (b[i] & 0xFF));
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = off; i < b.length; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    private static boolean pad(byte x) {
        int c = x & 0xFF;
        return c == 0x00 || c == 0xFF || c == 0x20;
    }

    /** Join the numbered pieces of a mode 09 answer. */
    public static String assembleMode09(List<byte[]> datas, boolean hex) {
        List<byte[]> parts = new ArrayList<byte[]>();
        for (byte[] d : datas) {
            if (d.length >= 4) {
                parts.add(d);
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        Collections.sort(parts, new Comparator<byte[]>() {
            @Override
            public int compare(byte[] a, byte[] b) {
                return (a[2] & 0xFF) - (b[2] & 0xFF);
            }
        });
        java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
        for (byte[] d : parts) {
            raw.write(d, 3, d.length - 3);
        }
        byte[] r = raw.toByteArray();
        if (hex) {
            return Kwp.toHex(r);
        }
        String t = textOrHex(r, 0);
        return t.isEmpty() ? null : t;
    }

    static byte[] range(byte[] d, int from) {
        return Arrays.copyOfRange(d, from, d.length);
    }
}
