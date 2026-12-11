package com.yunchi.rc.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

@Component
public class ClientIpResolver {
    private final List<Network> trustedProxies;

    public ClientIpResolver(Environment environment) {
        String configured = environment.getProperty("RC_TRUSTED_PROXIES", "");
        this.trustedProxies = parseNetworks(configured);
    }

    public String resolve(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        InetAddress peer = parseAddress(remote);
        if (peer == null || !isTrusted(peer)) {
            return remote == null || remote.isBlank() ? "unknown" : remote;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded == null || forwarded.isBlank() || forwarded.length() > 2048) {
            return peer.getHostAddress();
        }
        String[] addresses = forwarded.split(",", -1);
        if (addresses.length > 16) {
            return peer.getHostAddress();
        }
        for (int i = addresses.length - 1; i >= 0; i--) {
            InetAddress candidate = parseAddress(addresses[i].trim());
            if (candidate == null) {
                return peer.getHostAddress();
            }
            if (!isTrusted(candidate)) {
                return candidate.getHostAddress();
            }
        }
        return peer.getHostAddress();
    }

    private boolean isTrusted(InetAddress address) {
        return trustedProxies.stream().anyMatch(network -> network.contains(address));
    }

    private static List<Network> parseNetworks(String configured) {
        if (configured == null || configured.isBlank()) {
            return List.of();
        }
        List<Network> networks = new ArrayList<>();
        for (String item : configured.split(",")) {
            String[] parts = item.trim().split("/", -1);
            InetAddress address = parseAddress(parts[0]);
            if (address == null) {
                throw new IllegalArgumentException("Invalid RC_TRUSTED_PROXIES address");
            }
            int bits = address.getAddress().length * 8;
            int prefix = bits;
            if (parts.length == 2) {
                try {
                    prefix = Integer.parseInt(parts[1]);
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("Invalid RC_TRUSTED_PROXIES prefix", ex);
                }
            } else if (parts.length != 1) {
                throw new IllegalArgumentException("Invalid RC_TRUSTED_PROXIES network");
            }
            if (prefix < 0 || prefix > bits) {
                throw new IllegalArgumentException("Invalid RC_TRUSTED_PROXIES prefix");
            }
            networks.add(new Network(address.getAddress(), prefix));
        }
        return List.copyOf(networks);
    }

    private static InetAddress parseAddress(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.indexOf(':') >= 0 ? parseIpv6(value) : parseIpv4(value);
    }

    private static InetAddress parseIpv4(String value) {
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty() || !parts[i].matches("[0-9]{1,3}")) {
                return null;
            }
            int octet = Integer.parseInt(parts[i]);
            if (octet > 255) {
                return null;
            }
            bytes[i] = (byte) octet;
        }
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private static InetAddress parseIpv6(String value) {
        if (!value.matches("[0-9A-Fa-f:.]+")) {
            return null;
        }
        String address = value;
        if (address.indexOf('.') >= 0) {
            int separator = address.lastIndexOf(':');
            if (separator < 0) {
                return null;
            }
            InetAddress ipv4 = parseIpv4(address.substring(separator + 1));
            if (ipv4 == null) {
                return null;
            }
            byte[] bytes = ipv4.getAddress();
            String suffix = Integer.toHexString((bytes[0] & 0xff) << 8 | bytes[1] & 0xff)
                    + ":" + Integer.toHexString((bytes[2] & 0xff) << 8 | bytes[3] & 0xff);
            address = address.substring(0, separator + 1) + suffix;
        }

        int compression = address.indexOf("::");
        if (compression >= 0 && address.indexOf("::", compression + 2) >= 0) {
            return null;
        }
        String leftPart = compression < 0 ? address : address.substring(0, compression);
        String rightPart = compression < 0 ? "" : address.substring(compression + 2);
        List<Integer> groups = new ArrayList<>(8);
        if (!appendIpv6Groups(groups, leftPart) || !appendIpv6Groups(groups, rightPart)) {
            return null;
        }
        int missing = 8 - groups.size();
        if ((compression < 0 && missing != 0) || (compression >= 0 && missing < 1)) {
            return null;
        }
        if (compression >= 0) {
            int leftCount = leftPart.isEmpty() ? 0 : leftPart.split(":", -1).length;
            groups.addAll(leftCount, java.util.Collections.nCopies(missing, 0));
        }
        byte[] bytes = new byte[16];
        for (int i = 0; i < groups.size(); i++) {
            bytes[i * 2] = (byte) (groups.get(i) >>> 8);
            bytes[i * 2 + 1] = (byte) (groups.get(i) & 0xff);
        }
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private static boolean appendIpv6Groups(List<Integer> groups, String part) {
        if (part.isEmpty()) {
            return true;
        }
        for (String group : part.split(":", -1)) {
            if (group.isEmpty() || group.length() > 4 || !group.matches("[0-9A-Fa-f]{1,4}")) {
                return false;
            }
            groups.add(Integer.parseInt(group, 16));
        }
        return true;
    }

    private record Network(byte[] address, int prefix) {
        boolean contains(InetAddress candidate) {
            byte[] other = candidate.getAddress();
            if (address.length != other.length) {
                return false;
            }
            int fullBytes = prefix / 8;
            int remainingBits = prefix % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != other[i]) {
                    return false;
                }
            }
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xff << (8 - remainingBits);
            return (address[fullBytes] & mask) == (other[fullBytes] & mask);
        }
    }
}
