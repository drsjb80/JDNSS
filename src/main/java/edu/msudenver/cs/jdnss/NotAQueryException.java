package edu.msudenver.cs.jdnss;

/**
 * A packet that isn't a DNS query at all: too short to hold a header, or a
 * response (QR set).  These get no reply; answering a response could start
 * an endless exchange between two servers.
 */
class NotAQueryException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    NotAQueryException(final String message) {
        super(message);
    }
}
