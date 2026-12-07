package edu.msudenver.cs.jdnss;

/**
 * Where a service is (RFC 2782): its host and port, with a priority (lower
 * first) and a weight (shares among equal priorities).  Equal when their
 * data is too, so a zone keeps every record of a set but never one twice
 * (RFC 2181 section 5).
 */
record SRVRR(String name, int ttl, int priority, int weight, int port, String target)
        implements RR {
    @Override
    public RRCode type() {
        return RRCode.SRV;
    }

    @Override
    public byte[] getBytes() {
        final byte[] targetBytes = DnsNameCodec.convertString(target);
        final byte[] bytes = new byte[6 + targetBytes.length];

        int where = 0;
        bytes[where++] = Utils.getByte(priority, 2);
        bytes[where++] = Utils.getByte(priority, 1);
        bytes[where++] = Utils.getByte(weight, 2);
        bytes[where++] = Utils.getByte(weight, 1);
        bytes[where++] = Utils.getByte(port, 2);
        bytes[where++] = Utils.getByte(port, 1);

        System.arraycopy(targetBytes, 0, bytes, where, targetBytes.length);
        return bytes;
    }
}
