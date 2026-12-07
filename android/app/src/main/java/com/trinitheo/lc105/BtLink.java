package com.trinitheo.lc105;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import com.trinitheo.lc105.core.Link;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Bluetooth Classic (SPP) link to the ELM327. The truck's adapter shows up as "OBDII"
 * (00:1D:A5:...), a classic serial-port adapter, the same one Car Scanner used.
 */
final class BtLink implements Link {
    static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final BluetoothSocket socket;
    private final InputStream in;
    private final OutputStream out;

    private BtLink(BluetoothSocket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    /** Caller must hold BLUETOOTH_CONNECT on Android 12+. Blocks for a few seconds. */
    @SuppressWarnings("MissingPermission")
    static BtLink open(BluetoothDevice device) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            BluetoothSocket s = null;
            try {
                if (attempt == 0) {
                    s = device.createRfcommSocketToServiceRecord(SPP);
                } else if (attempt == 1) {
                    s = device.createInsecureRfcommSocketToServiceRecord(SPP);
                } else {
                    // Some cheap adapters only answer on channel 1 without an SDP lookup.
                    Method m = device.getClass().getMethod("createRfcommSocket", int.class);
                    s = (BluetoothSocket) m.invoke(device, 1);
                }
                s.connect();
                return new BtLink(s);
            } catch (IOException e) {
                last = e;
                closeQuietly(s);
            } catch (Exception e) {
                last = new IOException(e.getMessage(), e);
                closeQuietly(s);
            }
        }
        throw new IOException("Could not open the adapter. Is it plugged in and the ignition ON? ("
                + (last == null ? "" : last.getMessage()) + ")", last);
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // nothing to do
            }
        }
    }

    @Override
    public void write(String text) throws IOException {
        // Throw away anything left over from an earlier reply so it can't be read as this one's.
        while (in.available() > 0) {
            if (in.read(new byte[in.available()]) < 0) {
                break;
            }
        }
        out.write(text.getBytes("US-ASCII"));
        out.flush();
    }

    @Override
    public String readUntilPrompt(long timeoutMs) throws IOException {
        StringBuilder sb = new StringBuilder();
        byte[] buf = new byte[256];
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            int n = in.available();
            if (n > 0) {
                int r = in.read(buf, 0, Math.min(n, buf.length));
                if (r < 0) {
                    throw new IOException("The adapter closed the connection.");
                }
                for (int i = 0; i < r; i++) {
                    if (buf[i] != 0) { // some clones pad replies with NUL bytes
                        sb.append((char) (buf[i] & 0x7F));
                    }
                }
                if (sb.indexOf(">") >= 0) {
                    return sb.toString();
                }
            } else {
                try {
                    Thread.sleep(8);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted");
                }
            }
        }
        return sb.toString();
    }

    @Override
    public void close() {
        closeQuietly(socket);
    }
}
