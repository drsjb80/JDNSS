package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

public class TtlCacheTest {
    /** A clock the test moves by hand, so no test has to sleep. */
    private final AtomicLong nowMillis = new AtomicLong(1_000_000);

    private TtlCache<String, String> cacheOf(final int maxEntries) {
        return new TtlCache<>(maxEntries, nowMillis::get);
    }

    private void advanceMillis(final long millis) {
        nowMillis.addAndGet(millis);
    }

    @Test
    public void aStoredValueIsFound() {
        TtlCache<String, String> cache = cacheOf(10);
        cache.put("a", "apple", 60);

        TtlCache.Hit<String> hit = cache.get("a");

        Assert.assertEquals("apple", hit.value());
        Assert.assertEquals(0, hit.ageSeconds());
    }

    @Test
    public void aMissingKeyIsNotFound() {
        Assert.assertNull(cacheOf(10).get("nothing"));
    }

    @Test
    public void anEntryLastsUntilItsTtlRunsOut() {
        TtlCache<String, String> cache = cacheOf(10);
        cache.put("a", "apple", 10);

        advanceMillis(9_999);
        Assert.assertNotNull("still there just before 10 seconds", cache.get("a"));

        advanceMillis(1);
        Assert.assertNull("gone at 10 seconds", cache.get("a"));
        Assert.assertEquals("and removed", 0, cache.size());
    }

    @Test
    public void ageIsCountedInWholeSeconds() {
        // DNS TTLs are whole seconds, and a record served from the cache
        // has its TTL reduced by this age.
        TtlCache<String, String> cache = cacheOf(10);
        cache.put("a", "apple", 60);

        advanceMillis(2_999);

        Assert.assertEquals(2, cache.get("a").ageSeconds());
    }

    @Test
    public void aTtlOfZeroMeansDontCache() {
        // RFC 1035 section 3.2.1: zero means use this answer only once.
        TtlCache<String, String> cache = cacheOf(10);
        cache.put("a", "apple", 0);
        cache.put("b", "banana", -5);

        Assert.assertNull(cache.get("a"));
        Assert.assertNull(cache.get("b"));
        Assert.assertEquals(0, cache.size());
    }

    @Test
    public void storingAKeyAgainReplacesItAndRestartsItsTtl() {
        TtlCache<String, String> cache = cacheOf(10);
        cache.put("a", "apple", 10);
        advanceMillis(8_000);

        cache.put("a", "apricot", 10);
        advanceMillis(8_000);

        TtlCache.Hit<String> hit = cache.get("a");
        Assert.assertEquals("apricot", hit.value());
        Assert.assertEquals(8, hit.ageSeconds());
    }

    @Test
    public void aFullCacheDropsTheLeastRecentlyUsedEntry() {
        TtlCache<String, String> cache = cacheOf(2);
        cache.put("a", "apple", 60);
        cache.put("b", "banana", 60);
        cache.get("a"); // now b is the least recently used

        cache.put("c", "cherry", 60);

        Assert.assertEquals(2, cache.size());
        Assert.assertNotNull(cache.get("a"));
        Assert.assertNull(cache.get("b"));
        Assert.assertNotNull(cache.get("c"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void aCacheMustHoldAtLeastOneEntry() {
        cacheOf(0);
    }

    // Test-level timeouts only turn a hang into a failure.
    @Test(timeout = 10000)
    public void manyThreadsCanUseItAtOnce() throws Exception {
        final int threads = 8;
        final int keysPerThread = 1_000;
        final int maxEntries = 500;
        TtlCache<String, Integer> cache = new TtlCache<>(maxEntries, nowMillis::get);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();

        for (int t = 0; t < threads; t++) {
            final int thread = t;
            results.add(pool.submit(() -> {
                start.await();
                int wrong = 0;
                for (int i = 0; i < keysPerThread; i++) {
                    String key = thread + ":" + i;
                    cache.put(key, i, 60);
                    TtlCache.Hit<Integer> hit = cache.get(key);
                    // Another thread may have pushed it out already, but a
                    // value that is there must be the one we stored.
                    if (hit != null && hit.value() != i) {
                        wrong++;
                    }
                }
                return wrong;
            }));
        }
        start.countDown();

        for (Future<Integer> result : results) {
            Assert.assertEquals(Integer.valueOf(0), result.get());
        }
        pool.shutdown();
        Assert.assertTrue(cache.size() <= maxEntries);
    }
}
