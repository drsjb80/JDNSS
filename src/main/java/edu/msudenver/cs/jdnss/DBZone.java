package edu.msudenver.cs.jdnss;

import java.util.List;

/**
 * A zone whose records are read from a ZoneDatabase each time they are
 * asked for, so changes to the database are served at once.  Zones in a
 * database aren't signed, so DNSSEC answers come only from zone files.
 */
final class DBZone extends Zone {
    private final String name;
    private final int domainId;
    private final ZoneDatabase database;

    DBZone(final String name, final int domainId, final ZoneDatabase database) {
        this.name = name;
        this.domainId = domainId;
        this.database = database;
    }

    @Override
    boolean isEmpty() {
        return false;
    }

    @Override
    String getName() {
        return name;
    }

    /** One query, rather than one for each type as Zone would make. */
    @Override
    boolean exists(final String name) {
        return database.nameExists(domainId, name);
    }

    @Override
    List<RR> get(final RRCode type, final String name) {
        return database.records(domainId, type, name);
    }

    @Override
    List<DNSKEYRR> getDNSKEYs() {
        return List.of();
    }

    @Override
    ValidationResult validate(final RRCode type, final String name, final List<? extends RR> records) {
        // With no keys, this finds the records unsigned.
        return ZoneValidator.validate(type, name, records, this);
    }
}
