package com.opspilot.monitoring.healthcheck.execution;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboundDestinationPolicyTests {
    private final OutboundDestinationPolicy production = new OutboundDestinationPolicy(false, "");

    @Test
    void acceptsOnlyUnambiguousHttpUrlsWithoutCredentialsOrFragments() {
        var endpoint = OutboundEndpoint.parse("HTTPS://Probe.Example.test:8443/check?q=ready");
        assertThat(endpoint.host()).isEqualTo("probe.example.test");
        assertThat(endpoint.authority()).isEqualTo("probe.example.test:8443");
        assertThat(endpoint.requestTarget().toString()).isEqualTo("/check?q=ready");
        assertThat(endpoint.secure()).isTrue();
        for (String address : List.of("ftp://probe.example.test", "//probe.example.test", "http://127.0.0.1",
                "http://[::1]", "http://localhost", "http://probe.example.test:0", "http://probe.example.test:65536",
                "http://probe.example.test:", "http://user@probe.example.test", "http://probe.example.test/#part",
                "http://probe.example.test//ambiguous", "http://probe.example.test\\bad",
                "http://metadata.google.internal")) {
            assertThatThrownBy(() -> OutboundEndpoint.parse(address)).as(address)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsSpecialUseIpv4Ipv6AndMixedDnsAnswers() throws Exception {
        var endpoint = OutboundEndpoint.parse("http://probe.invalid/");
        var publicIpv4 = InetAddress.getByName("8.8.8.8");
        var publicIpv6 = InetAddress.getByName("2606:4700:4700::1111");
        assertThat(production.approve(endpoint, List.of(publicIpv6, publicIpv4)).getAddress()).isEqualTo(publicIpv6);
        for (String ip : List.of("0.0.0.0", "10.0.0.4", "100.64.0.1", "127.0.0.1", "169.254.169.254",
                "172.20.0.1", "192.0.0.3", "192.0.2.1", "192.168.0.1", "198.18.0.5", "198.51.100.1",
                "203.0.113.5", "224.0.0.1", "240.0.0.1", "::", "::1", "fc00::1", "fe80::1", "ff02::1",
                "64:ff9b::1", "2001::1", "2001:db8::1", "2002::1", "3fff::1")) {
            InetAddress blocked = InetAddress.getByName(ip);
            assertThatThrownBy(() -> production.approve(endpoint, List.of(publicIpv4, blocked))).as(ip)
                    .isInstanceOf(OutboundDestinationPolicy.Blocked.class);
        }
        var oversized = new ArrayList<InetAddress>();
        for (int i = 0; i < 33; i++)
            oversized.add(publicIpv4);
        assertThatThrownBy(() -> production.approve(endpoint, oversized))
                .isInstanceOf(OutboundDestinationPolicy.Blocked.class);
    }

    @Test
    void appliesIpv4RulesToExplicitMappedIpv6Addresses() throws Exception {
        var endpoint = OutboundEndpoint.parse("http://probe.invalid");
        byte[] mapped = new byte[16];
        mapped[10] = mapped[11] = (byte) 0xff;
        mapped[12] = 127;
        mapped[15] = 1;
        var loopback = Inet6Address.getByAddress(null, mapped, 0);
        assertThatThrownBy(() -> production.approve(endpoint, List.of(loopback)))
                .isInstanceOf(OutboundDestinationPolicy.Blocked.class);
        for (int i = 12; i < 16; i++)
            mapped[i] = 8;
        var publicAddress = Inet6Address.getByAddress(null, mapped, 0);
        assertThat(production.approve(endpoint, List.of(publicAddress)).getAddress().getHostAddress())
                .isEqualTo("8.8.8.8");
    }

    @Test
    void developmentExceptionsRequireExclusiveProfilesExactPortsAndLoopback() throws Exception {
        var environment = new MockEnvironment();
        environment.setDefaultProfiles("local-dev");
        assertThatThrownBy(() -> new OutboundDestinationPolicy(environment, "probe.invalid:8080"))
                .isInstanceOf(IllegalArgumentException.class);
        environment.setActiveProfiles("local-dev", "production");
        assertThatThrownBy(() -> new OutboundDestinationPolicy(environment, "probe.invalid:8080"))
                .isInstanceOf(IllegalArgumentException.class);
        environment.setActiveProfiles("test");
        var local = new OutboundDestinationPolicy(environment, "probe.invalid:8080");
        var loopback = InetAddress.getByName("127.0.0.1");
        var allowed = OutboundEndpoint.parse("http://probe.invalid:8080");
        assertThat(local.approve(allowed, List.of(loopback)).getHostString()).isEqualTo("probe.invalid");
        for (var denied : List.of(OutboundEndpoint.parse("http://probe.invalid:8081"),
                OutboundEndpoint.parse("http://other.invalid:8080"))) {
            assertThatThrownBy(() -> local.approve(denied, List.of(loopback)))
                    .isInstanceOf(OutboundDestinationPolicy.Blocked.class);
        }
        for (String ip : List.of("169.254.169.254", "fd00:ec2::254", "10.0.0.1", "8.8.8.8")) {
            var address = InetAddress.getByName(ip);
            assertThatThrownBy(() -> local.approve(allowed, List.of(address)))
                    .isInstanceOf(OutboundDestinationPolicy.Blocked.class);
        }
        assertThatThrownBy(() -> new OutboundDestinationPolicy(true, "metadata.google.internal:8080"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
