package edu.msudenver.cs.jdnss;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import org.junit.rules.ExternalResource;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What HTTPSTest and HTTPSJsonTest share: a fake exchange, and the live zones. */
final class HTTPSTestSupport {
    private HTTPSTestSupport() {
    }

    /**
     * Saves JDNSS's live zones before each test and puts them back after,
     * so a test can replace them freely.  Each test starts with one empty
     * zone, other.com.
     */
    static final class SavedZones extends ExternalResource {
        private Map<String, Zone> originalZones;

        @Override
        protected void before() throws Exception {
            originalZones = new HashMap<>(liveZones());
            liveZones().clear();
            liveZones().put("other.com", new BindZone("other.com"));
        }

        @Override
        protected void after() {
            try {
                liveZones().clear();
                liveZones().putAll(originalZones);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    static HttpExchange baseExchange(final String method, final URI uri,
                                     final InputStream requestBody) {
        HttpExchange exchange = mock(HttpExchange.class);
        Headers requestHeaders = new Headers();
        Headers responseHeaders = new Headers();

        when(exchange.getRequestMethod()).thenReturn(method);
        when(exchange.getRequestURI()).thenReturn(uri);
        when(exchange.getRequestBody()).thenReturn(requestBody);
        when(exchange.getRequestHeaders()).thenReturn(requestHeaders);
        when(exchange.getResponseHeaders()).thenReturn(responseHeaders);
        when(exchange.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 5300));

        return exchange;
    }

    static BindZone createZone(final String zoneName) {
        final BindZone zone = new BindZone(zoneName);
        zone.add(zoneName,
                new SOARR(zoneName, "ns1.test.com", "hostmaster.test.com",
                        1, 7200, 3600, 1209600, 3600, 3600));
        zone.add(zoneName, new ARR(zoneName, 3600, "192.168.1.2"));
        return zone;
    }

    // JDNSS keeps its zones in a private static map; the tests reach it
    // by reflection rather than widening it for their sake.
    @SuppressWarnings("unchecked")
    static Map<String, Zone> liveZones() throws ReflectiveOperationException {
        Field bindZonesField = JDNSS.class.getDeclaredField("bindZones");
        bindZonesField.setAccessible(true);
        return (Map<String, Zone>) bindZonesField.get(null);
    }
}
