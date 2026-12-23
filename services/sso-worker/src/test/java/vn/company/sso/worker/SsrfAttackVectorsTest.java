package vn.company.sso.worker;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.observability.WorkerMetrics;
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
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Comprehensive SSRF & network bypass attack suite covering all 10 vectors
 * against {@link AntiSsrfIpProbeService}, {@link CidrMatcher}, and {@link WorkerMetrics}.
 */
class SsrfAttackVectorsTest {

    private CidrMatcher cidrMatcher;
    private WorkerProperties properties;
    private SimpleMeterRegistry meterRegistry;
    private WorkerMetrics workerMetrics;

    @BeforeEach
    void setUp() {
        cidrMatcher = new CidrMatcher();
        properties = new WorkerProperties();
        properties.getProbe().setConnectTimeoutMs(2000);
        properties.getProbe().setReadTimeoutMs(2000);
        properties.getProbe().setMaxAttempts(3);
        meterRegistry = new SimpleMeterRegistry();
        workerMetrics = new WorkerMetrics(meterRegistry);
    }

    // Vector 1: IPv4 loopback (127.0.0.1, 127.0.0.2, 127.255.255.254) -> FAILED (SSRF blocked)
    @Test
    void vector01_ipv4LoopbackAddressesBlocked() {
        assertAllIpsBlocked(
                List.of("127.0.0.1", "127.0.0.2", "127.255.255.254"),
                List.of("127.0.0.0/16", "127.255.0.0/16"),
                "loopback"
        );
    }

    // Vector 2: Unspecified (0.0.0.0, ::) -> FAILED
    @Test
    void vector02_unspecifiedAddressesBlocked() {
        assertAllIpsBlocked(
                List.of("0.0.0.0", "::"),
                List.of("0.0.0.0/16", "::/48"),
                "unspecified"
        );
    }

    // Vector 3: Cloud metadata (169.254.169.254, 169.254.170.2, fe80::1) -> FAILED
    @Test
    void vector03_cloudMetadataAndLinkLocalAddressesBlocked() {
        assertAllIpsBlocked(
                List.of("169.254.169.254", "169.254.170.2", "fe80::1"),
                List.of("169.254.0.0/16", "fe80::/48"),
                "metadata"
        );
    }

    // Vector 4: IPv6 loopback (::1), ULA (fc00::1, fd12:3456::1), multicast (224.0.0.1, ff02::1) -> FAILED
    @Test
    void vector04_ipv6LoopbackUlaAndMulticastBlocked() {
        assertAllIpsBlocked(
                List.of("::1", "fc00::1", "fd12:3456::1", "224.0.0.1", "ff02::1"),
                List.of("::1/128", "fc00::/48", "fd12:3456::/48", "224.0.0.0/16", "ff02::/48"),
                "blocked"
        );
    }

    // Vector 5: IPv4-mapped IPv6 bypass (::ffff:127.0.0.1, ::ffff:169.254.169.254) -> FAILED
    @Test
    void vector05_ipv4MappedIpv6BypassBlocked() {
        assertAllIpsBlocked(
                List.of("::ffff:127.0.0.1", "::ffff:169.254.169.254", "::ffff:100.64.0.1", "::ffff:240.0.0.1"),
                List.of(
                        "127.0.0.0/16", "169.254.0.0/16", "100.64.0.0/16", "240.0.0.0/16",
                        "::ffff:127.0.0.0/112", "::ffff:169.254.0.0/112",
                        "::ffff:100.64.0.0/112", "::ffff:240.0.0.0/112"
                ),
                "ipv4-mapped"
        );
    }

    // Vector 5b: CGNAT (100.64.0.0/10), reserved/broadcast (240.0.0.0/4), and ALL ::/96 IPv4-compatible IPv6 -> FAILED
    @Test
    void vector05b_cgnatReservedAndAllIpv4CompatibleIpv6Blocked() {
        assertAllIpsBlocked(
                List.of("100.64.0.1", "100.127.255.254", "240.0.0.1", "255.255.255.254", "::8.8.8.8", "::127.0.0.1"),
                List.of("100.64.0.0/16", "100.127.0.0/16", "240.0.0.0/16", "255.255.0.0/16", "::/96"),
                "blocked"
        );
    }

    // Vector 6: Private RFC1918 outside approved CIDR (10.0.0.5, 172.16.0.5, 192.168.1.5) -> FAILED
    @Test
    void vector06_privateRfc1918OutsideApprovedCidrBlocked() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failConnector = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Connector must never be called for IP outside approved CIDR");
        };

        List<String> outsideIps = List.of("10.0.0.5", "172.16.0.5", "192.168.1.5");
        double before = workerMetrics.getSsrfBlockedCount();

        for (String ipLiteral : outsideIps) {
            InetAddress resolved = cidrMatcher.parseIpLiteralToInetAddress(ipLiteral);
            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                    cidrMatcher, fqdn -> List.of(resolved), properties, failConnector, workerMetrics
            );
            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "internal.corp.local",
                    List.of("10.99.0.0/24"),
                    8080,
                    "/health",
                    0
            ));
            assertThat(result.passed()).as("Outside CIDR IP %s must fail", ipLiteral).isFalse();
            assertThat(result.errorSummary()).containsIgnoringCase("outside approved service CIDRs");
        }

        assertThat(connectorCalled.get()).isFalse();
        assertThat(workerMetrics.getSsrfBlockedCount()).isEqualTo(before + outsideIps.size());
    }

    // Vector 7: DNS rebinding / multi-A record (1 approved IP + 1 metadata IP 169.254.169.254) -> whole probe FAILED
    @Test
    void vector07_dnsRebindingMultiARecordWithMetadataIpFailsWholeProbe() {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failConnector = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Connector must not be called when ANY DNS A record is blocked");
        };

        InetAddress approved = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.10");
        InetAddress metadata = cidrMatcher.parseIpLiteralToInetAddress("169.254.169.254");
        DnsResolver multiAResolver = fqdn -> List.of(approved, metadata);

        double before = workerMetrics.getSsrfBlockedCount();
        AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                cidrMatcher, multiAResolver, properties, failConnector, workerMetrics
        );

        ProbeResult result = service.probe(new ProbeTarget(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "rebind.corp.local",
                List.of("10.20.30.0/24"),
                8080,
                "/health",
                0
        ));

        assertThat(result.passed()).isFalse();
        assertThat(result.errorSummary()).containsIgnoringCase("blocked");
        assertThat(connectorCalled.get()).isFalse();
        assertThat(workerMetrics.getSsrfBlockedCount()).isEqualTo(before + 1.0);
    }

    // Vector 8: HTTP 301/302/307 redirect to http://169.254.169.254/latest/meta-data/ -> NOT followed, probe FAILED
    @Test
    void vector08_http301_302_307RedirectsToMetadataRejectedAndNotFollowed() throws Exception {
        List<Integer> redirectCodes = List.of(301, 302, 307);
        double before = workerMetrics.getSsrfBlockedCount();

        for (int statusCode : redirectCodes) {
            String response = "HTTP/1.1 " + statusCode + " Redirect\r\n"
                    + "Location: http://169.254.169.254/latest/meta-data/\r\n"
                    + "Content-Length: 0\r\n"
                    + "Connection: close\r\n\r\n";

            AtomicInteger connectionCount = new AtomicInteger(0);
            try (ServerSocket server = new ServerSocket(0, 2, InetAddress.getLoopbackAddress())) {
                int localPort = server.getLocalPort();
                Thread serverThread = new Thread(() -> {
                    try (Socket client = server.accept()) {
                        byte[] buf = new byte[1024];
                        client.getInputStream().read(buf);
                        OutputStream out = client.getOutputStream();
                        out.write(response.getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    } catch (IOException ignored) {
                    }
                });
                serverThread.setDaemon(true);
                serverThread.start();

                InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.50");
                AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, cto, rto) -> {
                    connectionCount.incrementAndGet();
                    Socket s = new Socket();
                    s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), cto);
                    s.setSoTimeout(rto);
                    return s;
                };

                AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                        cidrMatcher, fqdn -> List.of(validatedIp), properties, testConnector, workerMetrics
                );

                ProbeResult result = service.probe(new ProbeTarget(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "redirect-" + statusCode + ".corp.local",
                        List.of("10.20.30.0/24"),
                        8080,
                        "/health",
                        0
                ));

                assertThat(result.passed()).as("HTTP %d redirect must FAIL probe", statusCode).isFalse();
                assertThat(result.errorSummary())
                        .contains(String.valueOf(statusCode))
                        .containsIgnoringCase("redirect");
                assertThat(connectionCount.get())
                        .as("Redirect %d must NEVER trigger a second outbound connection", statusCode)
                        .isEqualTo(1);
            }
        }

        assertThat(workerMetrics.getSsrfBlockedCount()).isEqualTo(before + redirectCodes.size());
    }

    // Vector 9: Oversized HTTP response (> 64 KiB streaming attack) -> bounded read stops safely without OOM
    @Test
    void vector09_oversizedStreamingResponseDoesNotOomAndBoundsRead() throws Exception {
        // 9a. Oversized streaming response WITHOUT newline (> 64 KiB) -> aborts at 4 KiB status-line cap with FAILED
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            CountDownLatch serverDone = new CountDownLatch(1);
            AtomicInteger bytesAttempted = new AtomicInteger(0);

            Thread floodServer = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] reqBuf = new byte[1024];
                    client.getInputStream().read(reqBuf);
                    OutputStream out = client.getOutputStream();
                    byte[] chunk = new byte[4096];
                    Arrays.fill(chunk, (byte) 'A');
                    // Attempt to stream 128 KiB (> 64 KiB) with no CRLF
                    for (int i = 0; i < 32; i++) {
                        out.write(chunk);
                        out.flush();
                        bytesAttempted.addAndGet(chunk.length);
                    }
                } catch (IOException ignored) {
                    // Expected once probe closes socket after hitting 4 KiB cap
                } finally {
                    serverDone.countDown();
                }
            });
            floodServer.setDaemon(true);
            floodServer.start();

            InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.60");
            AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, cto, rto) -> {
                Socket s = new Socket();
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), cto);
                s.setSoTimeout(rto);
                return s;
            };

            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                    cidrMatcher, fqdn -> List.of(validatedIp), properties, testConnector, workerMetrics
            );

            long startMs = System.currentTimeMillis();
            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "stream-attack.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    "/health",
                    0
            ));
            long elapsedMs = System.currentTimeMillis() - startMs;

            assertThat(result.passed()).isFalse();
            assertThat(result.errorSummary()).containsIgnoringCase("exceeded limit");
            assertThat(elapsedMs).isLessThan(2000L);
            assertThat(serverDone.await(3, TimeUnit.SECONDS)).isTrue();
        }

        // 9b. Valid 200 status line followed by > 64 KiB streaming body -> probe stops after status line without buffering body
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            int localPort = server.getLocalPort();
            Thread bodyFloodServer = new Thread(() -> {
                try (Socket client = server.accept()) {
                    byte[] reqBuf = new byte[1024];
                    client.getInputStream().read(reqBuf);
                    OutputStream out = client.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 524288\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    byte[] chunk = new byte[8192];
                    Arrays.fill(chunk, (byte) 'B');
                    for (int i = 0; i < 64; i++) {
                        out.write(chunk);
                        out.flush();
                    }
                } catch (IOException ignored) {
                    // Expected when client closes socket immediately after status line
                }
            });
            bodyFloodServer.setDaemon(true);
            bodyFloodServer.start();

            InetAddress validatedIp = cidrMatcher.parseIpLiteralToInetAddress("10.20.30.61");
            AntiSsrfIpProbeService.ProbeSocketConnector testConnector = (ip, port, cto, rto) -> {
                Socket s = new Socket();
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), localPort), cto);
                s.setSoTimeout(rto);
                return s;
            };

            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                    cidrMatcher, fqdn -> List.of(validatedIp), properties, testConnector, workerMetrics
            );

            long startMs = System.currentTimeMillis();
            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "body-stream.corp.local",
                    List.of("10.20.30.0/24"),
                    8080,
                    "/health",
                    0
            ));
            long elapsedMs = System.currentTimeMillis() - startMs;

            assertThat(result.passed()).isTrue();
            assertThat(elapsedMs).isLessThan(2000L);
        }
    }

    // Vector 10: Verify WorkerMetrics (sso_probe_ssrf_blocked) increments on blocked targets
    @Test
    void vector10_workerMetricsIncrementsSsrfBlockedCounterOnAllBlockedTargets() {
        assertThat(meterRegistry.get("sso_probe_ssrf_blocked").counter().count()).isEqualTo(0.0);

        List<String> targets = List.of("127.0.0.1", "169.254.169.254", "::1", "fc00::1");
        for (String ipLiteral : targets) {
            InetAddress resolved = cidrMatcher.parseIpLiteralToInetAddress(ipLiteral);
            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                    cidrMatcher, fqdn -> List.of(resolved), properties,
                    (ip, port, cto, rto) -> {
                        throw new AssertionError("Should not connect");
                    },
                    workerMetrics
            );
            ProbeResult res = service.probe(new ProbeTarget(
                    UUID.randomUUID(), UUID.randomUUID(), "ssrf.corp.local",
                    List.of("10.20.30.0/24"), 443, "/health", 0
            ));
            assertThat(res.passed()).isFalse();
        }

        assertThat(workerMetrics.getSsrfBlockedCount()).isEqualTo((double) targets.size());
        assertThat(meterRegistry.get("sso_probe_ssrf_blocked").counter().count()).isEqualTo((double) targets.size());
    }

    private void assertAllIpsBlocked(List<String> blockedIps, List<String> serviceCidrs, String expectedDetail) {
        AtomicBoolean connectorCalled = new AtomicBoolean(false);
        AntiSsrfIpProbeService.ProbeSocketConnector failConnector = (ip, port, cto, rto) -> {
            connectorCalled.set(true);
            throw new AssertionError("Socket connector MUST NOT be called for blocked IP " + ip);
        };

        double beforeCount = workerMetrics.getSsrfBlockedCount();

        for (String ipLiteral : blockedIps) {
            byte[] raw = cidrMatcher.parseIpLiteral(ipLiteral);
            assertThat(cidrMatcher.findBlockedRangeReason(raw))
                    .as("CidrMatcher must classify %s as blocked SSRF range", ipLiteral)
                    .isPresent();

            InetAddress resolved = cidrMatcher.parseIpLiteralToInetAddress(ipLiteral);
            AntiSsrfIpProbeService service = new AntiSsrfIpProbeService(
                    cidrMatcher, fqdn -> List.of(resolved), properties, failConnector, workerMetrics
            );

            ProbeResult result = service.probe(new ProbeTarget(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "attacker.corp.local",
                    serviceCidrs,
                    443,
                    "/health",
                    0
            ));

            assertThat(result.passed()).as("Probe must reject blocked IP %s", ipLiteral).isFalse();
            assertThat(result.errorSummary())
                    .as("Probe error for %s should explain SSRF block (%s)", ipLiteral, expectedDetail)
                    .containsIgnoringCase("blocked");
        }

        assertThat(connectorCalled.get()).isFalse();
        assertThat(workerMetrics.getSsrfBlockedCount()).isEqualTo(beforeCount + blockedIps.size());
    }
}
