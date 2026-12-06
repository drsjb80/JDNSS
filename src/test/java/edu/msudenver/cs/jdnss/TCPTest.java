package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TCPTest {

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

    private static class TestTCP extends TCP {
        private int submittedTasks;
        private boolean exited;

        TestTCP(final ServerSocket serverSocket) {
            super(serverSocket, new AuthoritativeQueryHandler(), () -> mock(ExecutorService.class));
        }

        @Override
        ExecutorService createThreadPool() {
            return mock(ExecutorService.class);
        }

        @Override
        Future<?> submitSocketTask(final ExecutorService pool, final Socket socket) {
            submittedTasks++;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        void exitProcess(final int statusCode) {
            exited = true;
            throw new ExitCalled();
        }
    }

    @Test
    public void runReturnsWhenAcceptThrowsIOException() throws Exception {
        setJargField("once", false);

        ServerSocket serverSocket = mock(ServerSocket.class);
        when(serverSocket.accept()).thenThrow(new IOException("accept-failed"));

        TestTCP tcp = new TestTCP(serverSocket);
        tcp.run();

        Assert.assertEquals(0, tcp.submittedTasks);
        Assert.assertFalse(tcp.exited);
    }

    @Test
    public void runInOnceModeSubmitsTaskAndExits() throws Exception {
        setJargField("once", true);

        ServerSocket serverSocket = mock(ServerSocket.class);
        Socket socket = mock(Socket.class);
        when(serverSocket.accept()).thenReturn(socket);

        TestTCP tcp = new TestTCP(serverSocket);

        Assert.assertThrows(ExitCalled.class, tcp::run);
        Assert.assertEquals(1, tcp.submittedTasks);
        Assert.assertTrue(tcp.exited);
    }

    private static String[] loopbackParts(final int port) {
        return new String[] {"TCP", "127.0.0.1", Integer.toString(port)};
    }

    @Test
    public void listenBindsBeforeTheListenerThreadStarts() throws Exception {
        TCP tcp = TCP.listen(loopbackParts(0));
        try (Socket client = new Socket(InetAddress.getLoopbackAddress(), tcp.localPort())) {
            Assert.assertTrue(client.isConnected()); // the kernel queues it; no accept() needed
        } finally {
            tcp.shutdown();
        }
    }

    @Test
    public void listenFailsWhenThePortIsAlreadyTaken() throws Exception {
        try (ServerSocket taken = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            String[] parts = loopbackParts(taken.getLocalPort());

            UncheckedIOException e = Assert.assertThrows(UncheckedIOException.class,
                    () -> TCP.listen(parts));

            Assert.assertTrue(e.getMessage(),
                    e.getMessage().contains("TCP 127.0.0.1@" + taken.getLocalPort()));
        }
    }

    @Test
    public void listenRejectsAnUnknownListenerType() {
        UncheckedIOException e = Assert.assertThrows(UncheckedIOException.class,
                () -> TCP.listen(new String[] {"SCTP", "127.0.0.1", "0"}));

        Assert.assertTrue(e.getMessage(), e.getMessage().contains("SCTP"));
    }

    @Test(timeout = 5000) // only turns a hang into a failure
    public void shutdownStopsTheAcceptLoop() throws Exception {
        setJargField("once", false);
        TCP tcp = TCP.listen(loopbackParts(0));
        tcp.start();

        tcp.shutdown();
        tcp.join();

        Assert.assertFalse(tcp.isAlive());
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
