package edu.msudenver.cs.jdnss;

/** A host's CPU and operating system (RFC 1035 section 3.3.2). */
record HINFORR(String name, int ttl, String cpu, String os) implements RR {
    @Override
    public RRCode type() {
        return RRCode.HINFO;
    }

    @Override
    public byte[] getBytes() {
        return Utils.combine(Utils.toCS(cpu), Utils.toCS(os));
    }
}
