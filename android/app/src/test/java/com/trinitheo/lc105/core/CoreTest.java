package com.trinitheo.lc105.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/** Decoding checked against frames the truck actually sent (Car Scanner logs). */
public class CoreTest {

    @Test
    public void supportedPidMaskFromTheTruck() {
        Kwp.Frame f = Kwp.parseLine("86F11341009E3E800027");
        assertNotNull(f);
        assertEquals(Boolean.TRUE, f.checksumOk);
        assertEquals(0x13, f.source);
        Set<Integer> s = Pids.supportedFromMask(f.data, 2);
        for (int p : new int[]{0x01, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11}) {
            assertTrue(String.format("PID %02X", p), s.contains(p));
        }
        assertEquals(11, s.size());
    }

    @Test
    public void badChecksumIsDropped() {
        List<Kwp.Frame> ok = Kwp.parse(Arrays.asList("86F11341009E3E800027"));
        List<Kwp.Frame> bad = Kwp.parse(Arrays.asList("86F11341009E3E800028"));
        assertEquals(1, ok.size());
        assertEquals(0, bad.size());
    }

    @Test
    public void headersOffStillDecodes() {
        Kwp.Frame f = Kwp.parseLine("410C0BB8");
        assertEquals(-1, f.source);
        assertEquals(750.0, Pids.decode(0x0C, f.data, 2), 0.01);
    }

    @Test
    public void faultCodesFromTheTruck() {
        List<Kwp.Frame> frames = Kwp.parse(Arrays.asList(
                "87F1135301101300131025", "87F1135313200000000011"));
        assertEquals(2, frames.size());
        StringBuilder raw = new StringBuilder();
        for (Kwp.Frame f : frames) {
            raw.append(Kwp.toHex(Arrays.copyOfRange(f.data, 1, f.length())));
        }
        assertEquals(Arrays.asList("P0110", "P1300", "P1310", "P1320"), Dtc.decodeList(Kwp.hex(raw.toString()), 0));

        Kwp.Frame p0500 = Kwp.parseLine("87F11353050000000000E3");
        assertEquals(Boolean.TRUE, p0500.checksumOk);
        assertEquals(Arrays.asList("P0500"), Dtc.decodeList(p0500.data, 1));
    }

    @Test
    public void dtcRoundTripAndMeaning() {
        for (String c : new String[]{"P0110", "P0500", "P1335", "C1234", "B0001", "U0100"}) {
            byte[] b = Dtc.encode(c);
            assertEquals(c, Dtc.decode(b[0] & 0xFF, b[1] & 0xFF));
        }
        assertTrue(Dtc.describe("P0500").known);
        assertTrue(Dtc.describe("P0110").check.contains("Y-B"));
        assertFalse(Dtc.describe("P0171").known);
        assertEquals("https://lc100e.github.io/pdf/rm/rm619e/m_di_0056.pdf", Dtc.describe("P0500").url);
        assertTrue(Dtc.describe("P0110").note.contains("20 °C"));
        assertEquals("", Dtc.describe("P0171").url);
        assertNull(Dtc.decode(0, 0));
    }

    @Test
    public void pidDecoding() {
        byte[] d = Kwp.hex("41057E");
        assertEquals(86.0, Pids.decode(0x05, d, 2), 0.01);
        assertEquals(30.0, Pids.decode(0x0B, Kwp.hex("410B1E"), 2), 0.01);
        assertEquals(10.0, Pids.decode(0x0E, Kwp.hex("410E94"), 2), 0.01);
        assertEquals(11.8, Pids.decode(0x11, Kwp.hex("41111E"), 2), 0.01);
        assertNull("fuel trim is n/a with no O2 sensors", Pids.decode(0x06, Kwp.hex("410600"), 2));
        assertNull(Pids.decode(0x0C, Kwp.hex("410C0B"), 2));
    }

    @Test
    public void fuelEstimate() {
        assertNull(Pids.fuelRateLph(0.0, 30.0, 30.0));
        double idle = Pids.fuelRateLph(700.0, 30.0, 30.0);
        assertTrue("idle " + idle, idle > 1.0 && idle < 3.0);
        assertEquals(Pids.fuelRateLph(2000.0, 60.0, 30.0), Pids.fuelRateLph(2000.0, 60.0, -40.0));
        assertEquals(Double.valueOf(0.0), Pids.fuelRateLph(2400.0, 12.0, 36.0, 11.8));
        assertTrue(Pids.fuelRateLph(800.0, 25.0, 36.0, 11.8) > 0);
        assertTrue(Pids.iatIsFault(-40.0));
        assertTrue(Pids.iatIsFault(140.0));
        assertFalse(Pids.iatIsFault(35.0));
    }

    @Test
    public void elmStripsEchoAndBusInit() throws IOException {
        Link l = new FakeLink("010C1\rSEARCHING...\rBUS INIT: ...OK\r84F113410C0BB898\r\r>");
        List<String> lines = new Elm(l).send("010C1");
        assertEquals(1, lines.size());
        try {
            new Elm(new FakeLink("BUS INIT: ...ERROR\r\r>")).send("0100");
            fail("expected BusInitException");
        } catch (Elm.BusInitException expected) {
            assertTrue(expected.getMessage().contains("ignition"));
        }
    }

    private Scanner demoScanner(DemoLink link) {
        Scanner s = new Scanner(new Elm(link));
        s.clock = link.clock;
        return s;
    }

    @Test
    public void demoConnectAndLive() throws IOException {
        DemoLink link = new DemoLink();
        Scanner s = demoScanner(link);
        Scanner.ConnectInfo info = s.connect();
        assertEquals("ELM327 v1.5", info.adapter);
        assertEquals(11, info.supported.size());
        assertNotNull(info.volts);
        Map<String, Double> snap = s.snapshot();
        assertTrue(snap.get("rpm") > 500);
        assertNull(snap.get("stft_pct"));
        assertNotNull(snap.get("fuel_lph_est"));
    }

    @Test
    public void demoCodesFreezeFrameAndClear() throws IOException {
        DemoLink link = new DemoLink();
        Scanner s = demoScanner(link);
        s.connect();
        Scanner.Codes c = s.readCodes();
        assertEquals(Arrays.asList("P0110", "P0500"), c.codes);
        assertEquals(Boolean.TRUE, c.checkEngineLight);
        assertEquals(Integer.valueOf(2), c.countReportedByEcu);
        assertEquals("KWP 13FF00", c.method);

        Scanner.FreezeFrame ff = s.readFreezeFrame();
        assertEquals("P0110", ff.setBy);
        assertTrue(ff.values.containsKey("coolant_c"));

        try {
            s.clearCodes();
            fail("must refuse with the engine running");
        } catch (Scanner.EngineRunningException expected) {
            assertEquals(2, link.codes.size());
        }
        link.engineOff = true;
        assertTrue(s.clearCodes());
        assertTrue(s.readCodes().codes.isEmpty());
        assertNull(s.readFreezeFrame());
    }

    @Test
    public void demoDriveLogShowsBothFaults() throws IOException {
        DemoLink link = new DemoLink(3.0, 0, 7);
        Scanner s = demoScanner(link);
        s.connect();
        StringWriter csv = new StringWriter();
        DriveLog log = new DriveLog(s, csv);
        for (int i = 0; i < 1200; i++) {
            log.step();
        }
        List<Map<String, Double>> rows = Summary.parseCsv(new StringReader(csv.toString()));
        assertEquals(1200, rows.size());
        assertEquals(log.rows.size(), rows.size());
        Summary sum = Summary.of(rows);
        assertTrue("duration " + sum.durationMin, sum.durationMin > 15);
        assertTrue(sum.iatDropouts > 0);
        assertTrue(sum.drivingRows > 50);
        assertTrue((double) sum.drivingRowsZeroSpeed / sum.drivingRows > 0.6);
        assertTrue(sum.fuelUsedL > 0);
        String text = sum.toText();
        assertTrue(text, text.contains("P0110"));
        assertTrue(text, text.contains("P0500"));
        // slow readings only on every fifth row
        int coolantRows = 0;
        for (Map<String, Double> r : rows) {
            if (r.get("coolant_c") != null) {
                coolantRows++;
            }
        }
        assertEquals(240, coolantRows);
    }

    @Test
    public void readsTheDesktopToolsLog() throws IOException {
        String csv = "time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est\n"
                + "2026-11-30T10:00:00,0.0,700,0,30,27.1,11.8,80,33,5.0,14.1,1.6\n"
                + "2026-11-30T10:00:01,1.0,710,,31,27.5,11.8,,,,,1.65\n";
        Summary sum = Summary.of(Summary.parseCsv(new StringReader(csv)));
        assertEquals(2, sum.rows);
        assertEquals(Double.valueOf(705), sum.idleRpmMedian);
    }

    @Test
    public void motionFromGps() {
        Motion m = new Motion();
        assertEquals(Motion.State.OFF, m.update(0, 0.0, 0.0, 0.0, 0.0));
        assertEquals(Motion.State.IDLE, m.update(1, 700.0, 27.0, 0.0, 0.0));
        assertEquals(Double.valueOf(0), m.speedKmh());
        // creeping off: needs 2 s of movement
        assertEquals(Motion.State.IDLE, m.update(2, 1200.0, 40.0, 0.0, 5.0));
        assertEquals(Motion.State.DRIVING, m.update(4.1, 1500.0, 40.0, 0.0, 6.0));
        assertEquals("GPS", m.source());
        // GPS says 60, ECU says 0 (P0500): GPS wins
        m.update(5, 2100.0, 46.0, 0.0, 60.0);
        assertEquals(60.0, m.speedKmh(), 0.01);
        // a junction: stopped for 4 s before it counts as idling
        assertEquals(Motion.State.DRIVING, m.update(6, 700.0, 27.0, 0.0, 0.5));
        assertEquals(Motion.State.DRIVING, m.update(9, 700.0, 27.0, 0.0, 0.5));
        assertEquals(Motion.State.IDLE, m.update(10.1, 700.0, 27.0, 0.0, 0.5));
        // a clear GPS speed switches at once
        assertEquals(Motion.State.DRIVING, m.update(11, 1800.0, 40.0, 0.0, 25.0));
        assertEquals(Motion.State.OFF, m.update(12, null, null, null, null));
        assertNull(m.speedKmh());
    }

    @Test
    public void motionWithoutGps() {
        Motion m = new Motion();
        m.update(0, 700.0, 27.0, 0.0, null);
        assertEquals(Motion.State.IDLE, m.state());
        // P0500 and no GPS fix: high rpm under load counts as driving, speed unknown
        m.update(1, 2100.0, 46.0, 0.0, null);
        assertEquals(Motion.State.DRIVING, m.update(3.2, 2100.0, 46.0, 0.0, null));
        assertNull(m.speedKmh());
        assertEquals("", m.source());
        // a non-zero ECU speed is believed
        m.update(4, 2100.0, 46.0, 48.0, null);
        assertEquals(48.0, m.speedKmh(), 0.01);
        assertEquals("ECU", m.source());
        // revving in neutral stays idle: light load
        Motion n = new Motion();
        n.update(0, 700.0, 27.0, 0.0, null);
        n.update(1, 2500.0, 18.0, 0.0, null);
        assertEquals(Motion.State.IDLE, n.update(5, 2500.0, 18.0, 0.0, null));
    }

    @Test
    public void gpsLogCatchesP0500AndGivesDistance() throws IOException {
        DemoLink link = new DemoLink(3.0, 0, 7);
        Scanner s = demoScanner(link);
        s.connect();
        StringWriter csv = new StringWriter();
        DriveLog log = new DriveLog(s, csv);
        log.gps = () -> link.trueSpeedKmh();
        for (int i = 0; i < 900; i++) {
            log.step();
        }
        assertTrue(csv.toString().startsWith("time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est,gps_kmh\n"));
        Summary sum = Summary.of(Summary.parseCsv(new StringReader(csv.toString())));
        assertTrue(sum.gpsMovingRows > 50);
        assertTrue((double) sum.gpsMovingRowsEcuZero / sum.gpsMovingRows > 0.6);
        assertNotNull(sum.distanceKmGps);
        assertTrue("gps km " + sum.distanceKmGps + " ecu km " + sum.distanceKmFromEcu, sum.distanceKmGps > 3 * sum.distanceKmFromEcu);
        assertNotNull(sum.kmPerLitre);
        String text = sum.toText();
        assertTrue(text, text.contains("While GPS showed the truck moving"));
        assertTrue(text, text.contains("km/L"));
    }

    @Test
    public void longFrameWithLengthByte() {
        byte[] data = ("ZZ" + "89661-60A10").getBytes();
        data[0] = 0x5A;
        data[1] = (byte) 0x87;
        byte[] b = new byte[data.length + 5];
        b[0] = (byte) 0x80; b[1] = (byte) 0xF1; b[2] = 0x13; b[3] = (byte) data.length;
        System.arraycopy(data, 0, b, 4, data.length);
        int sum = 0;
        for (int i = 0; i < b.length - 1; i++) {
            sum += b[i] & 0xFF;
        }
        b[b.length - 1] = (byte) sum;
        Kwp.Frame f = Kwp.parseLine(Kwp.toHex(b));
        assertEquals(Boolean.TRUE, f.checksumOk);
        assertEquals("89661-60A10", Ident.textOrHex(f.data, 2));
    }

    @Test
    public void ecuInfoFromScriptedReplies() throws IOException {
        final java.util.Map<String, String> replies = new java.util.HashMap<String, String>();
        replies.put("0900", Kwp.buildFrame(Kwp.hex("49000154000000")));
        String vin = "JTEHT05J9X0012345";
        StringBuilder v = new StringBuilder();
        v.append(Kwp.buildFrame(cat(Kwp.hex("490201000000"), vin.substring(0, 1).getBytes())));
        for (int n = 0; n < 4; n++) {
            v.append('\r').append(Kwp.buildFrame(cat(new byte[]{0x49, 0x02, (byte) (n + 2)}, vin.substring(1 + 4 * n, 5 + 4 * n).getBytes())));
        }
        replies.put("0902", v.toString());
        replies.put("0904", Kwp.buildFrame(cat(Kwp.hex("490401"), "3486".getBytes())) + "\r"
                + Kwp.buildFrame(cat(Kwp.hex("490402"), "0000".getBytes())) + "\r"
                + Kwp.buildFrame(Kwp.hex("49040300000000")));
        replies.put("0906", Kwp.buildFrame(Kwp.hex("4906011A2B3C4D")));
        replies.put("1A87", Kwp.buildFrame(cat(Kwp.hex("5A87"), "89661-60A10".getBytes())));
        Link scripted = new Link() {
            String cmd;

            @Override
            public void write(String text) {
                cmd = text.trim();
            }

            @Override
            public String readUntilPrompt(long timeoutMs) {
                String r = replies.get(cmd);
                if (r == null) {
                    r = cmd.startsWith("1A") ? Kwp.buildFrame(Kwp.hex("7F1A12")) : "NO DATA";
                }
                return r + "\r\r>";
            }

            @Override
            public void close() {}
        };
        List<Ident.Item> items = new Scanner(new Elm(scripted)).readEcuInfo();
        java.util.Map<String, String> got = new java.util.HashMap<String, String>();
        for (Ident.Item it : items) {
            got.put(it.label, it.value);
        }
        assertEquals(vin, got.get("VIN"));
        assertEquals("34860000", got.get("Calibration ID"));
        assertEquals("1A2B3C4D", got.get("Calibration check number"));
        assertEquals("89661-60A10", got.get("Toyota part number"));
    }

    @Test
    public void ecuInfoDemoHasNothing() throws IOException {
        DemoLink link = new DemoLink();
        Scanner s = demoScanner(link);
        s.connect();
        assertTrue(s.readEcuInfo().isEmpty());
    }

    private static byte[] cat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Test
    public void restingBatteryAfterSwitchOffIsNotAChargingFault() throws IOException {
        String csv = "time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est,gps_kmh\n"
                + "t,0.0,800,0,24,25,11.8,85,33,17,14.1,2.1,0\n"
                + "t,1.0,805,0,24,25,11.8,,,,,2.1,0\n"
                + "t,5.0,,,,,,,,,12.7,,0\n";
        Summary sum = Summary.of(Summary.parseCsv(new StringReader(csv)));
        assertFalse(sum.toText(), sum.toText().contains("Voltage dipped"));
    }

    @Test
    public void loggingGapAddsNoDistanceOrFuel() throws IOException {
        // Rows from 14 Dec 2026, 14:29-14:50: the app went to the background and the next row came
        // 20 minutes later at 78 km/h. Integrating across that step invented 27 km and 0.7 L.
        String csv = "time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est,gps_kmh\n"
                + "2026-12-14T14:29:41,74.5,687,0,27,27.8,12.2,,,,,1.96,\n"
                + "2026-12-14T14:29:42,75.4,690,0,27,27.8,11.8,,,,,1.96,\n"
                + "2026-12-14T14:50:23,76.4,681,0,28,27.8,,83,43,29,14,2.06,78.4\n"
                + "2026-12-14T14:50:24,1317.2,2734,0,59,59.2,25.9,,,,,17.44,78.4\n"
                + "2026-12-14T14:50:25,1318.1,2852,0,60,58.4,23.9,,,,,18.5,78.8\n";
        Summary sum = Summary.of(Summary.parseCsv(new StringReader(csv)));
        assertEquals(1, sum.gaps);
        assertEquals(20.7, sum.gapMin, 1e-9);
        assertTrue(sum.distanceKmGps < 0.1);
        assertTrue(sum.fuelUsedL <= 0.01);
        assertTrue(sum.toText(), sum.toText().contains("min missing"));
    }

    @Test
    public void luggingBelowIdleIsNotAChargingFault() throws IOException {
        // 14 Dec 2026 21:47: 496 rpm in 4th at 13 km/h with the headlights on read 12.7 V.
        String csv = "time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est,gps_kmh\n"
                + "t,0.0,1393,0,50,52.9,20,83,37,18,14.1,7.68,32.3\n"
                + "t,1.0,665,0,33,36.9,11.8,,,,,2.42,19.7\n"
                + "t,2.0,496,0,38,40.4,12.2,83,37,5,12.7,2.08,13.2\n";
        Summary sum = Summary.of(Summary.parseCsv(new StringReader(csv)));
        assertFalse(sum.toText(), sum.toText().contains("Voltage dipped"));
    }

    @Test
    public void economyAddsDistanceAndFuelButSkipsGaps() {
        Economy e = new Economy();
        for (int i = 0; i <= 120; i++) {
            e.add(i, 60.0, 12.0); // 60 km/h on 12 L/h for two minutes: 2 km, 0.4 L
        }
        e.add(120 + 1200, 78.0, 15.0); // the app was frozen for 20 minutes: adds nothing
        e.add(120 + 1201, 78.0, 15.0);
        assertEquals(2.0 + 78.0 / 3600, e.km(), 1e-9);
        assertEquals(0.4 + 15.0 / 3600, e.litres(), 1e-9);
        assertEquals(e.km() / e.litres(), e.kmPerLitre(), 1e-9);
        assertEquals(12.0, Economy.mpgUs(5.1), 0.01);
    }

    @Test
    public void economyNowNeedsMovementAndFuel() {
        assertNull(Economy.now(0.0, 2.1));    // idling
        assertNull(Economy.now(60.0, 0.0));   // fuel cut on the overrun
        assertNull(Economy.now(null, 9.0));   // no GPS fix
        assertEquals(5.0, Economy.now(60.0, 12.0), 1e-9);
        assertNull(new Economy().kmPerLitre());
    }

    @Test
    public void lastDriveSurvivesStorage() throws IOException {
        String csv = "time,elapsed_s,rpm,speed_kmh,map_kpa,load_pct,throttle_pct,coolant_c,iat_c,timing_deg,volts,fuel_lph_est,gps_kmh\n";
        StringBuilder sb = new StringBuilder(csv);
        for (int i = 0; i <= 600; i++) {
            sb.append("t,").append(i).append(",2500,0,55,56,24,82,35,28,14.1,16.0,90\n");
        }
        Summary s = Summary.of(Summary.parseCsv(new StringReader(sb.toString())));
        LastDrive d = LastDrive.decode(LastDrive.of(s, 1797294000000L).encode());
        assertNotNull(d);
        assertEquals(15.0, d.km, 0.05);
        assertEquals(s.kmPerLitre, d.kmPerLitre, 1e-9);
        String line = d.line(java.util.Locale.UK);
        assertTrue(line, line.contains("15.0 km") && line.contains("km/L") && line.contains("mpg"));
        assertNull(LastDrive.decode("rubbish"));
        assertNull(LastDrive.decode(null));
    }

    @Test
    public void autoConnectRetriesTheAdapterOnceAMinute() {
        AutoConnect a = new AutoConnect();
        assertTrue(a.shouldTryAdapter(0));
        a.adapterFailed(0);
        assertFalse(a.shouldTryAdapter(59));
        assertTrue(a.shouldTryAdapter(60));
        a.adapterOpened(60);
        a.adapterLost(100);
        assertFalse(a.shouldTryAdapter(104));
        assertTrue(a.shouldTryAdapter(105));
    }

    @Test
    public void autoConnectWakesTheEcuFastThenOnlyWhenCharging() {
        AutoConnect a = new AutoConnect();
        a.adapterOpened(0);
        assertTrue(a.shouldWakeEcu(0, 12.6, false));
        a.ecuTried(0);
        assertFalse(a.shouldWakeEcu(14, 12.6, false));
        assertTrue(a.shouldWakeEcu(15, 12.6, false));      // every 15 s at first
        a.ecuTried(400);
        assertFalse(a.shouldWakeEcu(1000, 12.6, false));   // parked over 5 min: leave it alone...
        assertTrue(a.shouldWakeEcu(1000, 12.6, true));     // ...unless the app is open
        assertFalse(a.shouldWakeEcu(1000, null, false));
        a.ecuTried(1000);
        assertFalse(a.shouldWakeEcu(1005, 14.1, false));   // never closer than 8 s
        assertTrue(a.shouldWakeEcu(1008, 14.1, false));    // alternator charging: engine running, try now
        assertEquals(60.0, a.checkEvery(1008, false), 0);    // parked: battery check once a minute
        assertEquals(15.0, a.checkEvery(1008, true), 0);
    }

    @Test
    public void autoConnectLogsEveryDriveAndStopsAtSwitchOff() {
        AutoConnect a = new AutoConnect();
        a.adapterOpened(0);
        a.ecuLive(10);
        assertEquals(AutoConnect.Decision.NONE, a.onReading(11, 0.0, false));     // ignition on, engine off
        assertEquals(AutoConnect.Decision.START_LOG, a.onReading(20, 820.0, false)); // engine started
        assertEquals(AutoConnect.Decision.NONE, a.onReading(21, 2100.0, true));
        assertEquals(AutoConnect.Decision.NONE, a.onReading(599, 760.0, true));     // parked, about to switch off
        assertEquals(AutoConnect.Decision.NONE, a.onReading(600, null, true));      // one missed reply
        assertEquals(AutoConnect.Decision.NONE, a.onReading(606, null, true));
        assertEquals(AutoConnect.Decision.STOP_LOG, a.onReading(607, null, true));  // 8 s of silence: switched off
        // next ignition: wake again, new log
        a.ecuLive(900);
        assertEquals(AutoConnect.Decision.START_LOG, a.onReading(905, 700.0, false));
    }

    @Test
    public void autoConnectEndsItsOwnLogAfterTwoMinutesEngineOffButNotAHandStartedOne() {
        AutoConnect a = new AutoConnect();
        a.ecuLive(0);
        assertEquals(AutoConnect.Decision.START_LOG, a.onReading(1, 800.0, false));
        assertEquals(AutoConnect.Decision.NONE, a.onReading(2, 0.0, true));
        assertEquals(AutoConnect.Decision.NONE, a.onReading(121, 0.0, true));
        assertEquals(AutoConnect.Decision.STOP_LOG, a.onReading(122, 0.0, true));
        // a log started by hand with the engine off stays on
        AutoConnect b = new AutoConnect();
        b.ecuLive(0);
        assertEquals(AutoConnect.Decision.NONE, b.onReading(1, 0.0, true));
        assertEquals(AutoConnect.Decision.NONE, b.onReading(500, 0.0, true));
    }

    @Test
    public void autoConnectRespectsAStopByHandUntilTheEngineStops() {
        AutoConnect a = new AutoConnect();
        a.ecuLive(0);
        assertEquals(AutoConnect.Decision.START_LOG, a.onReading(1, 900.0, false));
        a.logStoppedByHand();
        assertEquals(AutoConnect.Decision.NONE, a.onReading(2, 2000.0, false));
        assertEquals(AutoConnect.Decision.NONE, a.onReading(3, 0.0, false));          // engine stopped
        assertEquals(AutoConnect.Decision.START_LOG, a.onReading(4, 850.0, false));  // started again: log
        AutoConnect off = new AutoConnect();
        off.autoLog = false;
        off.ecuLive(0);
        assertEquals(AutoConnect.Decision.NONE, off.onReading(1, 900.0, false));
        assertEquals(AutoConnect.Decision.ECU_GONE, off.onReading(20, null, false));
    }

    static final class FakeLink implements Link {
        private final String reply;

        FakeLink(String reply) {
            this.reply = reply;
        }

        @Override
        public void write(String text) {}

        @Override
        public String readUntilPrompt(long timeoutMs) {
            return reply;
        }

        @Override
        public void close() {}
    }
}
