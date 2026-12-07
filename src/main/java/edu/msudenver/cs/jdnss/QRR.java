package edu.msudenver.cs.jdnss;

/** A question: a name and a type, with no TTL or data of its own. */
record QRR(String name, RRCode type) implements RR {
    @Override
    public int ttl() {
        return 0;
    }

    @Override
    public byte[] getBytes() {
        return new byte[0];
    }
}
