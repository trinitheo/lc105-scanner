package com.trinitheo.lc105.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fault codes: the two-byte form and what each means on the 1FZ-FE.
 * Meanings from Toyota repair manual supplement RM619E, DTC chart DI-16/17.
 */
public final class Dtc {
    private Dtc() {}

    public static final class Info {
        public final String code, meaning, check, page, blink;
        public final boolean known;

        Info(String code, String blink, String meaning, String check, String page, boolean known) {
            this.code = code;
            this.blink = blink;
            this.meaning = meaning;
            this.check = check;
            this.page = page;
            this.known = known;
        }
    }

    private static final Map<String, String[]> FZ1 = new HashMap<String, String[]>();

    private static void put(String code, String blink, String meaning, String check, String page) {
        FZ1.put(code, new String[]{blink, meaning, check, page});
    }

    static {
        put("P0105", "31", "Vacuum (MAP) sensor circuit", "Vacuum sensor, its wiring, engine ECU", "DI-23");
        put("P0110", "24", "Intake air temperature circuit",
                "IAT sensor in the air cleaner lid, its plug, wires Y-B (THA) and BR-W (E2), engine ECU", "DI-28");
        put("P0115", "22", "Coolant temperature circuit", "Water temp. sensor, its wiring, engine ECU", "DI-35");
        put("P0120", "41", "Throttle position sensor circuit", "Throttle position sensor, its wiring, engine ECU", "DI-41");
        put("P0325", "52", "Knock sensor 1 circuit", "Knock sensor 1 (looseness), its wiring, engine ECU", "DI-47");
        put("P0330", "55", "Knock sensor 2 circuit", "Knock sensor 2 (looseness), its wiring, engine ECU", "DI-47");
        put("P0335", "12, 13", "Crankshaft position sensor circuit", "Crank sensor, its wiring, starter, engine ECU", "DI-50");
        put("P0340", "12", "Camshaft position sensor circuit", "Cam sensor, its wiring, starter, engine ECU", "DI-53");
        put("P0500", "42", "Vehicle speed sensor circuit",
                "Speed signal from the cluster (C16 pin 19) to the engine ECU (E14 pin 9, SPD, violet wire); meter; ECU", "DI-56");
        put("P0505", "33", "Idle control system", "ISC valve, its wiring, engine ECU", "DI-59");
        put("P1200", "78", "Fuel pump relay / ECU circuit", "Fuel pump relay, its wiring, engine ECU", "DI-65");
        put("P1300", "14", "Igniter circuit No.1", "IGF or IGT1 wiring, ignition coil No.1 (with igniter), engine ECU", "DI-68");
        put("P1310", "15", "Igniter circuit No.2", "IGF or IGT2 wiring, ignition coil No.2 (with igniter), engine ECU", "DI-68");
        put("P1320", "14", "Igniter circuit No.3", "IGF or IGT3 wiring, ignition coil No.3 (with igniter), engine ECU", "DI-68");
        put("P1335", "13", "Crankshaft position sensor (during idling)", "Crank sensor, its wiring, starter, engine ECU", "DI-74");
    }

    /** Two bytes to a code like "P0110"; 00 00 is padding and returns null. */
    public static String decode(int hi, int lo) {
        if (hi == 0 && lo == 0) {
            return null;
        }
        return String.format("%c%d%X%02X", "PCBU".charAt(hi >> 6), (hi >> 4) & 0x3, hi & 0xF, lo);
    }

    public static List<String> decodeList(byte[] data, int off) {
        List<String> out = new ArrayList<String>();
        for (int i = off; i + 1 < data.length; i += 2) {
            String c = decode(data[i] & 0xFF, data[i + 1] & 0xFF);
            if (c != null && !out.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    public static byte[] encode(String code) {
        int hi = ("PCBU".indexOf(code.charAt(0)) << 6) | ((code.charAt(1) - '0') << 4)
                | Character.digit(code.charAt(2), 16);
        return new byte[]{(byte) hi, (byte) Integer.parseInt(code.substring(3, 5), 16)};
    }

    public static Info describe(String code) {
        String[] d = FZ1.get(code);
        if (d != null) {
            return new Info(code, d[0], d[1], d[2], d[3], true);
        }
        return new Info(code, "", "Not in the 1FZ-FE chart; look up the generic meaning", "", "", false);
    }
}
