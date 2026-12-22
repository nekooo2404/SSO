package vn.company.sso.management.app;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URISyntaxException;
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
    private static final Pattern IPV6_HEXTET_PATTERN = Pattern.compile("^[0-9a-fA-F]{1,4}$");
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

    /**
     * Pure in-memory RFC 4291 IPv6 literal validation (never invokes InetAddress.getByName / OS DNS).
     */
    private void validateIpv6Literal(String ipPart, String rawCidr) {
        if (ipPart.isEmpty() || ipPart.contains(":::")) {
            throw new IllegalArgumentException("Invalid IPv6 address in CIDR: " + rawCidr);
        }
        int doubleColonIdx = ipPart.indexOf("::");
        if (doubleColonIdx >= 0) {
            if (ipPart.indexOf("::", doubleColonIdx + 2) >= 0) {
                throw new IllegalArgumentException("IPv6 address contains multiple '::' compressions: " + rawCidr);
            }
            String leftPart = ipPart.substring(0, doubleColonIdx);
            String rightPart = ipPart.substring(doubleColonIdx + 2);
            int leftGroups = parseIpv6SegmentGroupCount(leftPart, false, rawCidr);
            int rightGroups = parseIpv6SegmentGroupCount(rightPart, true, rawCidr);
            if (leftGroups + rightGroups >= 8) {
                throw new IllegalArgumentException("Too many 16-bit groups in compressed IPv6 address: " + rawCidr);
            }
        } else {
            int totalGroups = parseIpv6SegmentGroupCount(ipPart, true, rawCidr);
            if (totalGroups != 8) {
                throw new IllegalArgumentException("Uncompressed IPv6 address must have exactly 8 groups: " + rawCidr);
            }
        }
    }

    private int parseIpv6SegmentGroupCount(String segment, boolean allowTrailingIpv4, String rawCidr) {
        if (segment.isEmpty()) {
            return 0;
        }
        if (segment.startsWith(":") || segment.endsWith(":")) {
            throw new IllegalArgumentException("Invalid leading/trailing colon in IPv6 address: " + rawCidr);
        }
        String[] tokens = segment.split(":", -1);
        int groupCount = 0;
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (i == tokens.length - 1 && allowTrailingIpv4 && token.contains(".")) {
                validateIpv4Literal(token, rawCidr);
                groupCount += 2;
            } else {
                if (!IPV6_HEXTET_PATTERN.matcher(token).matches()) {
                    throw new IllegalArgumentException("Invalid IPv6 16-bit group '" + token + "' in CIDR: " + rawCidr);
                }
                groupCount += 1;
            }
        }
        return groupCount;
    }
}
