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

/**
 * Just a simple class for queries.
 */
class QRR extends BaseRR {
    QRR(final String name, final RRCode type) {
        super(name, type, 0);
    }

    @Override
    public byte[] getBytes() {
        return new byte[0];
    }
}

@ToString
@EqualsAndHashCode(callSuper = true)
abstract class STRINGRR extends BaseRR {
    @Getter
    String string;

    STRINGRR(final String name, final RRCode type, int ttl) {
        super(name, type, ttl);
    }

    @Override
    public byte[] getBytes() {
        return DnsNameCodec.convertString(string);
    }
}

@ToString(callSuper = true)
@EqualsAndHashCode(callSuper = true)
abstract class ADDRRR extends BaseRR {
    protected String address;

    ADDRRR(final String name, final RRCode type, final int ttl) {
        super(name, type, ttl);
    }
}
