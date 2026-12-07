package com.trinitheo.lc105.core;

import java.io.IOException;

/** A way to reach the ELM327: Bluetooth on the phone, or the demo truck. */
public interface Link {
    void write(String text) throws IOException;

    /** Read until the ELM327's ">" prompt or the timeout. */
    String readUntilPrompt(long timeoutMs) throws IOException;

    void close();
}
