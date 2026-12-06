package edu.msudenver.cs.jdnss;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * A map whose entries expire, used by the resolver's caches.
 *
 * Each entry lives for the TTL it was stored with, in whole seconds as DNS
 * TTLs are.  When the cache is full, the entry used least recently is
 * dropped to make room (LRU), so a flood of one-off names can't make it
 * grow without limit.
 *
 * Thread safe: one lock guards the map.  Nothing slow, such as network
 * I/O, happens while it is held, so threads wait for it only briefly.  It
 * is a ReentrantLock rather than synchronized, which in Java 21 pins a
 * virtual thread to its carrier thread while it waits.
 *
 * @param <K> the key; must have value-based equals and hashCode
 * @param <V> the value; should be immutable, since every reader shares it
 */
final class TtlCache<K, V> {
    /** A value found in the cache, and how many whole seconds ago it was stored. */
    record Hit<V>(V value, long ageSeconds) {
    }

    private record Entry<V>(V value, long storedAtMillis, long expiresAtMillis) {
    }

    private static final long MILLIS_PER_SECOND = 1000;

    private final int maxEntries;
    private final LongSupplier nowMillis;
    private final ReentrantLock lock = new ReentrantLock();
    // Access order: iterating starts with the least recently used entry.
    private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);

    /**
     * A cache timed by a monotonic clock, one the system clock being reset
     * can't move: that would make entries expire early or live too long.
     */
    TtlCache(final int maxEntries) {
        this(maxEntries, () -> System.nanoTime() / 1_000_000);
    }

    /** @param nowMillis the current time in milliseconds, from any fixed starting point */
    TtlCache(final int maxEntries, final LongSupplier nowMillis) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("a cache must hold at least one entry");
        }
        this.maxEntries = maxEntries;
        this.nowMillis = nowMillis;
    }

    /**
     * Stores value for ttlSeconds, replacing any earlier value for key.  A
     * TTL of zero (or less) means the value must not be kept, so it isn't.
     */
    void put(final K key, final V value, final long ttlSeconds) {
        if (ttlSeconds <= 0) {
            return;
        }
        long now = nowMillis.getAsLong();
        Entry<V> entry = new Entry<>(value, now, now + ttlSeconds * MILLIS_PER_SECOND);

        lock.lock();
        try {
            entries.put(key, entry);
            if (entries.size() > maxEntries) {
                Iterator<K> leastRecentlyUsed = entries.keySet().iterator();
                leastRecentlyUsed.next();
                leastRecentlyUsed.remove();
            }
        } finally {
            lock.unlock();
        }
    }

    /** @return the value stored for key and its age, or null if there is none or it has expired */
    Hit<V> get(final K key) {
        long now = nowMillis.getAsLong();

        lock.lock();
        try {
            Entry<V> entry = entries.get(key);
            if (entry == null) {
                return null;
            }
            if (now >= entry.expiresAtMillis()) {
                entries.remove(key);
                return null;
            }
            return new Hit<>(entry.value(), (now - entry.storedAtMillis()) / MILLIS_PER_SECOND);
        } finally {
            lock.unlock();
        }
    }

    /** How many entries are held, including expired ones not yet looked up. */
    int size() {
        lock.lock();
        try {
            return entries.size();
        } finally {
            lock.unlock();
        }
    }
}
