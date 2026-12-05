package edu.msudenver.cs.jdnss;

/**
 * No upstream server gave a usable answer.  The resolver turns this into
 * SERVFAIL for the client.
 */
class UpstreamFailureException extends Exception {
    private static final long serialVersionUID = 1L;

    UpstreamFailureException(final String message) {
        super(message);
    }
}
