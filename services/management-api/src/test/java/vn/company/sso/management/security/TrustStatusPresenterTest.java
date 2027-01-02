package vn.company.sso.management.security;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TrustStatusPresenterTest {

    private final TrustStatusPresenter presenter = new TrustStatusPresenter();

    @Test
    void replacesWrongRfc8962WithOpenIdConnectBackChannelLogoutAndLocalizesVietnamese() {
        var services = presenter.buildServices(
                new TrustStatusPresenter.ProbeSnapshot(true, 4L, true, 12L, true, 3L, 0L),
                "vi"
        );
        var controls = presenter.buildControls("vi");

        assertThat(controls).hasSize(6);
        assertThat(controls)
                .noneMatch(c -> c.title().contains("8962") || c.description().contains("8962"));

        var bcl = controls.stream()
                .filter(c -> "BCL".equals(c.code()))
                .findFirst()
                .orElseThrow();
        assertThat(bcl.title()).contains("OpenID Connect Back-Channel Logout 1.0");
        assertThat(bcl.specUrl()).isEqualTo("https://openid.net/specs/openid-connect-backchannel-1_0.html");
        assertThat(bcl.description()).contains("đăng xuất");

        assertThat(services).hasSize(5);
        assertThat(services).extracting("impactGroup")
                .contains("SIGN_IN", "AUTHENTICATION", "SYNC");
        assertThat(services)
                .anyMatch(s -> "identity".equals(s.code()) && s.name().toLowerCase().contains("đăng nhập"));
        assertThat(services)
                .noneMatch(s -> "keycloak".equals(s.code()) || "postgres".equals(s.code()) || "vault".equals(s.code()));
    }

    @Test
    void englishLocaleReturnsEnglishCopyWithoutRfc8962() {
        var controls = presenter.buildControls("en");
        var bcl = controls.stream()
                .filter(c -> "BCL".equals(c.code()))
                .findFirst()
                .orElseThrow();

        assertThat(bcl.title()).isEqualTo("OpenID Connect Back-Channel Logout 1.0");
        assertThat(bcl.description()).doesNotContain("8962");
        assertThat(bcl.description()).containsIgnoringCase("session");
    }

    @Test
    void degradedSyncProbeReflectsPendingRetryCount() {
        var services = presenter.buildServices(
                new TrustStatusPresenter.ProbeSnapshot(true, 2L, true, 8L, true, 2L, 3L),
                "vi"
        );
        var sync = services.stream()
                .filter(s -> "sync".equals(s.code()))
                .findFirst()
                .orElseThrow();

        assertThat(sync.status()).isEqualTo("DEGRADED");
        assertThat(sync.detail()).contains("3");
    }
}
