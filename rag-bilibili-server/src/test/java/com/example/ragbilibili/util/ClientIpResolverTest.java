package com.example.ragbilibili.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClientIpResolverTest {
    @Test
    void ignoresForwardedHeadersByDefaultAndForUntrustedPeers() {
        MockHttpServletRequest request = request("198.51.100.9", "1.1.1.1, 10.0.0.1");
        request.addHeader("X-Real-IP", "8.8.8.8");

        assertEquals("198.51.100.9", new ClientIpResolver("").resolve(request));
        assertEquals("198.51.100.9", new ClientIpResolver("10.0.0.0/8").resolve(request));
    }

    @Test
    void stripsTrustedProxiesFromRightAndStopsBeforeSpoofedPrefix() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8, 192.0.2.5");
        MockHttpServletRequest request = request("10.0.0.2", "1.1.1.1, 198.51.100.9, 10.0.0.1");

        assertEquals("198.51.100.9", resolver.resolve(request));
        assertEquals("203.0.113.2", resolver.resolve(request("192.0.2.5", "203.0.113.2")));
    }

    @Test
    void combinesForwardedHeaderLinesInWireOrder() {
        MockHttpServletRequest request = request("10.0.0.2", "1.1.1.1, 198.51.100.9");
        request.addHeader("X-Forwarded-For", "10.0.0.1");

        assertEquals("198.51.100.9", new ClientIpResolver("10.0.0.0/8").resolve(request));
    }

    @Test
    void rejectsBadForwardedChainsWithoutFallingBackToRealIp() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        for (String value : new String[]{"", "unknown", "example.com", "198.51.100.9:443",
                "[2001:db8::1]", "fe80::1%eth0", "198.51.100.9,", "::ffff:999.1.1.1",
                "1.1.1.1,".repeat(33), "1".repeat(2049)}) {
            MockHttpServletRequest request = request("10.0.0.2", value);
            request.addHeader("X-Real-IP", "8.8.8.8");
            assertEquals("10.0.0.2", resolver.resolve(request), value);
        }
    }

    @Test
    void acceptsRealIpOnlyForTrustedPeerWithoutForwardedFor() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        MockHttpServletRequest trusted = request("10.0.0.2", null);
        trusted.addHeader("X-Real-IP", "198.51.100.9");
        assertEquals("198.51.100.9", resolver.resolve(trusted));

        trusted.addHeader("X-Real-IP", "8.8.8.8");
        assertEquals("10.0.0.2", resolver.resolve(trusted));
    }

    @Test
    void normalizesIpv6AndMappedIpv4AndMatchesNonByteCidrBoundaries() {
        ClientIpResolver ipv4 = new ClientIpResolver("192.0.2.128/25");
        assertEquals("198.51.100.9", ipv4.resolve(request("::ffff:192.0.2.200", "198.51.100.9")));
        assertEquals("192.0.2.127", ipv4.resolve(request("192.0.2.127", "198.51.100.9")));

        ClientIpResolver ipv6 = new ClientIpResolver("2001:db8::/65");
        assertEquals("198.51.100.9", ipv6.resolve(request("2001:db8::1", "198.51.100.9")));
        assertEquals("2001:db8:0:0:8000:0:0:1", ipv6.resolve(request("2001:db8:0:0:8000::1", "198.51.100.9")));
    }

    @Test
    void invalidTrustedProxyConfigurationFailsImmediately() {
        for (String value : new String[]{"localhost", "10.0.0.0/33", "2001:db8::/129", "10.0.0.0/-1",
                "::ffff:10.0.0.0/104", "10.0.0.0/", "10.0.0.0/a"}) {
            assertThrows(IllegalArgumentException.class, () -> new ClientIpResolver(value), value);
        }
    }

    private static MockHttpServletRequest request(String peer, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
