package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static org.mockito.Mockito.mock;

public class UDPTest {

    private static class ExitCalled extends RuntimeException {
    }

    // Some tests turn on "answer once and exit".  Each test starts with it
    // off and puts it back afterwards: a listener left in that mode calls
    // System.exit and ends the whole test run.
    private Object originalOnce;

    @Before
    public void startWithOnceOff() throws Exception {
        originalOnce = getJargField("once");
        setJargField("once", false);
    }

    @After
    public void restoreOnce() throws Exception {
        setJargField("once", originalOnce);
    }

    private static class TestUDP extends UDP {
        private final byte[] payload;
        private final boolean failFirstReceive;
        private int receiveCalls;
        private int submittedTasks;
        private boolean exited;

        TestUDP(final byte[] payload, final boolean failFirstReceive) {
            this.payload = payload;
            this.failFirstReceive = failFirstReceive;
            this.dsocket = mock(DatagramSocket.class);
        }

        @Override
        ExecutorService createThreadPool() {
            return mock(ExecutorService.class);
        }

        @Override
        void receivePacket(final DatagramPacket packet) throws IOException {
            receiveCalls++;
            if (failFirstReceive && receiveCalls == 1) {
                throw new IOException("first receive failed");
            }

            System.arraycopy(payload, 0, packet.getData(), 0, payload.length);
            packet.setLength(payload.length);
            packet.setAddress(InetAddress.getLoopbackAddress());
            packet.setPort(53);
        }

        @Override
        Future<?> submitPacketTask(final ExecutorService pool, final DatagramPacket packet) {
            submittedTasks++;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        void exitProcess(final int statusCode) {
            exited = true;
            throw new ExitCalled();
        }
    }

    // Test-level timeouts only turn a hang into a failure.
    @Test(timeout = 5000)
    public void aQueryOver512BytesIsReceivedWhole() throws Exception {
        // Our OPT record says we accept 1232 bytes over UDP, so a query
        // that size (here, one padded to 1000 bytes with the EDNS Padding
        // option, RFC 7830) must arrive whole, not cut off at 512.
        final int queryLength = 1000;
        byte[] start = new WireBytes().header(0x4242, 0, 1, 0, 0, 1)
                .name("test.com").u16(1).u16(1)
                .u8(0).u16(41).u16(1232).u32(0).toByteArray();
        int paddingLength = queryLength - start.length - 2 - 4; // RDLENGTH, option header
        byte[] query = new WireBytes().bytes(start).u16(4 + paddingLength)
                .u16(12).u16(paddingLength).bytes(new byte[paddingLength]).toByteArray();
        Assert.assertEquals(queryLength, query.length);

        CompletableFuture<Integer> seenLength = new CompletableFuture<>();
        QueryHandler recordLength = (received, client, udp) -> {
            seenLength.complete(received.getBuffer().length);
            return new byte[] {1};
        };
        UDP udp = new UDP(loopbackParts(0), recordLength);
        udp.start();
        try (DatagramSocket client = new DatagramSocket()) {
            client.send(new DatagramPacket(query, query.length,
                    InetAddress.getLoopbackAddress(), udp.dsocket.getLocalPort()));

            Assert.assertEquals(Integer.valueOf(queryLength), seenLength.get());
        } finally {
            udp.shutdown();
            udp.join();
        }
    }

    @Test
    public void runInOnceModeSubmitsTaskAndExits() throws Exception {
        setJargField("once", true);

        TestUDP udp = new TestUDP(new byte[] {1, 2, 3, 4}, false);

        Assert.assertThrows(ExitCalled.class, udp::run);
        Assert.assertEquals(1, udp.submittedTasks);
        Assert.assertTrue(udp.exited);
    }

    @Test
    public void runContinuesAfterReceiveExceptionThenExitsOnSuccess() throws Exception {
        setJargField("once", true);

        TestUDP udp = new TestUDP(new byte[] {5, 6, 7}, true);

        Assert.assertThrows(ExitCalled.class, udp::run);
        Assert.assertTrue(udp.receiveCalls >= 2);
        Assert.assertEquals(1, udp.submittedTasks);
        Assert.assertTrue(udp.exited);
    }

    // timeout only turns a hang into a failure; the code under test has none
    @Test(timeout = 5000)
    public void waitForCompletionReturnsWhenTaskFinishesOnAnotherThread() throws Exception {
        CompletableFuture<Void> future = new CompletableFuture<>();
        CountDownLatch waiterStarted = new CountDownLatch(1);
        UDP udp = new UDP();

        Thread waiter = new Thread(() -> {
            waiterStarted.countDown();
            udp.waitForCompletion(future);
        });
        waiter.start();
        waiterStarted.await();

        future.complete(null);
        waiter.join();

        Assert.assertFalse(waiter.isAlive());
    }

    // timeout only turns a hang into a failure; the code under test has none
    @Test(timeout = 5000)
    public void waitForCompletionDoesNotThrowWhenTaskFailed() {
        CompletableFuture<Void> future = new CompletableFuture<>();
        future.completeExceptionally(new IllegalStateException("task failed"));

        new UDP().waitForCompletion(future);
    }

    // timeout only turns a hang into a failure; the code under test has none
    @Test(timeout = 5000)
    public void waitForCompletionKeepsInterruptStatus() throws Exception {
        CompletableFuture<Void> neverDone = new CompletableFuture<>();
        boolean[] stillInterrupted = new boolean[1];
        UDP udp = new UDP();

        Thread waiter = new Thread(() -> {
            Thread.currentThread().interrupt();
            udp.waitForCompletion(neverDone);
            stillInterrupted[0] = Thread.currentThread().isInterrupted();
        });
        waiter.start();
        waiter.join();

        Assert.assertTrue(stillInterrupted[0]);
    }

    private static String[] loopbackParts(final int port) {
        return new String[] {"UDP", "127.0.0.1", Integer.toString(port)};
    }

    // timeout only turns a hang (the old busy loop) into a failure
    @Test(timeout = 5000)
    public void runReturnsInsteadOfSpinningOnceTheSocketIsClosed() throws Exception {
        UDP udp = new UDP(loopbackParts(0));
        udp.shutdown();

        udp.run(); // before the fix: receive() failed instantly, forever

        Assert.assertTrue(udp.dsocket.isClosed());
    }

    @Test(timeout = 5000)
    public void shutdownWakesAListenerBlockedInReceive() throws Exception {
        CountDownLatch receiving = new CountDownLatch(1);
        UDP udp = new UDP(loopbackParts(0)) {
            @Override
            void receivePacket(final DatagramPacket packet) throws IOException {
                receiving.countDown();
                super.receivePacket(packet);
            }
        };
        udp.start();
        receiving.await(); // the listener is about to block in receive()

        udp.shutdown();
        udp.join();

        Assert.assertFalse(udp.isAlive());
    }

    @Test
    public void constructorFailsWhenThePortIsAlreadyTaken() throws Exception {
        try (DatagramSocket taken = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            String[] parts = loopbackParts(taken.getLocalPort());

            UncheckedIOException e = Assert.assertThrows(UncheckedIOException.class,
                    () -> new UDP(parts));

            Assert.assertTrue(e.getMessage(),
                    e.getMessage().contains("127.0.0.1@" + taken.getLocalPort()));
        }
    }

    private static Object getJargField(final String fieldName) throws Exception {
        Field field = jdnssArgs.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(JDNSS.jargs);
    }

    private static void setJargField(final String fieldName, final Object value) throws Exception {
        Field field = jdnssArgs.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(JDNSS.jargs, value);
    }
}
