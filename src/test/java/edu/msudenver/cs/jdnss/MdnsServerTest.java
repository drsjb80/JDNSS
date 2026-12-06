package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The receive-answer-send loop, run against a fake link instead of a socket. */
public class MdnsServerTest {
    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);

    /** Hands out the packets it was given, then reports the link closed; records what is sent. */
    private static final class FakeLink implements MdnsLink {
        private final Deque<Object> incoming = new ArrayDeque<>();
        private final List<byte[]> multicasts = new ArrayList<>();
        private final List<InetSocketAddress> unicastsTo = new ArrayList<>();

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
            multicasts.add(message);
        }

        @Override
        public void sendUnicast(final byte[] message, final InetSocketAddress to) {
            unicastsTo.add(to);
        }
    }

    private final FakeLink link = new FakeLink();
    private final MdnsServer server = new MdnsServer(link, new MdnsResponder(
            HostRecords.forHost("jdnss.local", List.of(IpLiteral.parse("192.168.1.50"))),
            address -> true));

    private static byte[] ask(final String name, final int qclass) {
        return new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name(name).u16(1).u16(qclass).toByteArray();
    }

    @Test
    public void aQueryForOurNameIsAnsweredToTheGroup() {
        link.incoming.add(new MdnsLink.Received(ask("jdnss.local", 1), NEIGHBOR));

        server.run();

        Assert.assertEquals(1, link.multicasts.size());
        Assert.assertTrue(link.unicastsTo.isEmpty());
    }

    @Test
    public void aQuQueryIsAnsweredToTheAsker() {
        link.incoming.add(new MdnsLink.Received(ask("jdnss.local", 0x8001), NEIGHBOR));

        server.run();

        Assert.assertEquals(List.of(NEIGHBOR), link.unicastsTo);
    }

    @Test
    public void otherNamesGetNothing() {
        link.incoming.add(new MdnsLink.Received(ask("printer.local", 1), NEIGHBOR));

        server.run();

        Assert.assertTrue(link.multicasts.isEmpty());
        Assert.assertTrue(link.unicastsTo.isEmpty());
    }

    @Test
    public void oneFailedPacketDoesntStopTheServer() {
        // A send or receive can fail for one packet (a network blip); the
        // server logs it and carries on with the next.
        link.incoming.add(new IOException("blip"));
        link.incoming.add(new MdnsLink.Received(ask("jdnss.local", 1), NEIGHBOR));

        server.run();

        Assert.assertEquals(1, link.multicasts.size());
    }
}
