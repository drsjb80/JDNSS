package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

import org.apache.logging.log4j.Logger;

class UDPThread implements Runnable
{
    private final Logger logger = JDNSS.logger;

    private final DatagramSocket socket;
    private final int port;
    private final InetAddress address;
    private final byte[] packet;
    private final QueryHandler handler;

    /**
     * @param socket	the socket to respond through
     * @param packet	the query
     */
    public UDPThread(byte[] packet, DatagramSocket socket, int port,
        InetAddress address)
    {
        this(packet, socket, port, address, new AuthoritativeQueryHandler());
    }

    /**
     * @param socket	the socket to respond through
     * @param packet	the query
     * @param handler	decides what the response is
     */
    UDPThread(byte[] packet, DatagramSocket socket, int port,
        InetAddress address, QueryHandler handler)
    {
        this.packet = packet;
        this.socket = socket;
        this.port = port;
        this.address = address;
        this.handler = handler;

        /*
        if (socket instanceof MulticastSocket)
        {
            port = 5353;

            try
            {
                address = InetAddress.getByName("224.0.0.251");
            }
            catch (UnknownHostException uhe)
            {
                logger.catching(uhe);
                return;
            }
        }
        */
    }

    /**
     * The reply to send.  An unexpected failure is a bug in JDNSS: it is
     * logged, and the client gets SERVFAIL instead of waiting for a reply
     * that never comes.  (The thread pool would otherwise keep the
     * exception in a Future nobody reads, and it would vanish.)
     * AssertionError is caught too: with assertions on, one of our own
     * internal checks failing is just as much a bug.
     */
    private byte[] answer(final Query query) {
        try {
            query.parseQueries(address.toString());
            return handler.handle(query, address, true);
        } catch (RuntimeException | AssertionError e) {
            logger.error("Failed to answer a query from {}", address, e);
            return ResolverReply.headerOnly(query.getBuffer(), ErrorCodes.SERVFAIL.getCode());
        }
    }

    /**
     * make the response
     */
    public void run()
    {
        logger.traceEntry();

        Query query;
        try {
            query = new Query (packet);
        } catch (IllegalArgumentException e) {
            // Not a query (too short, or a response): no reply, on purpose.
            logger.debug("Ignoring packet from {}: {}", address, e.getMessage());
            return;
        }
        byte b[] = answer(query);

        DatagramPacket reply = new DatagramPacket(b, b.length, address, port);

        logger.trace("\n" + Utils.toString(reply.getData()));
        logger.trace(reply.getLength());
        logger.trace(reply.getOffset());
        logger.trace(reply.getAddress());
        logger.trace(reply.getPort());

        try
        {
            socket.send(reply);
        }
        catch (IOException e)
        {
            logger.catching(e);
        }
    }
}
