package com.example.ragbilibili.util;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/** 只有直接连接来自已配置代理时才使用转发地址。 */
public final class ClientIpResolver {
    private static final int MAX_HEADER_LENGTH = 2048;
    private static final int MAX_PROXY_HOPS = 32;
    private final List<IpRange> trustedProxies;

    public ClientIpResolver(String trustedProxyConfig) {
        List<IpRange> ranges = new ArrayList<>();
        if (trustedProxyConfig != null && !trustedProxyConfig.isBlank()) {
            for (String entry : trustedProxyConfig.split(",", -1)) {
                ranges.add(IpRange.parse(entry.trim()));
            }
        }
        trustedProxies = List.copyOf(ranges);
    }

    public String resolve(HttpServletRequest request) {
        InetAddress peer = parseLiteral(request.getRemoteAddr());
        if (peer == null) {
            return "unknown";
        }
        String remoteAddress = peer.getHostAddress();
        if (!isTrusted(peer)) {
            return remoteAddress;
        }

        Enumeration<String> forwardedHeaders = request.getHeaders("X-Forwarded-For");
        if (forwardedHeaders != null && forwardedHeaders.hasMoreElements()) {
            List<InetAddress> chain = new ArrayList<>();
            int totalLength = 0;
            while (forwardedHeaders.hasMoreElements()) {
                String value = forwardedHeaders.nextElement();
                if (value == null || value.length() > MAX_HEADER_LENGTH - totalLength) {
                    return remoteAddress;
                }
                totalLength += value.length() + 1;
                for (String part : value.split(",", -1)) {
                    InetAddress address = parseLiteral(part.trim());
                    if (address == null || chain.size() == MAX_PROXY_HOPS) {
                        return remoteAddress;
                    }
                    chain.add(address);
                }
            }
            InetAddress client = peer;
            for (int i = chain.size() - 1; i >= 0 && isTrusted(client); i--) {
                client = chain.get(i);
            }
            return client.getHostAddress();
        }

        Enumeration<String> realIpHeaders = request.getHeaders("X-Real-IP");
        if (realIpHeaders != null && realIpHeaders.hasMoreElements()) {
            String value = realIpHeaders.nextElement();
            InetAddress address = value == null ? null : parseLiteral(value.trim());
            if (address != null && !realIpHeaders.hasMoreElements()) {
                return address.getHostAddress();
            }
        }
        return remoteAddress;
    }

    private boolean isTrusted(InetAddress address) {
        return trustedProxies.stream().anyMatch(range -> range.contains(address.getAddress()));
    }

    private static InetAddress parseLiteral(String value) {
        if (value == null || value.isEmpty() || value.length() > 45) {
            return null;
        }
        try {
            if (value.indexOf(':') >= 0) {
                // 先排除主机名、zone 和方括号，getByName 只接收 IPv6 字面量。
                if (!value.matches("[0-9a-fA-F:.]+") || value.indexOf(':') == value.lastIndexOf(':')) {
                    return null;
                }
                if (value.indexOf('.') >= 0 && parseIpv4(value.substring(value.lastIndexOf(':') + 1)) == null) {
                    return null;
                }
                return InetAddress.getByName(value);
            }
            byte[] address = parseIpv4(value);
            return address == null ? null : InetAddress.getByAddress(address);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static byte[] parseIpv4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return null;
            }
            int number = 0;
            for (int j = 0; j < part.length(); j++) {
                char digit = part.charAt(j);
                if (digit < '0' || digit > '9') {
                    return null;
                }
                number = number * 10 + digit - '0';
            }
            if (number > 255) {
                return null;
            }
            bytes[i] = (byte) number;
        }
        return bytes;
    }

    private record IpRange(byte[] network, int prefixLength) {
        private static IpRange parse(String value) {
            String[] parts = value.split("/", -1);
            InetAddress address = parseLiteral(parts[0]);
            if (address == null || parts.length > 2) {
                throw new IllegalArgumentException("auth.trusted-proxies 包含无效 IP/CIDR: " + value);
            }
            int bits = address.getAddress().length * 8;
            int prefix = bits;
            if (parts.length == 2) {
                if (!parts[1].matches("[0-9]{1,3}")
                        || (parts[0].contains(":") && bits == 32)) {
                    throw new IllegalArgumentException("auth.trusted-proxies 包含无效 CIDR: " + value);
                }
                prefix = Integer.parseInt(parts[1]);
                if (prefix > bits) {
                    throw new IllegalArgumentException("auth.trusted-proxies 包含无效 CIDR: " + value);
                }
            }
            return new IpRange(address.getAddress(), prefix);
        }

        private boolean contains(byte[] address) {
            if (address.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            int mask = 0xff << (8 - remainingBits);
            return remainingBits == 0 || (address[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
