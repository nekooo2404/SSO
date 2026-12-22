package vn.company.sso.worker;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.probe.AntiSsrfIpProbeService;
import vn.company.sso.worker.probe.CidrMatcher;
import vn.company.sso.worker.probe.DnsResolver;
import vn.company.sso.worker.probe.ProbeResult;
import vn.company.sso.worker.probe.ProbeTarget;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AntiSsrfIpProbeServiceTest {

    private CidrMatcher cidrMatcher;
    private WorkerProperties properties;

    @BeforeEach
    void setUp() {
        cidrMatcher = new CidrMatcher();
        properties = new WorkerProperties();
        properties.getProbe().setConnectTimeoutMs(2000);
        properties.getProbe().setReadTimeoutMs(2000);
        properties.getProbe().setMaxAttempts(3);
    }

    @Test
    void blocksLoopbackLinkLocalMetadataIpv4MappedAndMulticastAddresses() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failIfCalled = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Socket connector must never be called for blocked IP: " + ip);
        };

        List<String> blockedIps = List.of(
                "127.0.0.1",
                "::1",
                "169.254.169.254",
                "fe80::1",
                "::ffff:169.254.169.254",
                "::ffff:127.0.0.1",
                "224.0.0.1",
                "ff02::1",
                "0.0.0.0",
                "::"
        );

        for (String ipLiteral : blockedIps) {
            byte[] rawBytes = cidrMatcher.parseIpLiteral(ipLiteral);
            assertThat(cidrMatcher.findBlockedRangeReason(rawBytes))
                    .as("Raw IP literal %s must be blocked", ipLiteral)
                    .isPresent();

            InetAddress resolved = cidrMatcher.parseIpLiteralToInetAddress(ipLiteral);
            DnsResolver dnsResolver = fqdn -> List.of(resolved);
            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, failIfCalled);

            ProbeTarget target = new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "evil.corp.local",
                    List.of("10.20.30.0/24", "127.0.0.0/16", "169.254.0.0/16", "2001:db8:1::/48"),
                    443,
                    "/healthz",
                    0
            );

            ProbeResult result = service.probe(target);
            assertThat(result.passed())
                    .as("Probe must reject blocked resolved IP %s", ipLiteral)
                    .isFalse();
            assertThat(result.errorSummary())
                    .as("Error summary for %s should explain SSRF block", ipLiteral)
                    .containsIgnoringCase("blocked");
        }

        assertThat(connectorCalled.get()).isFalse();
    }

    @Test
    void blocksMixedDnsResolutionWhenAnyResolvedIpIsBlockedOrOutsideApprovedCidr() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failIfCalled = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Connector must not be called when any resolved IP fails validation");
        };

        InetAddress allowedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.15");
        InetAddress metadataIp = cidrMatcher.parseIpLiteralToInetAddress("169.254.169.254");
        DnsResolver mixedResolver = fqdn -> List.of(allowedIp, metadataIp);

        AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, mixedResolver, properties, failIfCalled);
        ProbeTarget target = new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "erp.corp.local",
                List.of("10.20.30.0/24"),
                8080,
                "/healthz",
                0
        );

        ProbeResult result = service.probe(target);
        assertThat(result.passed()).isFalse();
        assertThat(result.errorSummary()).containsIgnoringCase("blocked");
        assertThat(connectorCalled.get()).isFalse();
    }

    @Test
    void blocksResolvedIpOutsideApprovedServiceCidrs() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failIfCalled = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Connector must not be called for IP outside serviceCidrs");
        };

        InetAddress outsideIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.99.5");
        DnsResolver dnsResolver = fqdn -> List.of(outsideIp);
        AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, failIfCalled);

        ProbeTarget target = new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "crm.corp.local",
                List.of("10.20.30.0/24", "10.20.31.0/24"),
                8080,
                "/healthz",
                0
        );

        ProbeResult result = service.probe(target);
        assertThat(result.passed()).isFalse();
        assertThat(result.errorSummary()).containsIgnoringCase("CIDR");
        assertThat(connectorCalled.get()).isFalse();
    }

    @Test
    void rejectsOverBroadCidrsForIpv4AndIpv6() {
        assertThatThrownBy(() -> cidrMatcher.parseAndValidate("0.0.0.0/0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrMatcher.parseAndValidate("10.0.0.0/8"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrMatcher.parseAndValidate("192.168.0.0/15"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrMatcher.parseAndValidate("2001:db8::/32"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cidrMatcher.parseAndValidate("2001:db8::/47"))
                .isInstanceOf(IllegalArgumentException.class);

        DnsResolver dnsResolver = fqdn -> List.of(cidrMatcher.parseIpLiteralToInetAddress("10.20.30.5"));
        AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties);

        ProbeResult result = service.probe(new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "wide.corp.local",
                List.of("10.0.0.0/8"),
                8080,
                null,
                0
        ));
        assertThat(result.passed()).isFalse();
        assertThat(result.errorSummary()).containsIgnoringCase("CIDR");
    }

    @Test
    void cidrMatcherMatchesIpv4AndIpv6Accurately() {
        InetAddress ipv4Inside = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.254");
        InetAddress ipv4Outside = cidrMatcher.parseIpLiteralToInetAddress("10.20.31.1");
        InetAddress ipv4Boundary = cidrMatcher.parseIpLiteralToInetAddress("172.16.255.255");

        assertThat(cidrMatcher.matches(ipv4Inside, "10.20.30.0/24")).isTrue();
        assertThat(cidrMatcher.matches(ipv4Outside, "10.20.30.0/24")).isFalse();
        assertThat(cidrMatcher.matches(ipv4Boundary, "172.16.0.0/16")).isTrue();
        assertThat(cidrMatcher.matches(ipv4Inside, "10.20.30.254/32")).isTrue();
        assertThat(cidrMatcher.matches(ipv4Outside, "10.20.30.254/32")).isFalse();

        InetAddress ipv6Inside = cidrMatcher.parseIpLiteralToInetAddress("2001:db8:abcd:0012::42");
        InetAddress ipv6Outside = cidrMatcher.parseIpLiteralToInetAddress("2001:db8:abce::1");

        assertThat(cidrMatcher.matches(ipv6Inside, "2001:db8:abcd::/48")).isTrue();
        assertThat(cidrMatcher.matches(ipv6Outside, "2001:db8:abcd::/48")).isFalse();
        assertThat(cidrMatcher.matches(ipv6Inside, "2001:db8:abcd:12::/64")).isTrue();
        assertThat(cidrMatcher.matches(ipv4Inside, "2001:db8:abcd::/48")).isFalse();
        assertThat(cidrMatcher.matches(ipv6Inside, "10.20.30.0/24")).isFalse();
    }

    @Test
    void rejectsHttp302RedirectToMetadataEndpointWithoutFollowingLocation() throws Exception {
        String redirectResponse = "HTTP/1.1 302 Found\r\n"
                + "Location: http://169.254.169.254/latest/meta-data/\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            CountDownLatch requestReceived = new CountDownLatch(1);
            AtomicReference<String> receivedRequestLine = new AtomicReference<>();

            Thread serverThread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] buf = new byte[1024];
                    int read = client.getInputStream().read(buf);
                    if (read > 0) {
                        receivedRequestLine.set(new String(buf, 0, read, StandardCharsets.UTF_8));
                    }
                    requestReceived.countDown();
                    OutputStream out = client.getOutputStream();
                    out.write(redirectResponse.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (IOException ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.40");
            DnsResolver dnsResolver = fqdn -> List.of(validatedIp);
            AtomicReference<InetAddress> connectedIp = new AtomicReference<>();

            // Test-only pluggable transport routes the validated IP to our local ServerSocket
            // while keeping 100% of production anti-SSRF validation enabled.
            AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, connectTimeoutMs, readTimeoutMs) -> {
                connectedIp.set(ip);
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), connectTimeoutMs);
                socket.setSoTimeout(readTimeoutMs);
                return socket;
            };

            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, testConnector);
            ProbeTarget target = new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "redirect-evil.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    "/healthz",
                    0
            );

            ProbeResult result = service.probe(target);
            assertThat(requestReceived.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(connectedIp.get()).isEqualTo(validatedIp);
            assertThat(receivedRequestLine.get()).startsWith("GET /healthz HTTP/1.1\r\n");
            assertThat(receivedRequestLine.get()).contains("Host: redirect-evil.corp.local:8080\r\n");
            assertThat(result.passed()).isFalse();
            assertThat(result.errorSummary()).contains("302").containsIgnoringCase("redirect");
        }
    }

    @Test
    void passesWhenValidatedIpRespondsWithHttp200() throws Exception {
        String okResponse = "HTTP/1.1 200 OK\r\n"
                + "Content-Length: 2\r\n"
                + "Connection: close\r\n\r\nOK";

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] buf = new byte[1024];
                    client.getInputStream().read(buf);
                    OutputStream out = client.getOutputStream();
                    out.write(okResponse.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (IOException ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.41");
            DnsResolver dnsResolver = fqdn -> List.of(validatedIp);

            AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, connectTimeoutMs, readTimeoutMs) -> {
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), connectTimeoutMs);
                socket.setSoTimeout(readTimeoutMs);
                return socket;
            };

            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, testConnector);
            ProbeTarget target = new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "erp.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    "/actuator/health",
                    0
            );

            ProbeResult result = service.probe(target);
            assertThat(result.passed()).isTrue();
            assertThat(result.resolvedIp()).isEqualTo("10.20.30.41");
            assertThat(result.errorSummary()).isNull();
        }
    }

    @Test
    void rejectsCrlfInjectionInHealthPathAndPassesTcpOnlyProbeWithoutHealthPath() throws Exception {
        InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.42");
        DnsResolver dnsResolver = fqdn -> List.of(validatedIp);
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failIfCalled = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Connector must not be called for invalid healthPath");
        };

        AntiSsrfIpProbeService crlfService = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, failIfCalled);
        ProbeResult crlfResult = crlfService.probe(new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "erp.corp.local",
                List.of("10.20.30.0/24"),
                8080,
                "/healthz\r\nX-Injected: true",
                0
        ));
        assertThat(crlfResult.passed()).isFalse();
        assertThat(crlfResult.errorSummary()).containsIgnoringCase("healthPath");
        assertThat(connectorCalled.get()).isFalse();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            Thread acceptThread = new Thread(() -> {
                try (Socket ignored = server.accept()) {
                    // TCP handshake only
                } catch (IOException ignored) {
                }
            });
            acceptThread.setDaemon(true);
            acceptThread.start();

            AntiSsrfIpProbeService.ProbeSocketConnector tcpConnector = (ip, port, cto, rto) -> {
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), cto);
                socket.setSoTimeout(rto);
                return socket;
            };
            AntiSsrfIpProbeService tcpService = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, tcpConnector);
            ProbeResult tcpResult = tcpService.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "erp.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    null,
                    0
            ));
            assertThat(tcpResult.passed()).isTrue();
            assertThat(tcpResult.resolvedIp()).isEqualTo("10.20.30.42");
        }
    }

    @Test
    void rejectsHostileCarriageReturnFloodExceedingBoundedStatusLine() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] buf = new byte[1024];
                    client.getInputStream().read(buf);
                    OutputStream out = client.getOutputStream();
                    byte[] crChunk = new byte[1024];
                    java.util.Arrays.fill(crChunk, (byte) '\r');
                    for (int i = 0; i < 6; i++) {
                        out.write(crChunk);
                        out.flush();
                    }
                } catch (IOException ignored) {
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.43");
            DnsResolver dnsResolver = fqdn -> List.of(validatedIp);
            AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, connectTimeoutMs, readTimeoutMs) -> {
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), connectTimeoutMs);
                socket.setSoTimeout(readTimeoutMs);
                return socket;
            };

            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, testConnector);
            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "cr-flood.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    "/healthz",
                    0
            ));

            assertThat(result.passed()).isFalse();
            assertThat(result.errorSummary()).containsIgnoringCase("exceeded limit");
        }
    }

    @Test
    void rejectsInvalidTlsSniHostnamesWithoutThrowing() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failIfCalled = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Socket connector must not be called for invalid TLS SNI hostname");
        };

        InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.44");
        DnsResolver dnsResolver = fqdn -> List.of(validatedIp);
        AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(cidrMatcher, dnsResolver, properties, failIfCalled);

        List<String> invalidSniHostnames = List.of(
                "erp.company.vn.",
                "a".repeat(64) + ".company.vn"
        );

        for (String invalidFqdn : invalidSniHostnames) {
            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    invalidFqdn,
                    List.of("10.20.30.0/24"),
                    443,
                    "/healthz",
                    0
            ));
            assertThat(result.passed())
                    .as("Invalid SNI hostname %s must fail gracefully without throwing", invalidFqdn)
                    .isFalse();
            assertThat(result.errorSummary())
                    .containsIgnoringCase("SNI");
        }

        assertThat(connectorCalled.get()).isFalse();
    }
}
