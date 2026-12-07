package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.junit.After;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class UDPThreadTest {
    private Map<String, Zone> originalZones;

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(getBindZones());
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("other.com", new BindZone("other.com"));
    }

    @After
    public void tearDown() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.putAll(originalZones);
    }

    @Test
    public void runSendsReplyToOriginalAddressAndPort() throws Exception {
        DatagramSocket socket = mock(DatagramSocket.class);
        InetAddress address = InetAddress.getLoopbackAddress();

        UDPThread thread = new UDPThread(buildQueryPacket(), socket, 5300, address);
        thread.run();

        ArgumentCaptor<DatagramPacket> captor = ArgumentCaptor.forClass(DatagramPacket.class);
        verify(socket).send(captor.capture());

        DatagramPacket sent = captor.getValue();
        Assert.assertEquals(5300, sent.getPort());
        Assert.assertEquals(address, sent.getAddress());
        Assert.assertTrue(sent.getLength() > 0);
    }

    @Test
    public void runSwallowsSendIOException() throws Exception {
        DatagramSocket socket = mock(DatagramSocket.class);
        InetAddress address = InetAddress.getLoopbackAddress();

        IOException failure = new IOException("send failed");
        doThrow(failure).when(socket).send(org.mockito.ArgumentMatchers.any(DatagramPacket.class));

        try (CapturedLog log = CapturedLog.start()) {
            new UDPThread(buildQueryPacket(), socket, 5300, address).run();
            Assert.assertTrue(log.hasErrorCausedBy(failure));
        }
        verify(socket).send(org.mockito.ArgumentMatchers.any(DatagramPacket.class));
    }

    @Test
    public void anAnswerToSendAfterShutdownIsNotAnError() throws Exception {
        // The server closed its socket while this query was being answered:
        // nothing is wrong, so nothing should be logged as an error.
        DatagramSocket socket = mock(DatagramSocket.class);
        when(socket.isClosed()).thenReturn(true);
        doThrow(new java.net.SocketException("Socket closed"))
                .when(socket).send(org.mockito.ArgumentMatchers.any(DatagramPacket.class));

        try (CapturedLog log = CapturedLog.start()) {
            new UDPThread(buildQueryPacket(), socket, 5300, InetAddress.getLoopbackAddress()).run();
            Assert.assertFalse(log.hasError(""));
        }
    }

    @Test
    public void runSendsWhateverTheInjectedHandlerReturns() throws Exception {
        DatagramSocket socket = mock(DatagramSocket.class);
        InetAddress address = InetAddress.getLoopbackAddress();
        byte[] marker = {1, 2, 3, 4};
        InetAddress[] seenClient = new InetAddress[1];
        boolean[] seenUdp = new boolean[1];

        QueryHandler stub = (query, client, udp) -> {
            seenClient[0] = client;
            seenUdp[0] = udp;
            return marker;
        };

        new UDPThread(buildQueryPacket(), socket, 5300, address, stub).run();

        ArgumentCaptor<DatagramPacket> captor = ArgumentCaptor.forClass(DatagramPacket.class);
        verify(socket).send(captor.capture());
        Assert.assertArrayEquals(marker, captor.getValue().getData());
        Assert.assertEquals(address, seenClient[0]);
        Assert.assertTrue(seenUdp[0]);
    }

    @Test
    public void responsePacketsGetNoReply() throws Exception {
        DatagramSocket socket = mock(DatagramSocket.class);
        byte[] packet = buildQueryPacket();
        packet[2] |= (byte) 0x80; // QR: this is a response, not a query

        new UDPThread(packet, socket, 5300, InetAddress.getLoopbackAddress()).run();

        verify(socket, org.mockito.Mockito.never())
                .send(org.mockito.ArgumentMatchers.any(DatagramPacket.class));
    }

    @Test
    public void aFailingHandlerMeansServfailNotSilence() throws Exception {
        DatagramSocket socket = mock(DatagramSocket.class);
        QueryHandler broken = (query, client, udp) -> {
            throw new IllegalStateException("a bug");
        };
        byte[] packet = buildQueryPacket();

        try (CapturedLog log = CapturedLog.start()) {
            new UDPThread(packet, socket, 5300, InetAddress.getLoopbackAddress(), broken).run();
            Assert.assertTrue(log.hasError("Failed to answer a query"));
        }

        ArgumentCaptor<DatagramPacket> captor = ArgumentCaptor.forClass(DatagramPacket.class);
        verify(socket).send(captor.capture());
        DnsMessage reply = DnsMessage.parse(java.util.Arrays.copyOf(
                captor.getValue().getData(), captor.getValue().getLength()));
        Assert.assertEquals(2, reply.rcode()); // SERVFAIL
        Assert.assertEquals(((packet[0] & 0xff) << 8) | (packet[1] & 0xff), reply.id());
    }

    private static byte[] buildQueryPacket() {
        return new byte[] {
                (byte) 0x5f, (byte) 0x3e, (byte) 0x01, (byte) 0x20,
                (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
                (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
                (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
                (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
                (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
                (byte) 0x00, (byte) 0x01
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> getBindZones() throws Exception {
        Field bindZonesField = JDNSS.class.getDeclaredField("bindZones");
        bindZonesField.setAccessible(true);
        return (Map<String, Zone>) bindZonesField.get(null);
    }
}
