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
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Talks to fake upstream servers on the loopback interface.  Test-level
 * timeouts only turn a hang into a failure.
 */
public class NetworkUpstreamTransportTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final byte[] QUERY = {0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 1};
    private static final byte[] GOOD_REPLY = {0x12, 0x34, (byte) 0x81, (byte) 0x80};
    private static final byte[] WRONG_REPLY = {0x55, 0x55, (byte) 0x81, (byte) 0x80};
    private static final Predicate<byte[]> STARTS_WITH_1234 =
            reply -> reply.length >= 2 && reply[0] == 0x12 && reply[1] == 0x34;

    @Test(timeout = 10000)
    public void udpReturnsTheMatchingReply() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture<byte[]> seen = CompletableFuture.supplyAsync(() -> {
                DatagramPacket query = receive(upstream);
                send(upstream, GOOD_REPLY, query);
                return Arrays.copyOf(query.getData(), query.getLength());
            });

            byte[] reply = new NetworkUpstreamTransport(2000)
                    .exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234);

            Assert.assertArrayEquals(GOOD_REPLY, reply);
            Assert.assertArrayEquals(QUERY, seen.get());
        }
    }

    @Test(timeout = 10000)
    public void udpIgnoresNonMatchingReplyAndKeepsWaiting() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                DatagramPacket query = receive(upstream);
                send(upstream, WRONG_REPLY, query);
                send(upstream, GOOD_REPLY, query);
            });

            byte[] reply = new NetworkUpstreamTransport(2000)
                    .exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234);

            Assert.assertArrayEquals(GOOD_REPLY, reply);
        }
    }

    @Test(timeout = 10000)
    public void udpDropsRepliesFromOtherSourcePorts() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK);
             DatagramSocket spoofer = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                DatagramPacket query = receive(upstream);
                // A forged reply that would otherwise match, from the wrong port.
                send(spoofer, GOOD_REPLY, query);
            });

            Assert.assertThrows(SocketTimeoutException.class, () ->
                    new NetworkUpstreamTransport(500)
                            .exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234));
        }
    }

    @Test(timeout = 10000)
    public void udpTimesOutWhenNobodyAnswers() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            long started = System.nanoTime();

            Assert.assertThrows(SocketTimeoutException.class, () ->
                    new NetworkUpstreamTransport(300)
                            .exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234));

            long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
            Assert.assertTrue("waited " + elapsedMillis + " ms", elapsedMillis >= 250);
        }
    }

    @Test(timeout = 10000)
    public void udpFloodOfWrongRepliesCannotExtendTheDeadline() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                DatagramPacket query = receive(upstream);
                for (int i = 0; i < 2000; i++) {
                    send(upstream, WRONG_REPLY, query);
                    pause(1);
                }
            });
            long started = System.nanoTime();

            Assert.assertThrows(SocketTimeoutException.class, () ->
                    new NetworkUpstreamTransport(300)
                            .exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234));

            long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
            Assert.assertTrue("waited " + elapsedMillis + " ms", elapsedMillis < 1500);
        }
    }

    @Test(timeout = 10000)
    public void usesADifferentSourcePortForEachQuery() throws Exception {
        try (DatagramSocket upstream = new DatagramSocket(0, LOOPBACK)) {
            CompletableFuture<int[]> ports = CompletableFuture.supplyAsync(() -> {
                int[] seen = new int[2];
                for (int i = 0; i < 2; i++) {
                    DatagramPacket query = receive(upstream);
                    seen[i] = query.getPort();
                    send(upstream, GOOD_REPLY, query);
                }
                return seen;
            });

            NetworkUpstreamTransport transport = new NetworkUpstreamTransport(2000);
            transport.exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234);
            transport.exchangeUdp(QUERY, address(upstream), STARTS_WITH_1234);

            int[] seen = ports.get();
            Assert.assertNotEquals(seen[0], seen[1]);
        }
    }

    @Test(timeout = 10000)
    public void tcpSendsLengthPrefixedQueryAndReadsReply() throws Exception {
        try (ServerSocket upstream = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture<byte[]> seen = CompletableFuture.supplyAsync(() -> {
                try (Socket connection = upstream.accept()) {
                    DataInputStream in = new DataInputStream(connection.getInputStream());
                    byte[] query = new byte[in.readUnsignedShort()];
                    in.readFully(query);
                    OutputStream out = connection.getOutputStream();
                    out.write(new byte[] {0, (byte) GOOD_REPLY.length});
                    out.write(GOOD_REPLY);
                    out.flush();
                    return query;
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

            byte[] reply = new NetworkUpstreamTransport(2000)
                    .exchangeTcp(QUERY, new InetSocketAddress(LOOPBACK, upstream.getLocalPort()));

            Assert.assertArrayEquals(GOOD_REPLY, reply);
            Assert.assertArrayEquals(QUERY, seen.get());
        }
    }

    @Test(timeout = 10000)
    public void tcpFailsWhenServerClosesEarly() throws Exception {
        try (ServerSocket upstream = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                try (Socket connection = upstream.accept()) {
                    connection.getOutputStream().write(new byte[] {0, 50, 1, 2});
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

            Assert.assertThrows(IOException.class, () -> new NetworkUpstreamTransport(2000)
                    .exchangeTcp(QUERY, new InetSocketAddress(LOOPBACK, upstream.getLocalPort())));
        }
    }

    @Test(timeout = 10000)
    public void tcpServerDrippingBytesCannotHoldUsPastTheDeadline() throws Exception {
        try (ServerSocket upstream = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture.runAsync(() -> {
                try (Socket connection = upstream.accept()) {
                    OutputStream out = connection.getOutputStream();
                    out.write(new byte[] {0, 100});
                    for (int i = 0; i < 100; i++) {
                        out.write(0);
                        out.flush();
                        pause(100);
                    }
                } catch (IOException e) {
                    // the client gave up and closed the connection: expected
                }
            });
            long started = System.nanoTime();

            Assert.assertThrows(SocketTimeoutException.class, () -> new NetworkUpstreamTransport(500)
                    .exchangeTcp(QUERY, new InetSocketAddress(LOOPBACK, upstream.getLocalPort())));

            long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
            Assert.assertTrue("waited " + elapsedMillis + " ms", elapsedMillis < 2000);
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonPositiveTimeout() {
        new NetworkUpstreamTransport(0);
    }

    private static InetSocketAddress address(final DatagramSocket socket) {
        return new InetSocketAddress(LOOPBACK, socket.getLocalPort());
    }

    private static DatagramPacket receive(final DatagramSocket socket) {
        try {
            DatagramPacket packet = new DatagramPacket(new byte[512], 512);
            socket.receive(packet);
            return packet;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(final DatagramSocket from, final byte[] data, final DatagramPacket to) {
        try {
            from.send(new DatagramPacket(data, data.length, to.getAddress(), to.getPort()));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void pause(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
