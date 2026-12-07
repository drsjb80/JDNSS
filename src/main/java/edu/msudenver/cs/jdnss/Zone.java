package edu.msudenver.cs.jdnss;

/**
 * @author Steve Beaty
 * @version $Id: Zone.java,v 1.20 2011/02/14 16:30:32 drb80 Exp $
 */

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

abstract class Zone {
    // Every type a zone can hold.
    private static final Set<RRCode> STORED_TYPES = EnumSet.of(
            RRCode.A, RRCode.AAAA, RRCode.NS, RRCode.MX, RRCode.CNAME, RRCode.PTR,
            RRCode.TXT, RRCode.HINFO, RRCode.SOA, RRCode.DNSKEY, RRCode.DS, RRCode.RRSIG,
            RRCode.NSEC, RRCode.NSEC3, RRCode.NSEC3PARAM, RRCode.SRV, RRCode.TLSA,
            RRCode.CAA);

    /**
     * Whether a name is in the zone, so that "no records of that type" is
     * "no data" rather than "no such name".  This asks about each type in
     * turn; a zone that can see all its names at once does better.
     */
    boolean exists(final String name) {
        for (RRCode type : STORED_TYPES) {
            if (!get(type, name).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every record of one type, whatever its name, as needed to find the NSEC
     * records that prove a "no".  A zone that can't list its records gives
     * none, and its negative answers go without that proof.
     */
    List<RR> getAll(final RRCode type) {
        return Collections.emptyList();
    }

    abstract boolean isEmpty();
    abstract List<RR> get(RRCode type, String name);
    abstract String getName();
    abstract List<DNSKEYRR> getDNSKEYs();
    abstract boolean isDnssecEnabled();
    abstract void setDnssecEnabled(boolean enabled);
    abstract ValidationResult validate(RRCode type, String name, List<? extends RR> records);
}
