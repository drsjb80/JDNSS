package edu.msudenver.cs.jdnss;

/** An IPv6 address (RFC 3596). */
record AAAARR(String name, int ttl, String address) implements RR {
    private static final int GROUPS = 8;

    AAAARR {
        // Kept in one form, so the same address written two ways
        // (1080::8:800:200C:417A and 1080:0:0:0:8:800:200c:417a) is one
        // record, not two (RFC 2181 section 5).  Reading it here also
        // refuses a bad address when the zone is loaded, rather than when
        // someone asks for it.
        address = fullForm(Utils.IPV6(address));
    }

    /** All eight groups, in lower case: 1080:0:0:0:8:800:200c:417a. */
    private static String fullForm(final byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (int group = 0; group < GROUPS; group++) {
            if (group > 0) {
                text.append(':');
            }
            int high = bytes[2 * group] & 0xff;
            int low = bytes[2 * group + 1] & 0xff;
            text.append(Integer.toHexString(high << 8 | low));
        }
        return text.toString();
    }

    @Override
    public RRCode type() {
        return RRCode.AAAA;
    }

    @Override
    public byte[] getBytes() {
        return Utils.IPV6(address);
    }
}
