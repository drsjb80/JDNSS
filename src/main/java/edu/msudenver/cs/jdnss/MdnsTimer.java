package edu.msudenver.cs.jdnss;

/**
 * The clock an mDNS host runs on.  The real one is EventLoop; tests use a
 * fake they move by hand, so probing can be tested without sleeping.
 */
interface MdnsTimer {
    /** The current time in milliseconds, from any fixed starting point. */
    long nowMillis();

    /** Runs job once, delayMillis from now, on the same thread as everything else. */
    void after(long delayMillis, Runnable job);
}
