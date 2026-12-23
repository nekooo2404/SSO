package vn.company.sso.worker.probe;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vn.company.sso.worker.config.WorkerProperties;
import vn.company.sso.worker.observability.WorkerMetrics;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class AntiSsrfIpProbeService {

    private static final int MAX_STATUS_LINE_BYTES = 4096;
    private static final int MAX_ERROR_LENGTH = 500;
    private static final Pattern HTTP_STATUS_PATTERN = Pattern.compile("^HTTP/1\\.[01]\\s+(\\d{3})(?:\\s.*)?$");

    @FunctionalInterface
    public interface ProbeSocketConnector {
        Socket connect(InetAddress validatedIp, int port, int connectTimeoutMs, int readTimeoutMs) throws IOException;
    }

    private final CidrMatcher cidrMatcher;
    private final DnsResolver dnsResolver;
    private final WorkerProperties properties;
    private final ProbeSocketConnector socketConnector;
    private final WorkerMetrics workerMetrics;

    @Autowired
    public AntiSsrfIpProbeService(
            CidrMatcher cidrMatcher,
            DnsResolver dnsResolver,
            WorkerProperties properties,
            ObjectProvider<WorkerMetrics> workerMetricsProvider
    ) {
        this(
                cidrMatcher,
                dnsResolver,
                properties,
                AntiSsrfIpProbeService::openDirectIpSocket,
                workerMetricsProvider != null ? workerMetricsProvider.getIfAvailable() : null
        );
    }

    public AntiSsrfIpProbeService(
            CidrMatcher cidrMatcher,
            DnsResolver dnsResolver,
            WorkerProperties properties
    ) {
        this(cidrMatcher, dnsResolver, properties, AntiSsrfIpProbeService::openDirectIpSocket, null);
    }

    public AntiSsrfIpProbeService(
            CidrMatcher cidrMatcher,
            DnsResolver dnsResolver,
            WorkerProperties properties,
            ProbeSocketConnector socketConnector
    ) {
        this(cidrMatcher, dnsResolver, properties, socketConnector, null);
    }

    public AntiSsrfIpProbeService(
            CidrMatcher cidrMatcher,
            DnsResolver dnsResolver,
            WorkerProperties properties,
            ProbeSocketConnector socketConnector,
            WorkerMetrics workerMetrics
    ) {
        this.cidrMatcher = Objects.requireNonNull(cidrMatcher, "cidrMatcher must not be null");
        this.dnsResolver = Objects.requireNonNull(dnsResolver, "dnsResolver must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.socketConnector = Objects.requireNonNull(socketConnector, "socketConnector must not be null");
        this.workerMetrics = workerMetrics;
    }

    public ProbeResult probe(ProbeTarget target) {
        if (target == null) {
            return ProbeResult.failed("Probe target must not be null");
        }
        String fqdn = target.fqdn() != null ? target.fqdn().trim() : "";
        if (fqdn.isEmpty() || containsControlOrWhitespace(fqdn)) {
            return ProbeResult.failed("Invalid target FQDN");
        }
        if (target.port() < 1 || target.port() > 65535) {
            return ProbeResult.failed("Invalid target port: " + target.port());
        }

        String healthPath = normalizeHealthPath(target.healthPath());
        if (healthPath != null && (!healthPath.startsWith("/") || containsControlOrWhitespace(healthPath))) {
            return ProbeResult.failed("Invalid healthPath (must start with '/' and contain no whitespace/CRLF)");
        }

        // 1. Validate all configured service CIDRs strictly before touching DNS
        List<CidrMatcher.ParsedCidr> approvedCidrs;
        try {
            approvedCidrs = cidrMatcher.parseAndValidateAll(target.serviceCidrs());
        } catch (IllegalArgumentException ex) {
            return ProbeResult.failed(sanitizeError("Invalid CIDR configuration: " + ex.getMessage()));
        }

        // 2. Resolve FQDN via injectable DnsResolver
        List<InetAddress> resolvedAddresses;
        try {
            resolvedAddresses = dnsResolver.resolveAll(fqdn);
        } catch (UnknownHostException ex) {
            return ProbeResult.failed(sanitizeError("DNS resolution failed for " + fqdn + ": " + ex.getMessage()));
        } catch (RuntimeException ex) {
            return ProbeResult.failed(sanitizeError("DNS resolution error for " + fqdn + ": " + ex.getMessage()));
        }

        if (resolvedAddresses == null || resolvedAddresses.isEmpty()) {
            return ProbeResult.failed("DNS returned no addresses for " + fqdn);
        }

        // 3. Validate EVERY resolved IP against SSRF blocklist AND approved service CIDRs BEFORE connecting
        for (InetAddress address : resolvedAddresses) {
            Optional<String> blockedReason = cidrMatcher.findBlockedRangeReason(address);
            if (blockedReason.isPresent()) {
                recordSsrfBlocked();
                return ProbeResult.failed(sanitizeError(
                        "Resolved IP " + safeHostAddress(address) + " is in blocked SSRF range: " + blockedReason.get()
                ));
            }
            if (!cidrMatcher.matchesAny(address, approvedCidrs)) {
                recordSsrfBlocked();
                return ProbeResult.failed(sanitizeError(
                        "Resolved IP " + safeHostAddress(address) + " is outside approved service CIDRs"
                ));
            }
        }

        // 4. Connect directly to the validated resolved IP (prevents DNS rebinding)
        int connectTimeoutMs = Math.max(100, properties.getProbe().getConnectTimeoutMs());
        int readTimeoutMs = Math.max(100, properties.getProbe().getReadTimeoutMs());
        String lastError = "Unable to connect to any validated IP for " + fqdn;

        for (InetAddress validatedIp : resolvedAddresses) {
            ProbeResult attemptResult = executePinnedProbe(
                    validatedIp, fqdn, target.port(), healthPath, connectTimeoutMs, readTimeoutMs
            );
            if (attemptResult.passed()) {
                return attemptResult;
            }
            lastError = attemptResult.errorSummary();
            // Do not keep trying alternate IPs if an HTTP 3xx redirect or invalid SNI hostname was rejected
            if (lastError != null && (lastError.toLowerCase().contains("redirect")
                    || lastError.toLowerCase().contains("sni"))) {
                return attemptResult;
            }
        }

        return ProbeResult.failed(sanitizeError(lastError));
    }

    private ProbeResult executePinnedProbe(
            InetAddress validatedIp,
            String fqdn,
            int port,
            String healthPath,
            int connectTimeoutMs,
            int readTimeoutMs
    ) {
        boolean useTls = (port == 443 || port == 8443);
        SNIHostName sniHostName = null;
        if (useTls) {
            try {
                sniHostName = new SNIHostName(fqdn);
            } catch (IllegalArgumentException ex) {
                return ProbeResult.failed(sanitizeError(
                        "Invalid TLS SNI hostname '" + fqdn + "': " + ex.getMessage()
                ));
            }
        }

        try (Socket rawSocket = socketConnector.connect(validatedIp, port, connectTimeoutMs, readTimeoutMs)) {
            if (useTls) {
                SSLSocketFactory sslFactory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                try (SSLSocket sslSocket = (SSLSocket) sslFactory.createSocket(rawSocket, fqdn, port, true)) {
                    sslSocket.setSoTimeout(readTimeoutMs);
                    SSLParameters sslParams = sslSocket.getSSLParameters();
                    sslParams.setServerNames(List.of(sniHostName));
                    sslParams.setEndpointIdentificationAlgorithm("HTTPS");
                    sslSocket.setSSLParameters(sslParams);
                    sslSocket.startHandshake();

                    if (healthPath != null) {
                        return executeHttpHealthCheck(sslSocket, fqdn, port, true, healthPath, validatedIp);
                    }
                    return ProbeResult.passed(validatedIp.getHostAddress());
                }
            } else {
                if (healthPath != null) {
                    return executeHttpHealthCheck(rawSocket, fqdn, port, false, healthPath, validatedIp);
                }
                return ProbeResult.passed(validatedIp.getHostAddress());
            }
        } catch (IOException | IllegalArgumentException ex) {
            return ProbeResult.failed(sanitizeError(
                    "Probe connection failed for " + validatedIp.getHostAddress() + ":" + port + " - " + ex.getMessage()
            ));
        }
    }

    private ProbeResult executeHttpHealthCheck(
            Socket socket,
            String fqdn,
            int port,
            boolean useTls,
            String healthPath,
            InetAddress validatedIp
    ) throws IOException {
        boolean isDefaultPort = (useTls && port == 443) || (!useTls && port == 80);
        String hostHeader = isDefaultPort ? fqdn : fqdn + ":" + port;

        String request = "GET " + healthPath + " HTTP/1.1\r\n"
                + "Host: " + hostHeader + "\r\n"
                + "User-Agent: sso-worker-probe/1.0\r\n"
                + "Accept: */*\r\n"
                + "Connection: close\r\n\r\n";

        OutputStream out = socket.getOutputStream();
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        String statusLine = readBoundedLine(socket.getInputStream());
        if (statusLine == null || statusLine.isEmpty()) {
            return ProbeResult.failed("Empty HTTP response from " + validatedIp.getHostAddress() + ":" + port);
        }

        Matcher matcher = HTTP_STATUS_PATTERN.matcher(statusLine);
        if (!matcher.matches()) {
            return ProbeResult.failed(sanitizeError("Malformed HTTP status line: " + statusLine));
        }

        int statusCode = Integer.parseInt(matcher.group(1));
        if (statusCode >= 300 && statusCode < 400) {
            recordSsrfBlocked();
            return ProbeResult.failed("HTTP redirect (" + statusCode + ") is forbidden during probe");
        }
        if (statusCode >= 200 && statusCode < 300) {
            return ProbeResult.passed(validatedIp.getHostAddress());
        }
        return ProbeResult.failed("Health probe returned HTTP " + statusCode);
    }

    private void recordSsrfBlocked() {
        if (workerMetrics != null) {
            workerMetrics.incrementSsrfBlocked();
        }
    }

    private String readBoundedLine(InputStream in) throws IOException {
        byte[] buf = new byte[MAX_STATUS_LINE_BYTES];
        int pos = 0;
        int totalBytesRead = 0;
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                break;
            }
            totalBytesRead++;
            if (totalBytesRead >= MAX_STATUS_LINE_BYTES) {
                throw new IOException("HTTP status line exceeded limit (" + MAX_STATUS_LINE_BYTES + " bytes)");
            }
            if (b == '\r') {
                continue;
            }
            buf[pos++] = (byte) b;
        }
        return new String(buf, 0, pos, StandardCharsets.US_ASCII);
    }

    private static Socket openDirectIpSocket(
            InetAddress validatedIp,
            int port,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(validatedIp, port), connectTimeoutMs);
        socket.setSoTimeout(readTimeoutMs);
        return socket;
    }

    private static String normalizeHealthPath(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private static boolean containsControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static String safeHostAddress(InetAddress address) {
        return address != null ? address.getHostAddress() : "null";
    }

    private static String sanitizeError(String error) {
        if (error == null) {
            return "Unknown probe failure";
        }
        String cleaned = error.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (cleaned.length() > MAX_ERROR_LENGTH) {
            return cleaned.substring(0, MAX_ERROR_LENGTH);
        }
        return cleaned;
    }
}
