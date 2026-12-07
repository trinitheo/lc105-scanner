package com.trinitheo.lc105.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Send a command to the ELM327 and get back clean reply lines. */
public class Elm {
    public static class ElmException extends IOException {
        public ElmException(String msg) {
            super(msg);
        }
    }

    /** The adapter could not wake the engine ECU on the K-line. */
    public static class BusInitException extends ElmException {
        public BusInitException(String msg) {
            super(msg);
        }
    }

    /** Gets every command and the adapter's raw reply (for the trace on the Codes screen). */
    public interface Trace {
        void exchange(String cmd, String reply);
    }

    private final Link link;
    public volatile Trace trace;

    public Elm(Link link) {
        this.link = link;
    }

    public Link link() {
        return link;
    }

    public List<String> send(String cmd, long timeoutMs) throws IOException {
        link.write(cmd + "\r");
        String raw = link.readUntilPrompt(timeoutMs);
        Trace t = trace;
        if (t != null) {
            t.exchange(cmd, raw.trim());
        }
        String text = raw.replace('\r', '\n').replace('>', '\n');
        String bare = cmd.replace(" ", "");
        List<String> out = new ArrayList<String>();
        boolean busError = false;
        for (String line : text.split("\n")) {
            String l = line.trim();
            if (l.isEmpty() || l.replace(" ", "").equalsIgnoreCase(bare)) {
                continue;
            }
            String up = l.toUpperCase(Locale.ROOT);
            if (up.startsWith("BUS INIT") && (up.contains("ERROR") || up.contains("STOPPED"))) {
                busError = true;
                continue;
            }
            if (up.startsWith("SEARCHING") || up.startsWith("BUS INIT") || up.startsWith("STOPPED")) {
                continue;
            }
            out.add(l);
        }
        if (busError && out.isEmpty()) {
            throw new BusInitException("The adapter could not wake the engine computer. Is the ignition ON? "
                    + "With the push start: press the button twice without the brake.");
        }
        return out;
    }

    public List<String> send(String cmd) throws IOException {
        return send(cmd, 4000);
    }

    /** Reset the adapter; returns its version text, e.g. "ELM327 v1.5". */
    public String reset() throws IOException {
        String version = "";
        for (String l : send("ATZ", 5000)) {
            if (l.toUpperCase(Locale.ROOT).contains("ELM")) {
                version = l;
            }
        }
        send("ATE0");
        return version;
    }

    /** Battery voltage the adapter measures at DLC3 pin 16. */
    public Double voltage() throws IOException {
        for (String l : send("ATRV")) {
            String s = l.toUpperCase(Locale.ROOT).replace("V", "").trim();
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException ignored) {
                // keep looking
            }
        }
        return null;
    }
}
