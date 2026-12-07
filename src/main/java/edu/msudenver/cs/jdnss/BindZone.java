package edu.msudenver.cs.jdnss;
/**
 * @author Steve Beaty
 * @version $Id: BindZone.java,v 1.1 2011/03/03 22:35:14 drb80 Exp $
 */

import lombok.Getter;
import org.apache.logging.log4j.Logger;

import java.util.*;

class BindZone extends Zone {
    @Getter private String name;

    /*
    ** might not be the best to have different tables for each, but
    ** otherwise would have to find a way to differentiate the types
    ** in the single table...
    */

    private final Map<RRCode, Map<String, List<RR>>> tableOfTables = new HashMap<>();
    private final List<DNSKEYRR> dnskeys = new ArrayList<>();
    private final Map<String, ValidationResult> validationCache = new HashMap<>();
    private boolean dnssecEnabled = false;

    private final Logger logger = JDNSS.logger;

    BindZone() { this.name = null; }

    @Override boolean isEmpty() { return this.name == null; }

    /**
     * A name exists if it has records of any type, or if a name below it
     * does: _udp.example.com has no records of its own, but exists when
     * _sip._udp.example.com does (an "empty non-terminal", RFC 8020).
     *
     * The hashed names NSEC3 records are at don't count (RFC 5155 section
     * 7.2.8), so neither do those records or their signatures; every name
     * that does count has other records too.
     */
    @Override
    boolean exists(final String name) {
        final String key = keyFor(name);
        final String below = "." + key;
        for (Map.Entry<RRCode, Map<String, List<RR>>> entry : tableOfTables.entrySet()) {
            if (RRCode.NSEC3 == entry.getKey() || RRCode.RRSIG == entry.getKey()) {
                continue;
            }
            for (String owner : entry.getValue().keySet()) {
                if (owner.equals(key) || owner.endsWith(below)) {
                    return true;
                }
            }
        }
        return false;
    }

    BindZone(final String name) {
        this.name = name;

        tableOfTables.put(RRCode.A, new HashMap<>());
        tableOfTables.put(RRCode.AAAA, new HashMap<>());
        tableOfTables.put(RRCode.NS, new HashMap<>());
        tableOfTables.put(RRCode.MX, new HashMap<>());
        tableOfTables.put(RRCode.CNAME, new HashMap<>());
        tableOfTables.put(RRCode.PTR, new HashMap<>());
        tableOfTables.put(RRCode.TXT, new HashMap<>());
        tableOfTables.put(RRCode.HINFO, new HashMap<>());
        tableOfTables.put(RRCode.SOA, new HashMap<>());
        tableOfTables.put(RRCode.DNSKEY, new HashMap<>());
        tableOfTables.put(RRCode.DS, new HashMap<>());
        tableOfTables.put(RRCode.RRSIG, new HashMap<>());
        tableOfTables.put(RRCode.NSEC, new HashMap<>());
        tableOfTables.put(RRCode.NSEC3, new HashMap<>());
        tableOfTables.put(RRCode.NSEC3PARAM, new HashMap<>());
        tableOfTables.put(RRCode.SRV, new HashMap<>());
        tableOfTables.put(RRCode.TLSA, new HashMap<>());
        tableOfTables.put(RRCode.CAA, new HashMap<>());
    }


    /**
     * Create a printable String.
     *
     * @param h a HashMap
     * @return the contents in String form
     */
    private String dumphash(final Map<String, List<RR>> h) {
        String s = "";

        for (String foo : h.keySet()) {
            s += foo + ": " + h.get(foo) + " ";
        }

        return s;
    }

    /**
     * A printable version of the Zone.
     *
     * @return the string
     */
    public String toString() {
        String s = "---- Zone " + name + " -----" + '\n';

        for (RRCode i : tableOfTables.keySet()) {
            s += i.toString() + ": " + dumphash(tableOfTables.get(i)) + "\n";
        }

        s += "--------";

        return s;
    }

    private Map<String, List<RR>> getTable(final RRCode type) {
        final Map<String, List<RR>> ret = tableOfTables.get(type);
        if (ret == null) {
            return Collections.emptyMap();
        }

        return ret;
    }

    /**
     * Add an address to a name.  There may be multiple addresses per name.
     *
     * @param name the name
     * @param rr   the resource record
     */
    public void add(final String name, final RR rr) {
        logger.traceEntry(name);
        logger.traceEntry(rr.toString());

        if ((rr instanceof SOARR) && !name.equals(this.name)) {
            this.name = name;
        }

        if (rr instanceof DNSKEYRR) {
            dnskeys.add((DNSKEYRR) rr);
        }

        Map<String, List<RR>> h = getTable(rr.getType());
        final String key = keyFor(name);

        logger.trace(h.get(key));

        List<RR> value = h.get(key);

        /*
        ** if there isn't already a entry
        */
        if (value == null) {
            value = new ArrayList<>();
            h.put(key, value);
            value.add(rr);
        } else if (!value.contains(rr)) {
            value.add(rr);
        } else {
            logger.info(rr + " already present");
        }
    }

    /**
     * Names are kept in lower case, since WWW.Example.COM and
     * www.example.com are the same name (RFC 4343).
     */
    private static String keyFor(final String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * Get the List for a particular name.
     *
     * @param type the query type
     * @param name the name
     * @return a ArrayList with the appropriate addresses for the given name
     */
    public List<RR> get(final RRCode type, final String name) {
        logger.traceEntry(type.toString());
        logger.traceEntry(name);

        final Map<String, List<RR>> h = getTable(type);
        logger.trace(h);
        if (h.isEmpty()) {
            return Collections.emptyList();
        }

        List<RR> v = h.get(keyFor(name));
        logger.trace(v);
        if (v == null) {
            return Collections.emptyList();
        }
        return v;
    }

    @Override
    List<RR> getAll(final RRCode type) {
        final List<RR> all = new ArrayList<>();
        for (List<RR> records : getTable(type).values()) {
            all.addAll(records);
        }
        return all;
    }

    @Override
    public List<DNSKEYRR> getDNSKEYs() {
        return new ArrayList<>(dnskeys);
    }

    @Override
    public boolean isDnssecEnabled() {
        return dnssecEnabled;
    }

    @Override
    public void setDnssecEnabled(final boolean enabled) {
        this.dnssecEnabled = enabled;
    }

    @Override
    public ValidationResult validate(final RRCode type, final String name, final List<? extends RR> records) {
        final String cacheKey = type.name() + ":" + name;
        ValidationResult cached = validationCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        final ValidationResult result = ZoneValidator.validate(type, name, records, this);
        validationCache.put(cacheKey, result);
        return result;
    }
}
