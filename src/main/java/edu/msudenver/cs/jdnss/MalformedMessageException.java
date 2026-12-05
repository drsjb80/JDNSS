package edu.msudenver.cs.jdnss;

/**
 * Thrown when bytes received from the network are not a well-formed DNS
 * message.  It is a checked exception on purpose: every caller that reads
 * untrusted data must decide what to do (usually answer SERVFAIL) instead
 * of letting a bad packet crash a worker thread.
 */
class MalformedMessageException extends Exception {
    private static final long serialVersionUID = 1L;

    MalformedMessageException(final String message) {
        super(message);
    }
}
