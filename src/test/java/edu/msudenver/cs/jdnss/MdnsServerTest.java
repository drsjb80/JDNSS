package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The receive loop, run against a fake link instead of a socket. */
public class MdnsServerTest {
    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);

    /** Hands out the packets (or failures) it was given, then reports the link closed. */
    private static final class FakeLink implements MdnsLink {
        private final Deque<Object> incoming = new ArrayDeque<>();

        @Override
        public Received receive() throws IOException {
            Object next = incoming.poll();
            if (next instanceof IOException failure) {
                throw failure;
            }
            return (Received) next;
        }

        @Override
        public void sendMulticast(final byte[] message) {
            throw new UnsupportedOperationException("the server only receives");
        }

        @Override
        public void sendUnicast(final byte[] message, final InetSocketAddress to) {
            throw new UnsupportedOperationException("the server only receives");
        }
    }

    private final FakeLink link = new FakeLink();
    private final List<MdnsLink.Received> handled = new ArrayList<>();
    private final List<Runnable> queued = new ArrayList<>();

    private static MdnsLink.Received packet(final int marker) {
        return new MdnsLink.Received(new byte[] {(byte) marker}, NEIGHBOR);
    }

    @Test
    public void eachPacketIsHandedToTheEventThreadInOrder() {
        link.incoming.add(packet(1));
        link.incoming.add(packet(2));

        // queued::add stands in for the event thread: nothing runs until
        // the test runs it, so we can see it wasn't run on this thread.
        new MdnsServer(link, queued::add, handled::add).run();
        Assert.assertTrue(handled.isEmpty());

        queued.forEach(Runnable::run);
        Assert.assertEquals(2, handled.size());
        Assert.assertEquals(1, handled.get(0).packet()[0]);
        Assert.assertEquals(2, handled.get(1).packet()[0]);
    }

    @Test
    public void oneFailedReceiveDoesntStopTheServer() {
        // A receive can fail for one packet (a network blip); the server
        // logs it and carries on with the next.
        link.incoming.add(new IOException("blip"));
        link.incoming.add(packet(1));

        new MdnsServer(link, Runnable::run, handled::add).run();

        Assert.assertEquals(1, handled.size());
    }

    @Test
    public void itStopsWhenTheLinkIsClosed() {
        new MdnsServer(link, Runnable::run, handled::add).run();

        Assert.assertTrue(handled.isEmpty());
    }
}
