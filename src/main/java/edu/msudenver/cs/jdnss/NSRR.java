package edu.msudenver.cs.jdnss;

/** A name server for the zone that starts at name (RFC 1035 section 3.3.11). */
record NSRR(String name, int ttl, String nameserver) implements RR {
    @Override
    public RRCode type() {
        return RRCode.NS;
    }

    @Override
    public byte[] getBytes() {
        return DnsNameCodec.convertString(nameserver);
    }
}
