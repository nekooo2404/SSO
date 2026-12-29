package vn.company.sso.management.security;

import org.springframework.stereotype.Component;
import vn.company.sso.management.security.PublicTrustAndSecurityController.SecurityControlItem;
import vn.company.sso.management.security.PublicTrustAndSecurityController.ServiceHealthItem;

import java.util.List;
import java.util.Locale;

/**
 * Pure presentation mapper for the Public Trust & Status Center.
 * Guarantees accurate protocol citations (OpenID Connect Back-Channel Logout 1.0, never RFC 8962)
 * and clean Vietnamese/English localization grouped by end-user operational impact.
 */
@Component
public class TrustStatusPresenter {

    public record ProbeSnapshot(
            boolean postgresOk,
            long postgresMs,
            boolean keycloakOk,
            long keycloakMs,
            boolean vaultOk,
            long vaultMs,
            long dlqCount
    ) {
    }

    public List<ServiceHealthItem> buildServices(ProbeSnapshot probe, String lang) {
        boolean isEn = isEnglish(lang);

        ServiceHealthItem keycloak = new ServiceHealthItem(
                "keycloak",
                isEn ? "OIDC Sign-In Engine" : "Hệ thống đăng nhập OIDC",
                probe.keycloakOk() ? "OPERATIONAL" : "DEGRADED",
                probe.keycloakMs(),
                probe.keycloakOk()
                        ? (isEn ? "PKCE S256 · Passkey & OTP active" : "Hỗ trợ đăng nhập PKCE, Passkey và mã xác thực 2 lớp")
                        : (isEn ? "Identity engine probe delayed" : "Phản hồi máy chủ đăng nhập đang chậm"),
                "SIGN_IN"
        );

        ServiceHealthItem gateway = new ServiceHealthItem(
                "gateway",
                isEn ? "Edge Access Gateway" : "Cổng truy cập bảo mật",
                "OPERATIONAL",
                1L,
                isEn ? "TLS 1.3 · HSTS · CSP active" : "Mã hóa TLS 1.3 · Bảo vệ chống tấn công đăng nhập đang bật",
                "SIGN_IN"
        );

        ServiceHealthItem postgres = new ServiceHealthItem(
                "postgres",
                isEn ? "Primary Identity Directory" : "Kho dữ liệu danh tính chính",
                probe.postgresOk() ? "OPERATIONAL" : "OUTAGE",
                probe.postgresMs(),
                probe.postgresOk()
                        ? (isEn ? "Encrypted transactional identity store" : "Lưu trữ danh tính và phân quyền ổn định")
                        : (isEn ? "Database unreachable" : "Không thể kết nối cơ sở dữ liệu danh tính"),
                "AUTHENTICATION"
        );

        ServiceHealthItem vault = new ServiceHealthItem(
                "vault",
                isEn ? "Key & Secret Management (Vault)" : "Quản lý khóa và bí mật (Vault)",
                probe.vaultOk() ? "OPERATIONAL" : "DEGRADED",
                probe.vaultMs(),
                probe.vaultOk()
                        ? (isEn ? "Initialized & unsealed KMS store" : "Kho khóa mã hóa đã mở khóa và hoạt động ổn định")
                        : (isEn ? "Vault sealed or health probe failed" : "Kho khóa đang bị niêm phong hoặc không phản hồi"),
                "AUTHENTICATION"
        );

        boolean syncHealthy = probe.dlqCount() <= 0;
        ServiceHealthItem sync = new ServiceHealthItem(
                "sync",
                isEn ? "HRM & App Entitlement Sync" : "Đồng bộ nhân sự và phân quyền ứng dụng",
                syncHealthy ? "OPERATIONAL" : "DEGRADED",
                1L,
                syncHealthy
                        ? (isEn ? "Real-time Back-Channel Logout & HRM sync" : "Đăng xuất đồng loạt và đồng bộ nhân sự hoạt động bình thường")
                        : (isEn
                                ? probe.dlqCount() + " delivery item(s) awaiting retry"
                                : "Có " + probe.dlqCount() + " gói đồng bộ đang chờ xử lý lại"),
                "SYNC"
        );

        return List.of(keycloak, gateway, postgres, vault, sync);
    }

    public List<SecurityControlItem> buildControls(String lang) {
        boolean isEn = isEnglish(lang);
        if (isEn) {
            return List.of(
                    new SecurityControlItem(
                            "OIDC_PKCE",
                            "OIDC + PKCE (S256)",
                            "ACTIVE",
                            "Every sign-in flow verifies a cryptographic SHA-256 code challenge before issuing tokens.",
                            "https://datatracker.ietf.org/doc/html/rfc7636"
                    ),
                    new SecurityControlItem(
                            "BCL",
                            "OpenID Connect Back-Channel Logout 1.0",
                            "ACTIVE",
                            "Terminates user sessions across connected applications immediately on sign-out.",
                            "https://openid.net/specs/openid-connect-backchannel-1_0.html"
                    ),
                    new SecurityControlItem(
                            "SILO",
                            "Multi-Tenant Isolation",
                            "ACTIVE",
                            "Each enterprise operates in an isolated realm with scoped permissions and secrets.",
                            null
                    ),
                    new SecurityControlItem(
                            "MFA_POLICY",
                            "Risk-Based Passkey & MFA",
                            "ACTIVE",
                            "Mandatory multi-factor authentication for privileged roles with optional organization-wide enforcement.",
                            "https://www.w3.org/TR/webauthn-2/"
                    ),
                    new SecurityControlItem(
                            "FOUR_EYES",
                            "4-Eyes Maker-Checker Approval",
                            "ACTIVE",
                            "High-impact tenant, application, and account deletions require independent second-admin approval.",
                            null
                    ),
                    new SecurityControlItem(
                            "EDGE_HARDENING",
                            "TLS 1.3, HSTS, Strict CSP & Rate Limiting",
                            "ACTIVE",
                            "Internal actuator/metrics paths are blocked at edge and brute-force login protection is enforced.",
                            null
                    )
            );
        }

        return List.of(
                new SecurityControlItem(
                        "OIDC_PKCE",
                        "OIDC + PKCE (S256)",
                        "ACTIVE",
                        "Mọi phiên đăng nhập đều xác minh mã đối chiếu SHA-256 để ngăn đánh cắp mã xác thực.",
                        "https://datatracker.ietf.org/doc/html/rfc7636"
                ),
                new SecurityControlItem(
                        "BCL",
                        "OpenID Connect Back-Channel Logout 1.0",
                        "ACTIVE",
                        "Thu hồi phiên đăng nhập đồng loạt trên các ứng dụng đã kết nối ngay khi người dùng đăng xuất.",
                        "https://openid.net/specs/openid-connect-backchannel-1_0.html"
                ),
                new SecurityControlItem(
                        "SILO",
                        "Cô lập dữ liệu đa đơn vị",
                        "ACTIVE",
                        "Mỗi đơn vị có miền định danh, quyền hạn và khóa bí mật tách biệt hoàn toàn.",
                        null
                ),
                new SecurityControlItem(
                        "MFA_POLICY",
                        "Passkey và xác thực 2 lớp theo rủi ro",
                        "ACTIVE",
                        "Bắt buộc xác thực 2 lớp với tài khoản quản trị và cho phép áp dụng toàn đơn vị.",
                        "https://www.w3.org/TR/webauthn-2/"
                ),
                new SecurityControlItem(
                        "FOUR_EYES",
                        "Phê duyệt 2 lớp (4 mắt)",
                        "ACTIVE",
                        "Các thao tác rủi ro cao như tạo/ngừng đơn vị, đổi IP hoặc xóa tài khoản cần quản trị viên thứ hai phê duyệt.",
                        null
                ),
                new SecurityControlItem(
                        "EDGE_HARDENING",
                        "TLS 1.3, HSTS, CSP nghiêm ngặt và giới hạn tốc độ",
                        "ACTIVE",
                        "Chặn truy cập công khai các cổng nội bộ và tự động khóa tạm thời khi phát hiện dò mật khẩu.",
                        null
                )
        );
    }

    private static boolean isEnglish(String lang) {
        return lang != null && lang.trim().toLowerCase(Locale.ROOT).startsWith("en");
    }
}
