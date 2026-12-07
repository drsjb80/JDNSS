package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TCPThreadTest {
    private Map<String, Zone> originalZones;

    private static final class ChunkedInputStream extends ByteArrayInputStream {
        private final int chunkSize;

        ChunkedInputStream(final byte[] buffer, final int chunkSize) {
            super(buffer);
            this.chunkSize = chunkSize;
        }

        @Override
        public synchronized int read(final byte[] buffer, final int offset, final int length) {
            return super.read(buffer, offset, Math.min(length, chunkSize));
        }
    }

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(getBindZones());
    }

    @org.junit.After
    public void tearDown() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.putAll(originalZones);
    }

    @Test
    public void runWritesLengthPrefixedResponse() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("other.com", new BindZone("other.com"));

        Socket socket = mock(Socket.class);
        byte[] packet = buildTcpQueryPacket();
        ByteArrayInputStream inputstream = new ByteArrayInputStream(packet);
        ByteArrayOutputStream outputstream = new ByteArrayOutputStream();

        when(socket.getInputStream()).thenReturn(inputstream);
        when(socket.getOutputStream()).thenReturn(outputstream);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());

        TCPThread tt = new TCPThread(socket);
        tt.run();

        byte[] written = outputstream.toByteArray();
        Assert.assertTrue(written.length > 2);

        int declaredLength = Utils.addThem(written[0], written[1]);
        Assert.assertEquals(written.length - 2, declaredLength);
        verify(socket).close();
    }

    @Test
    public void runReadsLengthAndQueryAcrossPartialTcpReads() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("other.com", new BindZone("other.com"));

        Socket socket = mock(Socket.class);
        byte[] packet = buildTcpQueryPacket();
        ChunkedInputStream inputstream = new ChunkedInputStream(packet, 1);
        ByteArrayOutputStream outputstream = new ByteArrayOutputStream();

        when(socket.getInputStream()).thenReturn(inputstream);
        when(socket.getOutputStream()).thenReturn(outputstream);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());

        TCPThread tt = new TCPThread(socket);
        tt.run();

        byte[] written = outputstream.toByteArray();
        Assert.assertTrue(written.length > 2);
        Assert.assertEquals(written.length - 2, Utils.addThem(written[0], written[1]));
        verify(socket).close();
    }

    @Test
    public void runWritesWhateverTheInjectedHandlerReturns() throws Exception {
        Socket socket = mock(Socket.class);
        ByteArrayOutputStream outputstream = new ByteArrayOutputStream();
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(buildTcpQueryPacket()));
        when(socket.getOutputStream()).thenReturn(outputstream);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());

        byte[] marker = {9, 8, 7};
        boolean[] seenUdp = {true};
        QueryHandler stub = (query, client, udp) -> {
            seenUdp[0] = udp;
            return marker;
        };

        new TCPThread(socket, stub).run();

        byte[] expected = {0, 3, 9, 8, 7}; // two-byte length prefix, then the marker
        Assert.assertArrayEquals(expected, outputstream.toByteArray());
        Assert.assertFalse("TCP responses are not size limited", seenUdp[0]);
    }

    @Test
    public void aFailingHandlerMeansServfailNotSilence() throws Exception {
        Socket socket = mock(Socket.class);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(buildTcpQueryPacket()));
        when(socket.getOutputStream()).thenReturn(out);
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());
        boolean[] handlerRan = {false};
        QueryHandler broken = (query, client, udp) -> {
            handlerRan[0] = true;
            throw new IllegalStateException("a bug");
        };

        try (CapturedLog log = CapturedLog.start()) {
            new TCPThread(socket, broken).run();
            Assert.assertTrue(log.hasError("Failed to answer a query"));
        }

        byte[] written = out.toByteArray();
        Assert.assertTrue("a length-prefixed reply was written", written.length > 2);
        DnsMessage reply = DnsMessage.parse(java.util.Arrays.copyOfRange(written, 2, written.length));
        Assert.assertEquals(2, reply.rcode()); // SERVFAIL
        Assert.assertTrue("the failure came from the handler", handlerRan[0]);
    }

    @Test
    public void runClosesTheSocketEvenWhenReadingFails() throws Exception {
        Socket socket = mock(Socket.class);
        IOException failure = new IOException("boom");
        when(socket.getInputStream()).thenThrow(failure);

        try (CapturedLog log = CapturedLog.start()) {
            new TCPThread(socket).run();
            Assert.assertTrue(log.hasErrorCausedBy(failure));
        }

        // Previously the socket leaked on any IOException.
        verify(socket).close();
    }

    @Test
    public void runClosesTheSocketWhenTheClientHangsUpEarly() throws Exception {
        Socket socket = mock(Socket.class);
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[] {0}));
        when(socket.getOutputStream()).thenReturn(new ByteArrayOutputStream());

        new TCPThread(socket).run();

        verify(socket).close();
    }

    @Test
    public void runSetsAReadTimeout() throws Exception {
        Socket socket = mock(Socket.class);
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(buildTcpQueryPacket()));
        when(socket.getOutputStream()).thenReturn(new ByteArrayOutputStream());
        when(socket.getInetAddress()).thenReturn(InetAddress.getLoopbackAddress());
        QueryHandler stub = (query, client, udp) -> new byte[] {1};

        new TCPThread(socket, stub, 5000).run();

        org.mockito.ArgumentCaptor<Integer> timeouts = org.mockito.ArgumentCaptor.forClass(Integer.class);
        verify(socket, org.mockito.Mockito.atLeastOnce()).setSoTimeout(timeouts.capture());
        for (int timeout : timeouts.getAllValues()) {
            Assert.assertTrue("timeout " + timeout, timeout > 0 && timeout <= 5000);
        }
    }

    // Test-level timeouts only turn a hang into a failure.
    @Test(timeout = 10000)
    public void idleClientIsDisconnectedAfterTheReadTimeout() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
            Socket accepted = listener.accept();
            long started = System.nanoTime();

            new TCPThread(accepted, (query, address, udp) -> new byte[] {1}, 300).run();

            long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
            Assert.assertTrue("waited " + elapsedMillis + " ms", elapsedMillis >= 250 && elapsedMillis < 2000);
            Assert.assertTrue(accepted.isClosed());
            Assert.assertEquals("client sees the connection closed", -1, client.getInputStream().read());
        }
    }

    @Test(timeout = 10000)
    public void clientDrippingBytesCannotStretchTheTimeout() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
            Socket accepted = listener.accept();
            Thread dripper = new Thread(() -> {
                try {
                    OutputStream out = client.getOutputStream();
                    out.write(new byte[] {0, 100}); // promise 100 bytes...
                    for (int i = 0; i < 100; i++) {  // ...then send one every 100 ms
                        out.write(0);
                        out.flush();
                        Thread.sleep(100);
                    }
                } catch (IOException | InterruptedException e) {
                    // the server hung up on us: expected
                }
            });
            dripper.start();
            long started = System.nanoTime();

            new TCPThread(accepted, (query, address, udp) -> new byte[] {1}, 500).run();

            long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
            Assert.assertTrue("waited " + elapsedMillis + " ms", elapsedMillis < 2000);
            Assert.assertTrue(accepted.isClosed());
            dripper.join();
        }
    }

    @Test(timeout = 10000)
    public void answersOverRealSockets() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
            Socket accepted = listener.accept();
            client.getOutputStream().write(buildTcpQueryPacket());

            new TCPThread(accepted, (query, address, udp) -> new byte[] {7, 7}, 2000).run();

            byte[] reply = client.getInputStream().readAllBytes();
            Assert.assertArrayEquals(new byte[] {0, 2, 7, 7}, reply);
        }
    }

    @Test
    public void responsePacketsGetNoReplyAndTheConnectionIsClosed() throws Exception {
        byte[] packet = buildTcpQueryPacket();
        packet[4] |= (byte) 0x80; // QR, just after the two-byte length
        Socket socket = mock(Socket.class);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(packet));
        when(socket.getOutputStream()).thenReturn(out);

        new TCPThread(socket).run();

        Assert.assertEquals(0, out.size());
        verify(socket).close();
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonPositiveTimeout() {
        new TCPThread(mock(Socket.class), (query, address, udp) -> new byte[0], 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> getBindZones() throws Exception {
        Field bindZonesField = JDNSS.class.getDeclaredField("bindZones");
        bindZonesField.setAccessible(true);
        return (Map<String, Zone>) bindZonesField.get(null);
    }

    private static byte[] buildTcpQueryPacket() {
        byte[] query = {(byte) 0x5f, (byte) 0x3e, (byte) 0x01
                , (byte) 0x20, (byte) 0x00, (byte) 0x01, (byte) 0x00
                , (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00
                , (byte) 0x00, (byte) 0x04, (byte) 0x74, (byte) 0x65
                , (byte) 0x73, (byte) 0x74, (byte) 0x03, (byte) 0x63
                , (byte) 0x6f, (byte) 0x6d, (byte) 0x00, (byte) 0x00
                , (byte) 0x01, (byte) 0x00, (byte) 0x01};

        byte[] packet = new byte[query.length + 2];
        packet[0] = Utils.getByte(query.length, 2);
        packet[1] = Utils.getByte(query.length, 1);
        System.arraycopy(query, 0, packet, 2, query.length);
        return packet;
    }
}
