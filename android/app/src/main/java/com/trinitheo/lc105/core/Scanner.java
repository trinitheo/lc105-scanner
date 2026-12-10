package com.trinitheo.lc105.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Connect, live readings, fault codes, freeze frame. Read-only except clearCodes(). */
public class Scanner {
    /**
     * The setup that worked on this truck (Car Scanner log, 13 Nov 2026):
     * ISO 14230-4 KWP with 5-baud wake-up, 9600 baud, wake-up address 13,
     * header 81 13 F1 (to the engine ECU at 13, from the tool at F1).
     */
    public static final String[] TOYOTA_SETUP = {
        "ATL0", "ATH1", "ATS0", "ATM0", "ATAT1", "ATAL",
        "ATSP4", "ATIB96", "ATIIA13", "ATSH8113F1", "ATST96",
    };

    public interface Clock {
        double seconds();
    }

    public static final Clock SYSTEM_CLOCK = new Clock() {
        @Override
        public double seconds() {
            return System.nanoTime() / 1e9;
        }
    };

    public static class NotConnectedException extends Elm.ElmException {
        public NotConnectedException(String msg) {
            super(msg);
        }
    }

    public static class EngineRunningException extends Elm.ElmException {
        public EngineRunningException(String msg) {
            super(msg);
        }
    }

    public static final class ConnectInfo {
        public String adapter;
        public Double volts;
        public Set<Integer> supported = new HashSet<Integer>();
    }

    public static final class Codes {
        public Boolean checkEngineLight;
        public Integer countReportedByEcu;
        public List<String> codes = new ArrayList<String>();
        public String method;
    }

    public static final class FreezeFrame {
        public String setBy;
        public Map<String, Double> values = new LinkedHashMap<String, Double>();
    }

    private final Elm elm;
    private boolean oneReply = true; // "010C1": the adapter stops after one reply, which is faster
    public Set<Integer> supported = new HashSet<Integer>();
    public String adapter = "";
    public Clock clock = SYSTEM_CLOCK;

    public Scanner(Elm elm) {
        this.elm = elm;
    }

    public Elm elm() {
        return elm;
    }

    // ---- connection ----
    public ConnectInfo connect() throws IOException {
        adapter = elm.reset();
        for (String cmd : TOYOTA_SETUP) {
            List<String> r = elm.send(cmd);
            if (!r.isEmpty() && r.get(r.size() - 1).equals("?")) {
                throw new Elm.ElmException("The adapter did not accept " + cmd
                        + ". Is it a genuine ELM327-compatible adapter?");
            }
        }
        // The first request wakes the K-line, which takes 2-3 seconds.
        byte[] mask = find(request("0100", 12000), 0x41, 0x00);
        if (mask == null || mask.length < 6) {
            throw new NotConnectedException("No answer from the engine computer. Is the ignition ON?");
        }
        supported = Pids.supportedFromMask(mask, 2);
        ConnectInfo info = new ConnectInfo();
        info.adapter = adapter;
        info.volts = elm.voltage();
        info.supported = supported;
        return info;
    }

    // ---- plumbing ----
    private List<Kwp.Frame> request(String cmd, long timeoutMs) throws IOException {
        List<String> lines = elm.send(cmd, timeoutMs);
        for (String l : lines) {
            String u = l.toUpperCase();
            if (u.startsWith("NO DATA") || u.startsWith("UNABLE TO CONNECT") || u.startsWith("?")) {
                return Collections.emptyList();
            }
        }
        return Kwp.parse(lines);
    }

    private List<Kwp.Frame> request(String cmd) throws IOException {
        return request(cmd, 4000);
    }

    static byte[] find(List<Kwp.Frame> frames, int service, int pid) {
        for (Kwp.Frame f : frames) {
            if (f.length() > 0 && f.u(0) == service && (pid < 0 || (f.length() > 1 && f.u(1) == pid))) {
                return f.data;
            }
        }
        return null;
    }

    private boolean has(int pid) {
        return supported.isEmpty() || supported.contains(pid);
    }

    // ---- live data ----
    private byte[] readPidData(int pid) throws IOException {
        String cmd = String.format("01%02X", pid) + (oneReply ? "1" : "");
        List<String> lines = elm.send(cmd);
        if (!lines.isEmpty() && lines.get(lines.size() - 1).equals("?") && oneReply) {
            oneReply = false; // older adapter: no one-reply shortcut
            return readPidData(pid);
        }
        for (String l : lines) {
            if (l.toUpperCase().startsWith("NO DATA")) {
                return null;
            }
        }
        return find(Kwp.parse(lines), 0x41, pid);
    }

    public Double readPid(int pid) throws IOException {
        byte[] d = readPidData(pid);
        return d == null ? null : Pids.decode(pid, d, 2);
    }

    /** PID 01: {light on (0/1), stored code count}, or null. This ECU sends only the first byte. */
    public int[] readStatus() throws IOException {
        byte[] d = readPidData(0x01);
        if (d == null || d.length < 3) {
            return null;
        }
        int a = d[2] & 0xFF;
        return new int[]{(a & 0x80) != 0 ? 1 : 0, a & 0x7F};
    }

    public Map<String, Double> readMany(int[] pids) throws IOException {
        Map<String, Double> out = new LinkedHashMap<String, Double>();
        for (int pid : pids) {
            if (has(pid)) {
                out.put(Pids.key(pid), readPid(pid));
            }
        }
        return out;
    }

    /** Every supported reading once, plus battery voltage and the fuel estimate. */
    public Map<String, Double> snapshot() throws IOException {
        Map<String, Double> s = readMany(Pids.ALL);
        s.put("volts", elm.voltage());
        s.put("fuel_lph_est", Pids.fuelRateLph(s.get("rpm"), s.get("map_kpa"), s.get("iat_c"), s.get("throttle_pct")));
        return s;
    }

    // ---- fault codes ----

    /**
     * Stored fault codes. This ECU gives NO DATA to the standard request (03). It answers the
     * KWP2000 request 13 FF 00 with 53 then up to three codes per frame, padded with 00 00.
     */
    public Codes readCodes() throws IOException {
        Codes c = new Codes();
        int[] status = has(0x01) ? readStatus() : null;
        if (status != null) {
            c.checkEngineLight = status[0] == 1;
            c.countReportedByEcu = status[1];
        }
        c.method = "KWP 13FF00";
        byte[] raw = collect(request("13FF00", 6000), 0x53);
        if (raw.length == 0) {
            raw = collect(request("03", 6000), 0x43);
            if (raw.length > 0) {
                c.method = "OBD mode 03";
            }
        }
        c.codes = Dtc.decodeList(raw, 0);
        return c;
    }

    private static byte[] collect(List<Kwp.Frame> frames, int service) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (Kwp.Frame f : frames) {
            if (f.length() > 0 && f.u(0) == service) {
                out.write(f.data, 1, f.length() - 1);
            }
        }
        return out.toByteArray();
    }

    /** The snapshot the ECU saved when a code was set (mode 02, frame 0), or null. */
    public FreezeFrame readFreezeFrame() throws IOException {
        byte[] trig = find(request("020200"), 0x42, 0x02);
        if (trig == null || trig.length < 5) {
            return null;
        }
        String code = Dtc.decode(trig[3] & 0xFF, trig[4] & 0xFF);
        if (code == null) {
            return null;
        }
        FreezeFrame ff = new FreezeFrame();
        ff.setBy = code;
        byte[] m = find(request("020000"), 0x42, 0x00);
        List<Integer> frozen = new ArrayList<Integer>();
        if (m != null && m.length >= 7) {
            frozen.addAll(Pids.supportedFromMask(m, 3));
        } else {
            for (int p : Pids.ALL) {
                frozen.add(p);
            }
        }
        Collections.sort(frozen);
        for (int pid : frozen) {
            if (Pids.key(pid).startsWith("pid_")) {
                continue;
            }
            byte[] d = find(request(String.format("02%02X00", pid)), 0x42, pid);
            if (d != null) {
                Double v = Pids.decode(pid, d, 3);
                if (v != null || pid == 0x06 || pid == 0x07) {
                    ff.values.put(Pids.key(pid), v);
                }
            }
        }
        return ff;
    }

    /** Part numbers, calibration ID and VIN, if the engine computer gives them (read-only). */
    public List<Ident.Item> readEcuInfo() throws IOException {
        List<Ident.Item> items = new ArrayList<Ident.Item>();
        byte[] m = find(request("0900"), 0x49, 0x00);
        if (m != null) {
            int off = m.length >= 7 ? 3 : 2;
            Set<Integer> sup = m.length >= off + 4 ? Pids.supportedFromMask(m, off) : new HashSet<Integer>();
            for (int i = 0; i < Ident.MODE09.length; i++) {
                int pid = Ident.MODE09[i];
                if (!sup.isEmpty() && !sup.contains(pid)) {
                    continue;
                }
                List<byte[]> datas = new ArrayList<byte[]>();
                for (Kwp.Frame f : request(String.format("09%02X", pid), 5000)) {
                    if (f.length() >= 2 && f.u(0) == 0x49 && f.u(1) == pid) {
                        datas.add(f.data);
                    }
                }
                String v = Ident.assembleMode09(datas, pid == 0x06);
                if (v != null) {
                    items.add(new Ident.Item(Ident.MODE09_LABELS[i], v, String.format("OBD 09%02X", pid)));
                }
            }
        }
        for (int i = 0; i < Ident.KWP_1A.length; i++) {
            int opt = Ident.KWP_1A[i];
            List<Kwp.Frame> frames = request(String.format("1A%02X", opt));
            byte[] pos = find(frames, 0x5A, opt);
            if (pos != null && pos.length > 2) {
                items.add(new Ident.Item(Ident.KWP_1A_LABELS[i], Ident.textOrHex(pos, 2), String.format("KWP 1A%02X", opt)));
                continue;
            }
            byte[] neg = find(frames, 0x7F, 0x1A);
            if (neg != null && neg.length >= 3 && (neg[2] & 0xFF) == 0x11) {
                break; // no service 1A at all
            }
        }
        return items;
    }

    /**
     * Erase stored codes and the freeze frame. Engine OFF, ignition ON, and only when the owner
     * says so. Refuses if the engine is turning.
     */
    public boolean clearCodes() throws IOException {
        Double rpm = has(0x0C) ? readPid(0x0C) : null;
        if (rpm != null && rpm > 0) {
            throw new EngineRunningException("The engine is running (" + Math.round(rpm)
                    + " rpm). Switch it off, leave the ignition ON, then clear.");
        }
        if (find(request("14FF00", 6000), 0x54, -1) != null) {
            return true;
        }
        return find(request("04", 6000), 0x44, -1) != null;
    }
}
