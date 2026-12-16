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
        public final String code, meaning, check, page, blink, note, url;
        public final boolean known;

        Info(String code, String blink, String meaning, String check, String page, boolean known) {
            this.code = code;
            this.blink = blink;
            this.meaning = meaning;
            this.check = check;
            this.page = page;
            this.known = known;
            String n = NOTES.get(code);
            this.note = n == null ? "" : n;
            this.url = manualUrl(page);
        }
    }

    private static final Map<String, String[]> FZ1 = new HashMap<String, String[]>();

    /** What each manual page says, in short (same text as MANUAL_NOTES in lc105/dtc.py). */
    private static final Map<String, String> NOTES = new HashMap<String, String>();

    /** Each RM619E page is a PDF on the lc100e.github.io manual site; DI-28 -> m_di_0028.pdf. */
    public static final String MANUAL_BASE = "https://lc100e.github.io/pdf/rm/rm619e/";

    /** "DI-28" to the direct link to that manual page; empty for an empty page. */
    public static String manualUrl(String page) {
        if (page == null || page.isEmpty()) {
            return "";
        }
        int dash = page.indexOf('-');
        return MANUAL_BASE + "m_" + page.substring(0, dash).toLowerCase(java.util.Locale.ROOT) + "_"
                + String.format(java.util.Locale.ROOT, "%04d", Integer.parseInt(page.substring(dash + 1))) + ".pdf";
    }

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

        NOTES.put("P0105", "Set when the vacuum sensor circuit is open or shorted for 0.5 s or more. Ignition ON, engine off: VC-E2 at the ECU 4.5-5.5 V; PIM-E2 3.3-3.9 V.");
        NOTES.put("P0110", "Set on an open or short for 0.5 s or more; the ECU then assumes 20 °C. Live IAT of -40 °C means open, 140 °C or more means short. Sensor 2-3 kΩ at 20 °C, 0.2-0.4 kΩ at 80 °C. THA-E2 at the ECU 0.5-3.4 V at 20 °C, 0.2-1.0 V at 60 °C.");
        NOTES.put("P0115", "Set on an open or short in the coolant sensor circuit; the ECU then assumes 80 °C. Sensor 2-3 kΩ cool (20 °C), 0.2-0.4 kΩ hot (80 °C). THW-E2 0.5-3.4 V cool, 0.2-1.0 V hot.");
        NOTES.put("P0120", "Set when the throttle sensor circuit is open or shorted for 0.5 s or more. Ignition ON: VC 4.5-5.5 V; VTA-E2 0.3-1.0 V throttle closed, 2.7-5.2 V wide open.");
        NOTES.put("P0325", "Front knock sensor: set when there is no knock signal between 1,800 and 5,200 rpm. KNK1 at the ECU to body ground should read 1 MΩ or more (no short).");
        NOTES.put("P0330", "Rear knock sensor: set when there is no knock signal between 1,800 and 5,200 rpm. KNK2 at the ECU to body ground should read 1 MΩ or more (no short).");
        NOTES.put("P0335", "Set when there is no crank sensor signal while cranking, or at 600 rpm or more. Check the sensor's resistance (page IG-1), then the wiring to the ECU.");
        NOTES.put("P0340", "Set when there is no cam sensor signal while cranking, or at 600 rpm or more. Check the sensor's resistance (page IG-1); the wiring diagram is on DI-50.");
        NOTES.put("P0500", "Set when the ECU gets no speed signal while the truck is driven out of neutral. Ignition ON: SPD at the ECU (E14 pin 9) to body ground 9-14 V.");
        NOTES.put("P0505", "Open or short in the idle control (ISC) valve circuit. Ignition ON: RSD at the ECU and ISC valve terminal 2 to body ground 9-14 V each.");
        NOTES.put("P1200", "Open or short in the fuel pump relay circuit. FPR1 at the ECU to body ground 9-14 V.");
        NOTES.put("P1300", "Ignition signals between the ECU and coil No.1 (cylinders 1 and 6). Coils unplugged, ignition ON: IGF1 4.5-5.5 V; IGT1 between 0.1 and 4.5 V; coil terminal 1 9-14 V.");
        NOTES.put("P1310", "Ignition signals between the ECU and coil No.2 (cylinders 2 and 5). Coils unplugged, ignition ON: IGF1 4.5-5.5 V; IGT2 between 0.1 and 4.5 V; coil terminal 1 9-14 V.");
        NOTES.put("P1320", "Ignition signals between the ECU and coil No.3 (cylinders 3 and 4). Coils unplugged, ignition ON: IGF1 4.5-5.5 V; IGT3 between 0.1 and 4.5 V; coil terminal 1 9-14 V.");
        NOTES.put("P1335", "Set when there is no crank sensor signal at 1,000 rpm or more. Checks and wiring are the same as P0335 (DI-50).");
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
