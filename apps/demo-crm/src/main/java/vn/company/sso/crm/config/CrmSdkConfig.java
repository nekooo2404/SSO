package vn.company.sso.crm.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.company.sso.sdk.authz.LocalAuthorizationService;
import vn.company.sso.sdk.authz.LocalGrantStore;
import vn.company.sso.sdk.config.SsoSdkProperties;
import vn.company.sso.sdk.jwt.JwksCacheService;
import vn.company.sso.sdk.jwt.JwksProvider;
import vn.company.sso.sdk.jwt.OfflineJwtValidator;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutVerifier;
import vn.company.sso.sdk.lifecycle.InMemoryReplayGuard;
import vn.company.sso.sdk.lifecycle.ReplayGuard;

import java.time.Clock;
import java.util.LinkedHashSet;

@Configuration
public class CrmSdkConfig {

    @Bean
    @ConditionalOnMissingBean
    public Clock crmClock() {
        return Clock.systemUTC();
    }

    @Bean
    public SsoSdkProperties ssoSdkProperties(CrmProperties crmProperties) {
        CrmProperties.Sso sso = crmProperties.getSso();
        SsoSdkProperties sdkProps = new SsoSdkProperties();
        sdkProps.setTrustedIssuers(new LinkedHashSet<>(sso.getTrustedIssuers()));
        sdkProps.setExpectedAudience(sso.getExpectedAudience());
        sdkProps.setPermissionCacheTtl(sso.getPermissionCacheTtl());
        sdkProps.setJwksCacheTtl(sso.getJwksCacheTtl());
        sdkProps.setJwksStaleWindow(sso.getJwksStaleWindow());
        sdkProps.setJwksHttpTimeout(sso.getJwksHttpTimeout());
        sdkProps.setLogoutTokenMaxAge(sso.getLogoutTokenMaxAge());
        sdkProps.setIssuerJwksUriOverrides(sso.getIssuerJwksUriOverrides());
        return sdkProps;
    }

    @Bean
    @ConditionalOnMissingBean
    public JwksProvider jwksProvider(SsoSdkProperties sdkProperties) {
        return JwksProvider.http(sdkProperties.getJwksHttpTimeout(), sdkProperties.getIssuerJwksUriOverrides());
    }

    @Bean
    public JwksCacheService jwksCacheService(SsoSdkProperties sdkProperties, JwksProvider jwksProvider, Clock clock) {
        return new JwksCacheService(sdkProperties, jwksProvider, clock);
    }

    @Bean
    public OfflineJwtValidator offlineJwtValidator(
            SsoSdkProperties sdkProperties,
            JwksCacheService jwksCacheService,
            Clock clock
    ) {
        return new OfflineJwtValidator(sdkProperties, jwksCacheService, clock);
    }

    @Bean
    public LocalAuthorizationService localAuthorizationService(
            LocalGrantStore grantStore,
            SsoSdkProperties sdkProperties,
            Clock clock
    ) {
        return new LocalAuthorizationService(grantStore, sdkProperties, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public ReplayGuard replayGuard(Clock clock) {
        return new InMemoryReplayGuard(clock);
    }

    @Bean
    public BackchannelLogoutVerifier backchannelLogoutVerifier(
            SsoSdkProperties sdkProperties,
            JwksCacheService jwksCacheService,
            ReplayGuard replayGuard,
            Clock clock
    ) {
        return new BackchannelLogoutVerifier(sdkProperties, jwksCacheService, replayGuard, clock);
    }
}
