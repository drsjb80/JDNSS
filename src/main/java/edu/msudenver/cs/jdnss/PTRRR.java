package edu.msudenver.cs.jdnss;

/** The host name for a reverse name, such as 1.2.0.192.in-addr.arpa (RFC 1035 section 3.3.12). */
record PTRRR(String name, int ttl, String host) implements RR {
    @Override
    public RRCode type() {
        return RRCode.PTR;
    }

    @Override
    public byte[] getBytes() {
        return DnsNameCodec.convertString(host);
    }
}
