package com.opspilot.monitoring.healthcheck.execution;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public final class OutboundDestinationPolicy {
    private static final int MAX_DNS_ANSWERS = 32;
    private final Set<HostPort> development;

    @Autowired
    public OutboundDestinationPolicy(Environment environment,
            @Value("${monitoring.checks.development-allowlist:}") String allowlist) {
        this(isDevelopment(environment.getActiveProfiles()), allowlist);
    }

    private static boolean isDevelopment(String[] activeProfiles) {
        return activeProfiles.length > 0
                && Arrays.stream(activeProfiles).allMatch(Set.of("local-dev", "test")::contains);
    }

    OutboundDestinationPolicy(boolean developmentEnabled, String allowlist) {
        if (!allowlist.isBlank() && !developmentEnabled) {
            throw new IllegalArgumentException(
                    "The health check allowlist requires an exclusive local-dev or test profile.");
        }
        Set<HostPort> entries = new HashSet<>();
        if (!allowlist.isBlank()) {
            for (String entry : allowlist.split(",", -1)) {
                String value = entry.strip();
                if (!value.matches("[A-Za-z0-9.-]+:[1-9][0-9]{0,4}")) {
                    throw new IllegalArgumentException(
                            "Health check allowlist entries must be exact DNS hosts and ports.");
                }
                var endpoint = OutboundEndpoint.parse("http://" + value);
                entries.add(new HostPort(endpoint.host(), endpoint.port()));
            }
        }
        development = Set.copyOf(entries);
    }

    InetSocketAddress approve(OutboundEndpoint endpoint, List<InetAddress> answers) throws UnknownHostException {
        if (answers.isEmpty())
            throw new UnknownHostException();
        if (answers.size() > MAX_DNS_ANSWERS)
            throw new Blocked();
        boolean local = development.contains(new HostPort(endpoint.host(), endpoint.port()));
        for (InetAddress answer : answers) {
            if (answer instanceof Inet6Address ipv6 && ipv6.getScopeId() != 0)
                throw new Blocked();
            byte[] address = unmap(answer.getAddress());
            // An allowlisted name is loopback-only, including when its DNS entry changes.
            if (local ? !loopback(address) : !globallyRoutable(address))
                throw new Blocked();
        }
        // Attach the original DNS name to the approved bytes without performing a
        // lookup.
        return new InetSocketAddress(InetAddress.getByAddress(endpoint.host(), unmap(answers.getFirst().getAddress())),
                endpoint.port());
    }

    private static boolean globallyRoutable(byte[] bytes) {
        if (bytes.length == 4) {
            int first = unsigned(bytes, 0), second = unsigned(bytes, 1), third = unsigned(bytes, 2);
            return !(first == 0 || first == 10 || first == 127 || first >= 224
                    || first == 100 && second >= 64 && second <= 127
                    || first == 169 && second == 254
                    || first == 172 && second >= 16 && second <= 31
                    || first == 192 && (second == 168 || second == 0 && (third == 0 || third == 2)
                            || second == 88 && third == 99)
                    || first == 198 && (second == 18 || second == 19 || second == 51 && third == 100)
                    || first == 203 && second == 0 && third == 113);
        }
        // Only global unicast, excluding IETF assignments, documentation and transition
        // ranges.
        int first = unsigned(bytes, 0), second = unsigned(bytes, 1), third = unsigned(bytes, 2);
        return (first & 0xe0) == 0x20
                && !(first == 0x20 && second == 1 && (third < 2 || third == 0x0d && unsigned(bytes, 3) == 0xb8))
                && !(first == 0x20 && second == 2)
                && !(first == 0x3f && second == 0xff && (third & 0xf0) == 0)
                && !(first == 0x3f && second == 0xfe);
    }

    private static byte[] unmap(byte[] address) {
        if (address.length == 16 && address[10] == (byte) 0xff && address[11] == (byte) 0xff) {
            for (int i = 0; i < 10; i++) {
                if (address[i] != 0)
                    return address;
            }
            return Arrays.copyOfRange(address, 12, 16);
        }
        return address;
    }

    private static boolean loopback(byte[] address) {
        if (address.length == 4)
            return unsigned(address, 0) == 127;
        for (int i = 0; i < 15; i++) {
            if (address[i] != 0)
                return false;
        }
        return address[15] == 1;
    }

    private static int unsigned(byte[] bytes, int index) {
        return Byte.toUnsignedInt(bytes[index]);
    }

    private record HostPort(String host, int port) {
    }

    static final class Blocked extends RuntimeException {
    }
}
