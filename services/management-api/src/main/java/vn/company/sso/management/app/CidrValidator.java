package vn.company.sso.management.app;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class CidrValidator {

    private static final int MIN_IPV4_PREFIX = 16;
    private static final int MAX_IPV4_PREFIX = 32;
    private static final int MIN_IPV6_PREFIX = 48;
    private static final int MAX_IPV6_PREFIX = 128;

    private static final Pattern IPV4_OCTET_PATTERN = Pattern.compile("^(0|[1-9][0-9]{0,2})$");
    private static final Pattern IPV6_LITERAL_PATTERN =
            Pattern.compile("^[0-9a-fA-F:]+(\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3})?$");
    private static final Pattern FQDN_PATTERN = Pattern.compile(
            "^(?=.{4,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,63}$"
    );

    public void validateCidrs(List<String> cidrs) {
        if (cidrs == null || cidrs.isEmpty()) {
            throw new IllegalArgumentException("At least one service CIDR is required");
        }
        for (String cidr : cidrs) {
            validateSingleCidr(cidr);
        }
    }

    public void validateOptionalCidrs(List<String> cidrs) {
        if (cidrs == null || cidrs.isEmpty()) {
            return;
        }
        for (String cidr : cidrs) {
            validateSingleCidr(cidr);
        }
    }

    public void validateSingleCidr(String rawCidr) {
        if (!StringUtils.hasText(rawCidr)) {
            throw new IllegalArgumentException("CIDR entry must not be blank");
        }
        String cidr = rawCidr.trim();
        int slashIdx = cidr.indexOf('/');
        if (slashIdx <= 0 || slashIdx != cidr.lastIndexOf('/') || slashIdx == cidr.length() - 1) {
            throw new IllegalArgumentException("Invalid CIDR format (expected ip/prefix): " + rawCidr);
        }
        String ipPart = cidr.substring(0, slashIdx);
        String prefixPart = cidr.substring(slashIdx + 1);

        int prefix;
        try {
            if (!prefixPart.matches("^(0|[1-9][0-9]{0,2})$")) {
                throw new IllegalArgumentException("Invalid CIDR prefix: " + rawCidr);
            }
            prefix = Integer.parseInt(prefixPart);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid CIDR prefix: " + rawCidr, ex);
        }

        if (ipPart.contains(":")) {
            validateIpv6Literal(ipPart, rawCidr);
            if (prefix < MIN_IPV6_PREFIX || prefix > MAX_IPV6_PREFIX) {
                throw new IllegalArgumentException(
                        "IPv6 CIDR prefix must be between /" + MIN_IPV6_PREFIX + " and /" + MAX_IPV6_PREFIX
                                + " (got " + rawCidr + ")"
                );
            }
        } else {
            validateIpv4Literal(ipPart, rawCidr);
            if (prefix < MIN_IPV4_PREFIX || prefix > MAX_IPV4_PREFIX) {
                throw new IllegalArgumentException(
                        "IPv4 CIDR prefix must be between /" + MIN_IPV4_PREFIX + " and /" + MAX_IPV4_PREFIX
                                + " (got " + rawCidr + ")"
                );
            }
        }
    }

    public void validatePort(Integer port) {
        if (port == null || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535 (got " + port + ")");
        }
    }

    public void validateFqdn(String fqdn) {
        if (!StringUtils.hasText(fqdn)) {
            throw new IllegalArgumentException("FQDN must not be blank");
        }
        String trimmed = fqdn.trim();
        if (trimmed.contains("*") || trimmed.contains("://") || !FQDN_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid FQDN format: " + fqdn);
        }
    }

    public void validateRedirectUris(List<String> redirectUris) {
        if (redirectUris == null || redirectUris.isEmpty()) {
            throw new IllegalArgumentException("At least one exact HTTPS redirect URI is required");
        }
        for (String uri : redirectUris) {
            validateExactHttpsUri(uri, "redirectUri");
        }
    }

    public void validateOptionalHttpsUri(String uri, String fieldName) {
        if (!StringUtils.hasText(uri)) {
            return;
        }
        validateExactHttpsUri(uri, fieldName);
    }

    public void validateExactHttpsUri(String rawUri, String fieldName) {
        if (!StringUtils.hasText(rawUri)) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String trimmed = rawUri.trim();
        if (trimmed.contains("*")) {
            throw new IllegalArgumentException(fieldName + " must not contain wildcards (*): " + rawUri);
        }
        URI parsed;
        try {
            parsed = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("Invalid URI for " + fieldName + ": " + rawUri, ex);
        }
        if (parsed.getScheme() == null || !"https".equals(parsed.getScheme().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException(fieldName + " must use https:// scheme: " + rawUri);
        }
        if (!StringUtils.hasText(parsed.getHost())) {
            throw new IllegalArgumentException(fieldName + " must contain a valid host: " + rawUri);
        }
        if (parsed.getUserInfo() != null) {
            throw new IllegalArgumentException(fieldName + " must not contain userinfo: " + rawUri);
        }
        if (parsed.getFragment() != null) {
            throw new IllegalArgumentException(fieldName + " must not contain a fragment (#): " + rawUri);
        }
    }

    private void validateIpv4Literal(String ipPart, String rawCidr) {
        String[] octets = ipPart.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address in CIDR: " + rawCidr);
        }
        for (String octet : octets) {
            if (!IPV4_OCTET_PATTERN.matcher(octet).matches()) {
                throw new IllegalArgumentException("Invalid IPv4 octet in CIDR: " + rawCidr);
            }
            int val = Integer.parseInt(octet);
            if (val < 0 || val > 255) {
                throw new IllegalArgumentException("IPv4 octet out of range 0..255 in CIDR: " + rawCidr);
            }
        }
    }

    private void validateIpv6Literal(String ipPart, String rawCidr) {
        if (!IPV6_LITERAL_PATTERN.matcher(ipPart).matches() || ipPart.indexOf(':') == ipPart.lastIndexOf(':')) {
            throw new IllegalArgumentException("Invalid IPv6 address in CIDR: " + rawCidr);
        }
        try {
            InetAddress addr = InetAddress.getByName(ipPart);
            if (!(addr instanceof Inet6Address)) {
                throw new IllegalArgumentException("Invalid IPv6 address in CIDR: " + rawCidr);
            }
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("Invalid IPv6 address in CIDR: " + rawCidr, ex);
        }
    }
}
