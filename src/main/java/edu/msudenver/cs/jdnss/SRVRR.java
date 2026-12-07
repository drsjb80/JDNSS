package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;

import java.nio.charset.StandardCharsets;

// Equal when their data is too, so a zone keeps every record of a set
// but never one twice (RFC 2181 section 5).
@EqualsAndHashCode(callSuper = true)
final class SRVRR extends RR {
    private final int priority;
    private final int weight;
    private final int port;
    private final String target;

    SRVRR(final String name, final int ttl, final int priority, final int weight,
            final int port, final String target) {
        super(name, RRCode.SRV, ttl);
        this.priority = priority;
        this.weight = weight;
        this.port = port;
        this.target = target;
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

    int getPriority() {
        return priority;
    }

    int getWeight() {
        return weight;
    }

    int getPort() {
        return port;
    }

    /** The host whose addresses go in the additional section (RFC 2782). */
    @Override
    String getHost() {
        return target;
    }

    String getTarget() {
        return target;
    }
}
