package edu.msudenver.cs.jdnss;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One thread that runs every job it is given, one at a time, in order:
 * packets to handle, and timers that have come due.  Whatever only this
 * thread touches needs no locks.
 */
final class EventLoop implements MdnsTimer, Executor {
    private static final long NANOS_PER_MILLI = 1_000_000;

    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(
            job -> {
                Thread events = new Thread(job, "mdns-events");
                // The program ends when its main thread does.
                events.setDaemon(true);
                return events;
            });

    /** A monotonic clock, one the system clock being reset can't move. */
    @Override
    public long nowMillis() {
        return System.nanoTime() / NANOS_PER_MILLI;
    }

    @Override
    public void after(final long delayMillis, final Runnable job) {
        thread.schedule(job, delayMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void execute(final Runnable job) {
        thread.execute(job);
    }

    /** Runs job on the event thread, and waits until it has finished. */
    void runAndWait(final Runnable job) throws InterruptedException {
        try {
            thread.submit(job).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException("job failed", e.getCause());
        }
    }
}
