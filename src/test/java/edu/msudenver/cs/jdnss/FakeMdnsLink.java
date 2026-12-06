package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/** Records what is sent instead of sending it; "broken" makes every send fail. */
final class FakeMdnsLink implements MdnsLink {
    final List<byte[]> multicasts = new ArrayList<>();
    final List<byte[]> unicasts = new ArrayList<>();
    final List<InetSocketAddress> unicastsTo = new ArrayList<>();
    boolean broken;

    @Override
    public Received receive() {
        return null;
    }

    @Override
    public void sendMulticast(final byte[] message) throws IOException {
        if (broken) {
            throw new IOException("network down");
        }
        multicasts.add(message);
    }

    @Override
    public void sendUnicast(final byte[] message, final InetSocketAddress to) throws IOException {
        if (broken) {
            throw new IOException("network down");
        }
        unicasts.add(message);
        unicastsTo.add(to);
    }
}
