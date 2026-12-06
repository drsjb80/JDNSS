package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class EventLoopTest {
    private final EventLoop loop = new EventLoop();

    // Test-level timeouts only turn a hang into a failure.
    @Test(timeout = 10000)
    public void jobsRunOnOneThreadInOrder() throws Exception {
        List<String> ran = new ArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (String name : List.of("a", "b", "c")) {
            loop.execute(() -> {
                ran.add(name);
                threads.add(Thread.currentThread());
            });
        }

        // runAndWait's job runs after the others, so they have all finished.
        loop.runAndWait(() -> { });

        Assert.assertEquals(List.of("a", "b", "c"), ran);
        Assert.assertEquals(1, threads.stream().distinct().count());
        Assert.assertNotEquals(Thread.currentThread(), threads.get(0));
    }

    @Test(timeout = 10000)
    public void aTimerJobRunsNoSoonerThanAsked() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        long[] ranAt = new long[1];
        long start = loop.nowMillis();

        loop.after(50, () -> {
            ranAt[0] = loop.nowMillis();
            done.countDown();
        });
        done.await();

        Assert.assertTrue(ranAt[0] - start >= 50);
    }

    @Test(timeout = 10000)
    public void aFailingJobIsReportedToWhoeverWaitsForIt() {
        Assert.assertThrows(IllegalStateException.class, () -> loop.runAndWait(() -> {
            throw new ArithmeticException("boom");
        }));
    }
}
