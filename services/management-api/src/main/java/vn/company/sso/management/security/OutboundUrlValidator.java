package vn.company.sso.management.security;

import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * Reusable outbound URL validator that blocks dangerous schemes, loopback addresses,
 * unspecified addresses, multicast addresses, and cloud metadata / link-local endpoints (SSRF guard).
 * Allows legitimate on-prem Docker service hostnames and RFC1918 LAN endpoints.
 */
public final class OutboundUrlValidator {

    private static final Set<String> BLOCKED_EXACT_HOSTS = Set.of(
            "localhost",
            "metadata",
            "metadata.google.internal",
            "metadata.goog",
            "metadata.azure.internal",
            "instance-data"
    );

    private OutboundUrlValidator() {
    }

    public static String validateBaseUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new IllegalArgumentException("baseUrl must not be blank");
        }
        String trimmed = stripTrailingSlash(rawUrl.trim());
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid baseUrl: " + rawUrl);
        }
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("baseUrl must use http:// or https://");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("baseUrl must not include userinfo credentials");
        }
        String rawHost = uri.getHost();
        if (!StringUtils.hasText(rawHost)) {
            throw new IllegalArgumentException("baseUrl must include a valid host");
        }
        String host = normalizeHost(rawHost);
        if (BLOCKED_EXACT_HOSTS.contains(host) || host.endsWith(".localhost")) {
            throw new IllegalArgumentException("baseUrl host is forbidden: " + host);
        }
        if (isIpLiteral(host)) {
            assertSafeIpLiteral(host);
        } else {
            assertResolvedAddressesSafeIfResolvable(host);
        }
        return trimmed;
    }

    private static void assertResolvedAddressesSafeIfResolvable(String host) {
        try {
            InetAddress[] resolved = InetAddress.getAllByName(host);
            for (InetAddress address : resolved) {
                assertAddressSafe(address, host);
            }
        } catch (UnknownHostException ignored) {
            // Allow saving unresolvable on-prem/internal hostnames (e.g., offline Docker container names during unit tests);
            // runtime connection validation still guards against dangerous targets.
        }
    }

    private static void assertSafeIpLiteral(String host) {
        InetAddress address;
        try {
            address = InetAddress.getByName(host);
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("baseUrl contains an invalid IP address: " + host);
        }
        assertAddressSafe(address, host);
    }

    private static void assertAddressSafe(InetAddress address, String host) {
        if (address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isAnyLocalAddress()
                || address.isMulticastAddress()) {
            throw new IllegalArgumentException("baseUrl IP address is forbidden: " + host);
        }
    }

    private static boolean isIpLiteral(String host) {
        if (host.contains(":")) {
            return true;
        }
        if (host.matches("^[0-9.]+$")) {
            return true;
        }
        // Reject integer/hex/octal obfuscated IPv4 literals such as 0x7f000001, 0x7f.0.0.1, or 2130706433
        return host.matches("^0[xX][0-9a-fA-F]+$")
                || host.matches("^(0[xX][0-9a-fA-F]+|[0-9]+)(\\.(0[xX][0-9a-fA-F]+|[0-9]+)){1,3}$")
                || host.matches("^[0-9]+$");
    }

    private static String normalizeHost(String rawHost) {
        String host = rawHost.trim().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) {
            host = host.substring(1, host.length() - 1);
        }
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host;
    }

    private static String stripTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }
}
