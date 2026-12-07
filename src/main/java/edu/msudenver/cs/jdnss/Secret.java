package edu.msudenver.cs.jdnss;

/**
 * A password or secret, kept out of logs: a record's toString() would
 * otherwise print it with everything else in the settings.
 *
 * @param value the secret itself; null if none was given
 */
record Secret(String value) {
    @Override
    public String toString() {
        return "[hidden]";
    }
}
