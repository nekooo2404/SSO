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
            byte[] ipv6Bytes = parseIpv6LiteralBytes(ipPart, rawCidr);
            if (prefix < MIN_IPV6_PREFIX || prefix > MAX_IPV6_PREFIX) {
                throw new IllegalArgumentException(
                        "IPv6 CIDR prefix must be between /" + MIN_IPV6_PREFIX + " and /" + MAX_IPV6_PREFIX
                                + " (got " + rawCidr + ")"
                );
            }
            rejectBlockedIpv6Range(ipv6Bytes, prefix, rawCidr);
        } else {
            byte[] ipv4Bytes = parseIpv4LiteralBytes(ipPart, rawCidr);
            if (prefix < MIN_IPV4_PREFIX || prefix > MAX_IPV4_PREFIX) {
                throw new IllegalArgumentException(
                        "IPv4 CIDR prefix must be between /" + MIN_IPV4_PREFIX + " and /" + MAX_IPV4_PREFIX
                                + " (got " + rawCidr + ")"
                );
            }
            rejectBlockedIpv4Range(ipv4Bytes, prefix, rawCidr);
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

    private byte[] parseIpv4LiteralBytes(String ipPart, String rawCidr) {
        String[] octets = ipPart.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address in CIDR: " + rawCidr);
        }
        byte[] result = new byte[4];
        for (int i = 0; i < 4; i++) {
            String octet = octets[i];
            if (!IPV4_OCTET_PATTERN.matcher(octet).matches()) {
                throw new IllegalArgumentException("Invalid IPv4 octet in CIDR: " + rawCidr);
            }
            int val = Integer.parseInt(octet);
            if (val < 0 || val > 255) {
                throw new IllegalArgumentException("IPv4 octet out of range 0..255 in CIDR: " + rawCidr);
            }
            result[i] = (byte) val;
        }
        return result;
    }

    /**
     * Pure in-memory RFC 4291 IPv6 literal parsing (never invokes InetAddress.getByName / OS DNS).
     */
    private byte[] parseIpv6LiteralBytes(String ipPart, String rawCidr) {
        if (ipPart.isEmpty() || ipPart.contains(":::") || ipPart.contains("%")) {
            throw new IllegalArgumentException("Invalid IPv6 address in CIDR: " + rawCidr);
        }
        int doubleColonIdx = ipPart.indexOf("::");
        java.util.ArrayList<Integer> all = new java.util.ArrayList<>(8);
        if (doubleColonIdx >= 0) {
            if (ipPart.indexOf("::", doubleColonIdx + 2) >= 0) {
                throw new IllegalArgumentException("IPv6 address contains multiple '::' compressions: " + rawCidr);
            }
            String leftPart = ipPart.substring(0, doubleColonIdx);
            String rightPart = ipPart.substring(doubleColonIdx + 2);
            List<Integer> leftGroups = parseIpv6SegmentGroups(leftPart, false, rawCidr);
            List<Integer> rightGroups = parseIpv6SegmentGroups(rightPart, true, rawCidr);
            int total = leftGroups.size() + rightGroups.size();
            if (total >= 8) {
                throw new IllegalArgumentException("Too many 16-bit groups in compressed IPv6 address: " + rawCidr);
            }
            all.addAll(leftGroups);
            for (int i = 0; i < 8 - total; i++) {
                all.add(0);
            }
            all.addAll(rightGroups);
        } else {
            all.addAll(parseIpv6SegmentGroups(ipPart, true, rawCidr));
            if (all.size() != 8) {
                throw new IllegalArgumentException("Uncompressed IPv6 address must have exactly 8 groups: " + rawCidr);
            }
        }
        byte[] bytes = new byte[16];
        for (int i = 0; i < 8; i++) {
            int h = all.get(i);
            bytes[i * 2] = (byte) ((h >>> 8) & 0xFF);
            bytes[i * 2 + 1] = (byte) (h & 0xFF);
        }
        return bytes;
    }

    private List<Integer> parseIpv6SegmentGroups(String segment, boolean allowTrailingIpv4, String rawCidr) {
        if (segment.isEmpty()) {
            return List.of();
        }
        if (segment.startsWith(":") || segment.endsWith(":")) {
            throw new IllegalArgumentException("Invalid leading/trailing colon in IPv6 address: " + rawCidr);
        }
        String[] tokens = segment.split(":", -1);
        java.util.ArrayList<Integer> groups = new java.util.ArrayList<>(tokens.length + 1);
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (i == tokens.length - 1 && allowTrailingIpv4 && token.contains(".")) {
                byte[] ipv4 = parseIpv4LiteralBytes(token, rawCidr);
                groups.add(((ipv4[0] & 0xFF) << 8) | (ipv4[1] & 0xFF));
                groups.add(((ipv4[2] & 0xFF) << 8) | (ipv4[3] & 0xFF));
            } else {
                if (!IPV6_HEXTET_PATTERN.matcher(token).matches()) {
                    throw new IllegalArgumentException("Invalid IPv6 16-bit group '" + token + "' in CIDR: " + rawCidr);
                }
                groups.add(Integer.parseInt(token, 16));
            }
        }
        return groups;
    }

    private static final byte[] IPV4_UNSPECIFIED = new byte[]{0, 0, 0, 0};
    private static final byte[] IPV4_CGNAT = new byte[]{100, 64, 0, 0};
    private static final byte[] IPV4_LOOPBACK = new byte[]{127, 0, 0, 0};
    private static final byte[] IPV4_LINK_LOCAL = new byte[]{(byte) 169, (byte) 254, 0, 0};
    private static final byte[] IPV4_MULTICAST = new byte[]{(byte) 224, 0, 0, 0};
    private static final byte[] IPV4_RESERVED = new byte[]{(byte) 240, 0, 0, 0};

    private static final byte[] IPV6_ZERO_96 = new byte[16];
    private static final byte[] IPV6_V4_MAPPED_96 = new byte[]{
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0
    };
    private static final byte[] IPV6_LINK_LOCAL = new byte[]{(byte) 0xFE, (byte) 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] IPV6_ULA = new byte[]{(byte) 0xFC, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    private static final byte[] IPV6_MULTICAST = new byte[]{(byte) 0xFF, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    private void rejectBlockedIpv4Range(byte[] rawBytes, int prefix, String rawCidr) {
        byte[] masked = maskToPrefix(rawBytes, prefix);
        if (cidrsOverlap(masked, prefix, IPV4_LOOPBACK, 8)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF loopback range (127.0.0.0/8): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV4_LINK_LOCAL, 16)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF link-local/metadata range (169.254.0.0/16): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV4_UNSPECIFIED, 8)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF unspecified range (0.0.0.0/8): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV4_CGNAT, 10)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF shared/CGNAT range (100.64.0.0/10): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV4_MULTICAST, 4)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF multicast range (224.0.0.0/4): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV4_RESERVED, 4)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF reserved/broadcast range (240.0.0.0/4): " + rawCidr);
        }
    }

    private void rejectBlockedIpv6Range(byte[] rawBytes, int prefix, String rawCidr) {
        byte[] masked = maskToPrefix(rawBytes, prefix);

        // Reject any CIDR overlapping ::/96 (covers ::/128, ::1/128, IPv4-compatible ::a.b.c.d, and broad zero-prefixes like ::2/64 or ::1:0/48)
        if (cidrsOverlap(masked, prefix, IPV6_ZERO_96, 96)) {
            throw new IllegalArgumentException(
                    "CIDR overlaps blocked SSRF IPv6 loopback/unspecified/IPv4-compatible range (::/96): " + rawCidr
            );
        }
        if (cidrsOverlap(masked, prefix, IPV6_LINK_LOCAL, 10)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF IPv6 link-local range (fe80::/10): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV6_ULA, 7)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF IPv6 unique-local range (fc00::/7): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV6_MULTICAST, 8)) {
            throw new IllegalArgumentException("CIDR is in blocked SSRF IPv6 multicast range (ff00::/8): " + rawCidr);
        }
        if (cidrsOverlap(masked, prefix, IPV6_V4_MAPPED_96, 96)) {
            int minIpv4MappedPrefix = 96 + MIN_IPV4_PREFIX; // /112 == IPv4 /16
            if (prefix < minIpv4MappedPrefix) {
                throw new IllegalArgumentException(
                        "IPv4-mapped IPv6 CIDR prefix must be between /" + minIpv4MappedPrefix
                                + " and /128 (got " + rawCidr + ")"
                );
            }
            byte[] mappedIpv4 = java.util.Arrays.copyOfRange(masked, 12, 16);
            rejectBlockedIpv4Range(mappedIpv4, prefix - 96, rawCidr);
        }
    }

    private static byte[] maskToPrefix(byte[] addr, int prefixBits) {
        byte[] masked = new byte[addr.length];
        int fullBytes = prefixBits / 8;
        int remBits = prefixBits % 8;
        if (fullBytes > 0) {
            System.arraycopy(addr, 0, masked, 0, Math.min(fullBytes, addr.length));
        }
        if (remBits > 0 && fullBytes < addr.length) {
            int mask = (0xFF << (8 - remBits)) & 0xFF;
            masked[fullBytes] = (byte) (addr[fullBytes] & mask);
        }
        return masked;
    }

    private static boolean cidrsOverlap(byte[] a, int prefixA, byte[] b, int prefixB) {
        int commonBits = Math.min(prefixA, prefixB);
        int fullBytes = commonBits / 8;
        int remBits = commonBits % 8;
        for (int i = 0; i < fullBytes; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        if (remBits > 0) {
            int mask = (0xFF << (8 - remBits)) & 0xFF;
            return (a[fullBytes] & mask) == (b[fullBytes] & mask);
        }
        return true;
    }
}
