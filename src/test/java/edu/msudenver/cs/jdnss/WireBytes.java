package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Test helper for writing DNS messages byte by byte, so tests can build
 * exactly the (sometimes deliberately broken) packets they need.
 */
final class WireBytes {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    WireBytes u8(final int value) {
        out.write(value & 0xff);
        return this;
    }

    WireBytes u16(final int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
        return this;
    }

    WireBytes u32(final long value) {
        u16((int) ((value >> 16) & 0xffff));
        u16((int) (value & 0xffff));
        return this;
    }

    WireBytes bytes(final byte[] value) {
        out.write(value, 0, value.length);
        return this;
    }

    /** Writes "www.example.com" as 3www7example3com0. */
    WireBytes name(final String dotted) {
        bytes(name(dotted, true));
        return this;
    }

    /** Writes the labels of a name with no terminating zero, for use before a pointer. */
    WireBytes labels(final String dotted) {
        bytes(name(dotted, false));
        return this;
    }

    WireBytes pointer(final int offset) {
        return u16(0xc000 | offset);
    }

    /** id, flags, then the four section counts. */
    WireBytes header(final int id, final int flags, final int qd, final int an,
                     final int ns, final int ar) {
        return u16(id).u16(flags).u16(qd).u16(an).u16(ns).u16(ar);
    }

    int size() {
        return out.size();
    }

    byte[] toByteArray() {
        return out.toByteArray();
    }

    static byte[] name(final String dotted, final boolean terminate) {
        WireBytes w = new WireBytes();
        if (!dotted.isEmpty() && !".".equals(dotted)) {
            for (String label : dotted.split("\\.")) {
                byte[] text = label.getBytes(StandardCharsets.US_ASCII);
                w.u8(text.length).bytes(text);
            }
        }
        if (terminate) {
            w.u8(0);
        }
        return w.toByteArray();
    }
}
