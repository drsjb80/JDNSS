package edu.msudenver.cs.jdnss;

import java.util.PriorityQueue;

/** A clock that only moves when a test says, running each job when its time comes. */
final class FakeMdnsTimer implements MdnsTimer {
    private record Job(long at, long order, Runnable work) {
    }

    private final PriorityQueue<Job> jobs = new PriorityQueue<>((a, b) ->
            a.at() != b.at() ? Long.compare(a.at(), b.at()) : Long.compare(a.order(), b.order()));
    private long now = 1_000_000;
    private long scheduled;

    @Override
    public long nowMillis() {
        return now;
    }

    @Override
    public void after(final long delayMillis, final Runnable work) {
        jobs.add(new Job(now + delayMillis, scheduled++, work));
    }

    /** Moves the clock forward, running every job that comes due on the way, in order. */
    void advance(final long millis) {
        long until = now + millis;
        while (!jobs.isEmpty() && jobs.peek().at() <= until) {
            Job job = jobs.poll();
            now = job.at();
            job.work().run();
        }
        now = until;
    }
}
