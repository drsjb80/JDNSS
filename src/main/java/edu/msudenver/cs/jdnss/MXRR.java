package edu.msudenver.cs.jdnss;

/** A mail server for name; lower preferences are tried first (RFC 1035 section 3.3.9). */
record MXRR(String name, int ttl, String host, int preference) implements RR {
    @Override
    public RRCode type() {
        return RRCode.MX;
    }

    @Override
    public byte[] getBytes() {
        byte[] c = new byte[2];
        c[0] = Utils.getByte(preference, 2);
        c[1] = Utils.getByte(preference, 1);

        return Utils.combine(c, DnsNameCodec.convertString(host));
    }
}
