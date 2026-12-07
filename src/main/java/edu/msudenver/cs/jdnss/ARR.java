package edu.msudenver.cs.jdnss;

/** An IPv4 address (RFC 1035 section 3.4.1). */
record ARR(String name, int ttl, String address) implements RR {
    @Override
    public RRCode type() {
        return RRCode.A;
    }

    @Override
    public byte[] getBytes() {
        return Utils.IPV4(address);
    }
}
