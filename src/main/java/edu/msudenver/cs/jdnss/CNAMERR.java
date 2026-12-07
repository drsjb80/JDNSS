package edu.msudenver.cs.jdnss;

/** name is an alias for canonical (RFC 1035 section 3.3.1). */
record CNAMERR(String name, int ttl, String canonical) implements RR {
    @Override
    public RRCode type() {
        return RRCode.CNAME;
    }

    @Override
    public byte[] getBytes() {
        return DnsNameCodec.convertString(canonical);
    }
}
