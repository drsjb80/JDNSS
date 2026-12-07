package edu.msudenver.cs.jdnss;

/**
 * The zone database couldn't be read.  This is unchecked so it reaches the
 * worker threads, which answer SERVFAIL: returning no records instead would
 * tell the client, with authority, that the name doesn't exist.
 */
class ZoneDatabaseException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    ZoneDatabaseException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
