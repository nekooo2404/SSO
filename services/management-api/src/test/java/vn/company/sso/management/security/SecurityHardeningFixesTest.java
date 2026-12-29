package vn.company.sso.management.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import vn.company.sso.management.config.SecurityConfig;
import vn.company.sso.management.tenant.TenantService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityHardeningFixesTest {

    @Test
    void outboundUrlValidatorBlocksSsrfTargetsAndAllowsDockerAndLanHosts() {
        assertThat(OutboundUrlValidator.validateBaseUrl("http://qsystem-silo-a-api:3001/"))
                .isEqualTo("http://qsystem-silo-a-api:3001");
        assertThat(OutboundUrlValidator.validateBaseUrl("https://silo.example.com"))
                .isEqualTo("https://silo.example.com");
        assertThat(OutboundUrlValidator.validateBaseUrl("http://192.168.1.50:3001"))
                .isEqualTo("http://192.168.1.50:3001");

        for (String blocked : new String[]{
                "ftp://example.com",
                "http://localhost:8080",
                "http://sub.localhost:8080",
                "http://127.0.0.1:8080",
                "http://127.0.0.2:3001",
                "http://[::1]:8080",
                "http://0.0.0.0:8080",
                "http://[::]:8080",
                "http://169.254.169.254/latest/meta-data",
                "http://[::ffff:169.254.169.254]/latest/meta-data",
                "http://metadata.google.internal/computeMetadata/v1",
                "http://0x7f000001:8080",
                "http://user:pass@example.com"
        }) {
            assertThatThrownBy(() -> OutboundUrlValidator.validateBaseUrl(blocked))
                    .as("Expected SSRF block for %s", blocked)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void brandingValidatorsRejectUnsafeLogoUrlsAndInvalidColors() {
        assertThat(TenantService.normalizeLogoUrl("https://cdn.example.com/logo.png"))
                .isEqualTo("https://cdn.example.com/logo.png");
        assertThat(TenantService.normalizeLogoUrl("/assets/logo.png"))
                .isEqualTo("/assets/logo.png");
        assertThat(TenantService.normalizeLogoUrl("  ")).isNull();
        assertThat(TenantService.normalizePrimaryColor("#1D4ED8")).isEqualTo("#1d4ed8");
        assertThat(TenantService.normalizePrimaryColor("")).isNull();

        for (String badLogo : new String[]{
                "javascript:alert(1)",
                "data:image/svg+xml,<svg/>",
                "//evil.com/logo.png",
                "/assets\\..\\secret",
                "http://insecure.example.com/logo.png",
                "https://example.com/" + "a".repeat(512)
        }) {
            assertThatThrownBy(() -> TenantService.normalizeLogoUrl(badLogo))
                    .as("Expected rejection for logoUrl=%s", badLogo)
                    .isInstanceOf(IllegalArgumentException.class);
        }

        for (String badColor : new String[]{"#fff", "red", "1d4ed8", "#12345g"}) {
            assertThatThrownBy(() -> TenantService.normalizePrimaryColor(badColor))
                    .as("Expected rejection for primaryColor=%s", badColor)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void sanitizeErrorStripsControlCharsAndCapsLength() {
        String longMsg = "line1\nline2\r\t" + "x".repeat(300);
        String sanitized = WebPushDispatchService.sanitizeError(new IllegalStateException(longMsg));
        assertThat(sanitized).startsWith("IllegalStateException: line1 line2 ");
        assertThat(sanitized).doesNotContain("\n", "\r", "\t");
        assertThat(sanitized.length()).isLessThanOrEqualTo(150);
    }

    @Test
    void resolveOriginAcceptsValidForwardedHeadersAndRejectsInjection() throws Exception {
        SecurityConfig config = new SecurityConfig();
        var method = SecurityConfig.class.getDeclaredMethod("resolveOrigin", jakarta.servlet.http.HttpServletRequest.class);
        method.setAccessible(true);

        MockHttpServletRequest valid = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        valid.setScheme("http");
        valid.setServerName("internal-svc");
        valid.setServerPort(8081);
        valid.addHeader("X-Forwarded-Proto", "https");
        valid.addHeader("X-Forwarded-Host", "sso.qtsgroup.vn:8443");
        assertThat(method.invoke(config, valid)).isEqualTo("https://sso.qtsgroup.vn:8443");

        MockHttpServletRequest injected = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        injected.setScheme("https");
        injected.setServerName("sso.local");
        injected.setServerPort(443);
        injected.addHeader("X-Forwarded-Proto", "javascript");
        injected.addHeader("X-Forwarded-Host", "evil.com@sso.local/redirect?x=1");
        assertThat(method.invoke(config, injected)).isEqualTo("https://sso.local");

        MockHttpServletRequest badHost = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        badHost.setScheme("https");
        badHost.setServerName("sso.local");
        badHost.setServerPort(443);
        badHost.addHeader("X-Forwarded-Proto", "https");
        badHost.addHeader("X-Forwarded-Host", "evil.com/phish");
        assertThat(method.invoke(config, badHost)).isEqualTo("https://sso.local");
    }
}
