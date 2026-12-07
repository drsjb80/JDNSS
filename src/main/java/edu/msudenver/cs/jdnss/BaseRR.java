package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;

/**
 * What every record held before records were Java records: a name, a
 * type and a TTL.  Temporary: it goes once every type is a record.
 */
@ToString
@EqualsAndHashCode
@Getter
@Accessors(fluent = true)
abstract class BaseRR implements RR {
    private final String name;
    private final RRCode type;
    private final int ttl;

    BaseRR(final String name, final RRCode type, final int ttl) {
        this.name = name;
        this.type = type;
        this.ttl = ttl;
    }
}
