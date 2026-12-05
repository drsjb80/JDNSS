package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Everything real except the upstream server: a client datagram goes
 * through UDPThread, RecursiveQueryHandler, Forwarder and
 * NetworkUpstreamTransport to a fake upstream on loopback, and the reply
 * comes back to the client socket.
 */
public class ResolverEndToEndTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final int TYPE_A = 1;
    private static final int CLASS_IN = 1;

    private static RecursiveQueryHandler handlerFor(final InetSocketAddress upstream) {
        ResolverArgs args = new ResolverArgs();
        args.forwarders = new String[] {"127.0.0.1@" + upstream.getPort()};
        args.upstreamTimeout = 2000;
        return JDNSSResolver.buildHandler(ResolverSettings.from(args));
    }

    /** Answers the upstream query it receives with one A record (or just TC). */
    private static byte[] upstreamAnswer(final byte[] query, final boolean truncated) {
        DnsMessage parsed;
        try {
            parsed = DnsMessage.parse(query);
        } catch (MalformedMessageException e) {
            throw new IllegalStateException(e);
        }
        DnsMessage.Question q = parsed.questions().get(0);
        WireBytes w = new WireBytes().header(parsed.id(), truncated ? 0x8380 : 0x8180,
                1, truncated ? 0 : 1, 0, 0).bytes(q.toBytes());
        if (!truncated) {
            w.bytes(q.name()).u16(TYPE_A).u16(CLASS_IN).u32(300).u16(4)
                    .u8(198).u8(51).u8(100).u8(7);
        }
        return w.toByteArray();
    }

    private static DnsMessage askThroughUdpThread(final RecursiveQueryHandler handler)
            throws Exception {
        byte[] clientQuery = new WireBytes().header(0x5151, 0x0100, 1, 0, 0, 0)
                .name("www.example.com").u16(TYPE_A).u16(CLASS_IN).toByteArray();

        try (DatagramSocket client = new DatagramSocket(0, LOOPBACK);
             DatagramSocket resolverSocket = new DatagramSocket(0, LOOPBACK)) {
            new UDPThread(clientQuery, resolverSocket, client.getLocalPort(), LOOPBACK, handler).run();

            DatagramPacket reply = new DatagramPacket(new byte[2048], 2048);
            client.setSoTimeout(5000); // only so a broken test fails instead of hanging
            client.receive(reply);
            return DnsMessage.parse(Arrays.copyOf(reply.getData(), reply.getLength()));
        }
    }

    @Test(timeout = 15000)
    public void clientGetsTheUpstreamAnswer() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                try {
                    DatagramPacket query = new DatagramPacket(new byte[512], 512);
                    upstream.receive(query);
                    byte[] answer = upstreamAnswer(
                            Arrays.copyOf(query.getData(), query.getLength()), false);
                    upstream.send(new DatagramPacket(answer, answer.length,
                            query.getAddress(), query.getPort()));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

            DnsMessage reply = askThroughUdpThread(
                    handlerFor(new InetSocketAddress(LOOPBACK, upstream.getLocalPort())));

            Assert.assertEquals(0x5151, reply.id());
            Assert.assertEquals(0, reply.rcode());
            Assert.assertTrue(reply.isRecursionAvailable());
            Assert.assertEquals(1, reply.answers().size());
            Assert.assertArrayEquals(new byte[] {(byte) 198, 51, 100, 7},
                    reply.answers().get(0).rdata());
        }
    }

    @Test(timeout = 15000)
    public void truncatedUpstreamReplyIsRetriedOverTcp() throws Exception {
        // Same port number for UDP and TCP, as a real server would have.
        try (ServerSocket upstreamTcp = new ServerSocket(0, 1, LOOPBACK);
             DatagramSocket upstreamUdp = new DatagramSocket(upstreamTcp.getLocalPort(), LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                try {
                    DatagramPacket query = new DatagramPacket(new byte[512], 512);
                    upstreamUdp.receive(query);
                    byte[] tc = upstreamAnswer(Arrays.copyOf(query.getData(), query.getLength()), true);
                    upstreamUdp.send(new DatagramPacket(tc, tc.length, query.getAddress(), query.getPort()));

                    try (Socket connection = upstreamTcp.accept()) {
                        DataInputStream in = new DataInputStream(connection.getInputStream());
                        byte[] tcpQuery = new byte[in.readUnsignedShort()];
                        in.readFully(tcpQuery);
                        byte[] answer = upstreamAnswer(tcpQuery, false);
                        OutputStream out = connection.getOutputStream();
                        out.write(new byte[] {(byte) (answer.length >> 8), (byte) answer.length});
                        out.write(answer);
                        out.flush();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

            DnsMessage reply = askThroughUdpThread(
                    handlerFor(new InetSocketAddress(LOOPBACK, upstreamTcp.getLocalPort())));

            Assert.assertFalse(reply.isTruncated());
            Assert.assertEquals(1, reply.answers().size());
        }
    }

    @Test(timeout = 15000)
    public void silentUpstreamMeansServfail() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            ResolverArgs args = new ResolverArgs();
            args.forwarders = new String[] {"127.0.0.1@" + upstream.getLocalPort()};
            args.upstreamTimeout = 300;
            RecursiveQueryHandler handler = JDNSSResolver.buildHandler(ResolverSettings.from(args));

            DnsMessage reply = askThroughUdpThread(handler);

            Assert.assertEquals(2, reply.rcode());
        }
    }

    @Test
    public void buildHandlerWorksWithAnOpenAllowList() {
        ResolverArgs args = new ResolverArgs();
        args.forwarders = new String[] {"9.9.9.9"};
        args.allow = new String[] {"0.0.0.0/0"};

        Assert.assertNotNull(JDNSSResolver.buildHandler(ResolverSettings.from(args)));
        Assert.assertEquals(List.of(new InetSocketAddress(IpLiteral.parse("9.9.9.9"), 53)),
                ResolverSettings.from(args).forwarders());
    }
}
