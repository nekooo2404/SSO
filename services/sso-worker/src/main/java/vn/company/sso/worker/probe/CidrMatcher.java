package vn.company.sso.worker.probe;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Pure in-memory IPv4/IPv6 CIDR parser, matcher, and SSRF blocked-range verifier.
 * Never calls InetAddress.getByName() so no OS DNS lookups can occur during validation.
 */
@Component
public class CidrMatcher {

    public static final int MIN_IPV4_PREFIX = 16;
    public static final int MAX_IPV4_PREFIX = 32;
    public static final int MIN_IPV6_PREFIX = 48;
    public static final int MAX_IPV6_PREFIX = 128;

    private static final Pattern DECIMAL_OCTET = Pattern.compile("^(0|[1-9][0-9]{0,2})$");
    private static final Pattern HEX_GROUP = Pattern.compile("^[0-9a-fA-F]{1,4}$");

    public record ParsedCidr(String raw, byte[] networkBytes, int prefixLength, boolean ipv6) {
        public ParsedCidr {
            networkBytes = Arrays.copyOf(networkBytes, networkBytes.length);
        }

        @Override
        public byte[] networkBytes() {
            return Arrays.copyOf(networkBytes, networkBytes.length);
        }
    }

    public List<ParsedCidr> parseAndValidateAll(List<String> rawCidrs) {
        if (rawCidrs == null || rawCidrs.isEmpty()) {
            throw new IllegalArgumentException("At least one approved service CIDR is required");
        }
        List<ParsedCidr> parsed = new ArrayList<>(rawCidrs.size());
        for (String raw : rawCidrs) {
            parsed.add(parseAndValidate(raw));
        }
        return List.copyOf(parsed);
    }

    public ParsedCidr parseAndValidate(String rawCidr) {
        if (rawCidr == null || rawCidr.isBlank()) {
            throw new IllegalArgumentException("CIDR entry must not be blank");
        }
        String trimmed = rawCidr.trim();
        int slashIdx = trimmed.indexOf('/');
        if (slashIdx <= 0 || slashIdx != trimmed.lastIndexOf('/') || slashIdx == trimmed.length() - 1) {
            throw new IllegalArgumentException("Invalid CIDR format (expected ip/prefix): " + rawCidr);
        }

        String ipPart = trimmed.substring(0, slashIdx);
        String prefixPart = trimmed.substring(slashIdx + 1);
        if (!DECIMAL_OCTET.matcher(prefixPart).matches()) {
            throw new IllegalArgumentException("Invalid CIDR prefix length: " + rawCidr);
        }
        int prefixLength = Integer.parseInt(prefixPart);

        byte[] addrBytes = parseIpLiteral(ipPart);
        boolean ipv6 = (addrBytes.length == 16);
        if (ipv6) {
            if (prefixLength < MIN_IPV6_PREFIX || prefixLength > MAX_IPV6_PREFIX) {
                throw new IllegalArgumentException(
                        "Over-broad or invalid IPv6 CIDR prefix (must be /" + MIN_IPV6_PREFIX
                                + ".. /" + MAX_IPV6_PREFIX + "): " + rawCidr
                );
            }
        } else {
            if (prefixLength < MIN_IPV4_PREFIX || prefixLength > MAX_IPV4_PREFIX) {
                throw new IllegalArgumentException(
                        "Over-broad or invalid IPv4 CIDR prefix (must be /" + MIN_IPV4_PREFIX
                                + ".. /" + MAX_IPV4_PREFIX + "): " + rawCidr
                );
            }
        }
        return new ParsedCidr(trimmed, addrBytes, prefixLength, ipv6);
    }

    public boolean matches(InetAddress address, String rawCidr) {
        return matches(address, parseAndValidate(rawCidr));
    }

    public boolean matches(InetAddress address, ParsedCidr cidr) {
        if (address == null || cidr == null) {
            return false;
        }
        byte[] candidate = address.getAddress();
        byte[] network = cidr.networkBytes;
        if (candidate.length == 16 && network.length == 4 && isIpv4MappedIpv6(candidate)) {
            candidate = Arrays.copyOfRange(candidate, 12, 16);
        }
        if (candidate.length != network.length) {
            return false;
        }

        int fullBytes = cidr.prefixLength / 8;
        int remainingBits = cidr.prefixLength % 8;

        for (int i = 0; i < fullBytes; i++) {
            if (candidate[i] != network[i]) {
                return false;
            }
        }
        if (remainingBits > 0) {
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }
        return true;
    }

    public boolean matchesAny(InetAddress address, List<ParsedCidr> cidrs) {
        if (address == null || cidrs == null || cidrs.isEmpty()) {
            return false;
        }
        for (ParsedCidr cidr : cidrs) {
            if (matches(address, cidr)) {
                return true;
            }
        }
        return false;
    }

    public boolean isBlocked(InetAddress address) {
        return findBlockedRangeReason(address).isPresent();
    }

    public Optional<String> findBlockedRangeReason(InetAddress address) {
        if (address == null) {
            return Optional.of("null address");
        }
        return findBlockedRangeReason(address.getAddress());
    }

    public Optional<String> findBlockedRangeReason(byte[] rawBytes) {
        if (rawBytes == null) {
            return Optional.of("null address");
        }
        if (rawBytes.length == 4) {
            return checkIpv4Blocked(rawBytes);
        }
        if (rawBytes.length == 16) {
            return checkIpv6Blocked(rawBytes);
        }
        return Optional.of("unsupported address length " + rawBytes.length);
    }

    public InetAddress parseIpLiteralToInetAddress(String ipLiteral) {
        byte[] raw = parseIpLiteral(ipLiteral);
        try {
            return InetAddress.getByAddress(raw);
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("Failed to construct InetAddress from literal: " + ipLiteral, ex);
        }
    }

    public byte[] parseIpLiteral(String ipLiteral) {
        if (ipLiteral == null || ipLiteral.isBlank()) {
            throw new IllegalArgumentException("IP literal must not be blank");
        }
        String trimmed = ipLiteral.trim();
        if (trimmed.contains(":")) {
            return parseIpv6Literal(trimmed);
        }
        return parseIpv4Literal(trimmed);
    }

    private Optional<String> checkIpv4Blocked(byte[] b) {
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        int b2 = b[2] & 0xFF;
        int b3 = b[3] & 0xFF;

        if (b0 == 127) {
            return Optional.of("loopback (127.0.0.0/8)");
        }
        if (b0 == 169 && b1 == 254) {
            return Optional.of("link-local/metadata (169.254.0.0/16)");
        }
        if (b0 == 0) {
            return Optional.of("unspecified (0.0.0.0/8)");
        }
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return Optional.of("shared/CGNAT (100.64.0.0/10)");
        }
        if ((b0 & 0xF0) == 0xE0) {
            return Optional.of("multicast (224.0.0.0/4)");
        }
        if (b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255) {
            return Optional.of("broadcast (255.255.255.255/32)");
        }
        if ((b0 & 0xF0) == 0xF0) {
            return Optional.of("reserved/broadcast (240.0.0.0/4)");
        }
        return Optional.empty();
    }

    private Optional<String> checkIpv6Blocked(byte[] b) {
        boolean first15Zero = true;
        for (int i = 0; i < 15; i++) {
            if (b[i] != 0) {
                first15Zero = false;
                break;
            }
        }
        if (first15Zero) {
            if (b[15] == 0) {
                return Optional.of("unspecified (::/128)");
            }
            if (b[15] == 1) {
                return Optional.of("loopback (::1/128)");
            }
        }

        // Block ALL ::/96 (unspecified, loopback, and deprecated IPv4-compatible IPv6 ::a.b.c.d regardless of trailing IPv4)
        if (isIpv4CompatibleIpv6(b)) {
            return Optional.of("ipv4-compatible/reserved (::/96)");
        }

        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
            return Optional.of("link-local/metadata (fe80::/10)");
        }
        if ((b0 & 0xFE) == 0xFC) {
            return Optional.of("unique-local (fc00::/7)");
        }
        if (b0 == 0xFF) {
            return Optional.of("multicast (ff00::/8)");
        }

        if (isIpv4MappedIpv6(b)) {
            byte[] embeddedIpv4 = Arrays.copyOfRange(b, 12, 16);
            Optional<String> ipv4Reason = checkIpv4Blocked(embeddedIpv4);
            if (ipv4Reason.isPresent()) {
                return Optional.of("ipv4-mapped " + ipv4Reason.get());
            }
        }

        return Optional.empty();
    }

    private boolean isIpv4MappedIpv6(byte[] b) {
        if (b.length != 16) {
            return false;
        }
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF;
    }

    private boolean isIpv4CompatibleIpv6(byte[] b) {
        if (b.length != 16) {
            return false;
        }
        for (int i = 0; i < 12; i++) {
            if (b[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private byte[] parseIpv4Literal(String ipPart) {
        String[] octets = ipPart.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 literal: " + ipPart);
        }
        byte[] result = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!DECIMAL_OCTET.matcher(octets[i]).matches()) {
                throw new IllegalArgumentException("Invalid IPv4 octet in: " + ipPart);
            }
            int val = Integer.parseInt(octets[i]);
            if (val < 0 || val > 255) {
                throw new IllegalArgumentException("IPv4 octet out of range 0..255 in: " + ipPart);
            }
            result[i] = (byte) val;
        }
        return result;
    }

    private byte[] parseIpv6Literal(String ipPart) {
        if (ipPart.isEmpty() || ipPart.contains(":::") || ipPart.contains("%")) {
            throw new IllegalArgumentException("Invalid IPv6 literal: " + ipPart);
        }

        int doubleColonIdx = ipPart.indexOf("::");
        List<Integer> leftGroups;
        List<Integer> rightGroups;

        if (doubleColonIdx >= 0) {
            if (ipPart.indexOf("::", doubleColonIdx + 2) >= 0) {
                throw new IllegalArgumentException("Multiple '::' compressions in IPv6 literal: " + ipPart);
            }
            String leftPart = ipPart.substring(0, doubleColonIdx);
            String rightPart = ipPart.substring(doubleColonIdx + 2);
            leftGroups = parseIpv6Groups(leftPart, false, ipPart);
            rightGroups = parseIpv6Groups(rightPart, true, ipPart);
            int total = leftGroups.size() + rightGroups.size();
            if (total >= 8) {
                throw new IllegalArgumentException("Too many groups in compressed IPv6 literal: " + ipPart);
            }
            int missingZeros = 8 - total;
            List<Integer> all = new ArrayList<>(8);
            all.addAll(leftGroups);
            for (int i = 0; i < missingZeros; i++) {
                all.add(0);
            }
            all.addAll(rightGroups);
            return hextetsToBytes(all);
        } else {
            List<Integer> all = parseIpv6Groups(ipPart, true, ipPart);
            if (all.size() != 8) {
                throw new IllegalArgumentException("Uncompressed IPv6 literal must have 8 groups: " + ipPart);
            }
            return hextetsToBytes(all);
        }
    }

    private List<Integer> parseIpv6Groups(String segment, boolean allowTrailingIpv4, String original) {
        if (segment.isEmpty()) {
            return List.of();
        }
        if (segment.startsWith(":") || segment.endsWith(":")) {
            throw new IllegalArgumentException("Invalid leading/trailing colon in IPv6 literal: " + original);
        }
        String[] tokens = segment.split(":", -1);
        List<Integer> groups = new ArrayList<>(tokens.length + 1);
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (i == tokens.length - 1 && allowTrailingIpv4 && token.contains(".")) {
                byte[] ipv4 = parseIpv4Literal(token);
                groups.add(((ipv4[0] & 0xFF) << 8) | (ipv4[1] & 0xFF));
                groups.add(((ipv4[2] & 0xFF) << 8) | (ipv4[3] & 0xFF));
            } else {
                if (!HEX_GROUP.matcher(token).matches()) {
                    throw new IllegalArgumentException("Invalid IPv6 group '" + token + "' in: " + original);
                }
                groups.add(Integer.parseInt(token, 16));
            }
        }
        return groups;
    }

    private byte[] hextetsToBytes(List<Integer> hextets) {
        byte[] bytes = new byte[16];
        for (int i = 0; i < 8; i++) {
            int h = hextets.get(i);
            bytes[i * 2] = (byte) ((h >>> 8) & 0xFF);
            bytes[i * 2 + 1] = (byte) (h & 0xFF);
        }
        return bytes;
    }
}
