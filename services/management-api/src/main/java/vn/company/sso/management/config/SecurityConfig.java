package vn.company.sso.management.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtIssuerAuthenticationManagerResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriComponentsBuilder;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.DynamicOidcClientRegistrationRepository;
import vn.company.sso.management.security.HrmHmacFilter;
import vn.company.sso.management.security.HrmHmacVerifier;
import vn.company.sso.management.security.StepUpOAuth2AuthorizationRequestResolver;
import vn.company.sso.management.tenant.TenantRepository;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain hrmSecurityFilterChain(
            HttpSecurity http,
            SecurityProperties securityProperties,
            HrmHmacVerifier hrmHmacVerifier,
            AuditService auditService,
            ObjectMapper objectMapper
    ) throws Exception {
        HrmHmacFilter hrmHmacFilter = new HrmHmacFilter(
                hrmHmacVerifier, securityProperties, auditService, objectMapper
        );
        JwtDecoder platformDecoder = lazyHrmPlatformJwtDecoder(securityProperties);

        http.securityMatcher("/api/v1/hrm/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().hasAuthority("SCOPE_" + securityProperties.getHrmRequiredScope())
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(platformDecoder))
                )
                .addFilterAfter(hrmHmacFilter, AuthorizationFilter.class);

        return http.build();
    }

    @Bean
    public ClientRegistrationRepository clientRegistrationRepository(
            SecurityProperties securityProperties,
            TenantRepository tenantRepository,
            SecretStore secretStore
    ) {
        return new DynamicOidcClientRegistrationRepository(securityProperties, tenantRepository, secretStore);
    }

    @Bean
    @Order(2)
    public SecurityFilterChain adminSecurityFilterChain(
            HttpSecurity http,
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate,
            ClientRegistrationRepository clientRegistrationRepository,
            ObjectMapper objectMapper
    ) throws Exception {
        JwtIssuerAuthenticationManagerResolver resolver =
                buildMultiIssuerResolver(securityProperties, jdbcTemplate);

        StepUpOAuth2AuthorizationRequestResolver authorizationRequestResolver =
                new StepUpOAuth2AuthorizationRequestResolver(clientRegistrationRepository, "/oauth2/authorization");

        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        http.csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfHandler)
                        .ignoringRequestMatchers(request -> {
                            if ("/api/v1/auth/discover".equals(request.getRequestURI())) {
                                return true;
                            }
                            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
                            if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                                return true;
                            }
                            Authentication current = SecurityContextHolder.getContext().getAuthentication();
                            return current instanceof JwtAuthenticationToken;
                        })
                )
                .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        // /actuator/prometheus stays internally reachable for Prometheus scrape & Phase 4 probes;
                        // public exposure is blocked (HTTP 403) at Nginx & K8s Ingress edge.
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/oauth2/**", "/login/oauth2/**", "/api/v1/auth/tenants", "/api/v1/auth/discover", "/api/v1/public/**").permitAll()
                        .requestMatchers("/api/v1/admin/**", "/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/auth/security/**", "/api/v1/workspace/**").authenticated()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(ex -> ex
                        .defaultAuthenticationEntryPointFor(
                                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                request -> request.getRequestURI().startsWith("/api/")
                        )
                )
                .oauth2Login(oauth2 -> oauth2
                        .authorizationEndpoint(ae -> ae.authorizationRequestResolver(authorizationRequestResolver))
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/?auth_error=1")
                )
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("JSESSIONID", "XSRF-TOKEN")
                        .logoutSuccessHandler(oidcRpInitiatedLogoutSuccessHandler(objectMapper))
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationManagerResolver(resolver)
                );

        return http.build();
    }

    private LogoutSuccessHandler oidcRpInitiatedLogoutSuccessHandler(ObjectMapper objectMapper) {
        return (request, response, authentication) -> {
            String ssoLogoutUrl = buildOidcLogoutUrl(request, authentication);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", "logged_out");
            if (ssoLogoutUrl != null) {
                body.put("ssoLogoutUrl", ssoLogoutUrl);
            }
            response.setStatus(HttpStatus.OK.value());
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType("application/json");
            objectMapper.writeValue(response.getWriter(), body);
        };
    }

    private String buildOidcLogoutUrl(HttpServletRequest request, Authentication authentication) {
        if (!(authentication instanceof OAuth2AuthenticationToken oauth2Auth)
                || !(oauth2Auth.getPrincipal() instanceof OidcUser oidcUser)) {
            return null;
        }
        String issuer = oidcUser.getIssuer() != null
                ? oidcUser.getIssuer().toString()
                : oidcUser.getClaimAsString("iss");
        if (issuer == null || issuer.isBlank()) {
            return null;
        }
        String trimmedIssuer = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
        String postLogoutRedirectUri = resolveOrigin(request) + "/?logged_out=1";
        StringBuilder url = new StringBuilder(trimmedIssuer)
                .append("/protocol/openid-connect/logout?client_id=")
                .append(URLEncoder.encode(
                        DynamicOidcClientRegistrationRepository.ADMIN_PORTAL_CLIENT_ID, StandardCharsets.UTF_8))
                .append("&post_logout_redirect_uri=")
                .append(URLEncoder.encode(postLogoutRedirectUri, StandardCharsets.UTF_8));
        if (oidcUser.getIdToken() != null && oidcUser.getIdToken().getTokenValue() != null
                && !oidcUser.getIdToken().getTokenValue().isBlank()) {
            url.append("&id_token_hint=")
                    .append(URLEncoder.encode(oidcUser.getIdToken().getTokenValue(), StandardCharsets.UTF_8));
        }
        return url.toString();
    }

    private static final java.util.regex.Pattern SAFE_FORWARDED_HOST_PATTERN = java.util.regex.Pattern.compile(
            "^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*|\\[[0-9a-fA-F:]+\\])(?::[0-9]{1,5})?$"
    );

    String resolveOrigin(HttpServletRequest request) {
        String proto = request.getHeader("X-Forwarded-Proto");
        String host = request.getHeader("X-Forwarded-Host");
        if (proto != null && !proto.isBlank() && host != null && !host.isBlank()) {
            String firstProto = proto.split(",")[0].trim().toLowerCase(java.util.Locale.ROOT);
            String firstHost = host.split(",")[0].trim();
            if (("http".equals(firstProto) || "https".equals(firstProto))
                    && SAFE_FORWARDED_HOST_PATTERN.matcher(firstHost).matches()) {
                return firstProto + "://" + firstHost;
            }
        }
        String scheme = request.getScheme();
        String serverName = request.getServerName();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                || ("https".equalsIgnoreCase(scheme) && port == 443);
        return defaultPort ? (scheme + "://" + serverName) : (scheme + "://" + serverName + ":" + port);
    }

    private static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain filterChain
        ) throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (csrfToken != null) {
                csrfToken.getToken();
            }
            filterChain.doFilter(request, response);
        }
    }

    private JwtDecoder lazyHrmPlatformJwtDecoder(SecurityProperties securityProperties) {
        return new JwtDecoder() {
            private volatile JwtDecoder delegate;

            @Override
            public Jwt decode(String token) throws JwtException {
                JwtDecoder current = delegate;
                if (current == null) {
                    synchronized (this) {
                        current = delegate;
                        if (current == null) {
                            String platformIssuer = securityProperties.getPlatformIssuer();
                            NimbusJwtDecoder nimbus = JwtDecoders.fromIssuerLocation(platformIssuer);
                            nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                                    JwtValidators.createDefaultWithIssuer(platformIssuer),
                                    audienceValidator(securityProperties.getHrmAudience()),
                                    scopeValidator(securityProperties.getHrmRequiredScope())
                            ));
                            delegate = nimbus;
                            current = nimbus;
                        }
                    }
                }
                return current.decode(token);
            }
        };
    }

    private JwtIssuerAuthenticationManagerResolver buildMultiIssuerResolver(
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate
    ) {
        Map<String, AuthenticationManager> managersByIssuer = new ConcurrentHashMap<>();
        return new JwtIssuerAuthenticationManagerResolver(issuer -> {
            if (!isTrustedIssuer(issuer, securityProperties, jdbcTemplate)) {
                throw new InvalidBearerTokenException("Untrusted JWT issuer: " + issuer);
            }
            return managersByIssuer.computeIfAbsent(issuer, iss -> {
                JwtDecoder decoder = JwtDecoders.fromIssuerLocation(iss);
                JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
                return provider::authenticate;
            });
        });
    }

    private boolean isTrustedIssuer(
            String issuer,
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate
    ) {
        if (issuer == null || issuer.isBlank()) {
            return false;
        }
        if (issuer.equals(securityProperties.getPlatformIssuer())) {
            return true;
        }
        if (securityProperties.getTrustedIssuers().contains(issuer)) {
            return true;
        }
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tenants WHERE issuer_url = ? AND status <> 'DELETED'",
                Integer.class,
                issuer
        );
        return count != null && count > 0;
    }

    private OAuth2TokenValidator<Jwt> audienceValidator(String requiredAudience) {
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences != null && audiences.contains(requiredAudience)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Missing required audience: " + requiredAudience, null)
            );
        };
    }

    private OAuth2TokenValidator<Jwt> scopeValidator(String requiredScope) {
        return jwt -> {
            Object scopeClaim = jwt.getClaim("scope");
            if (scopeClaim == null) {
                scopeClaim = jwt.getClaim("scp");
            }
            boolean matched = false;
            if (scopeClaim instanceof String scopeStr) {
                matched = Arrays.asList(scopeStr.split("\\s+")).contains(requiredScope);
            } else if (scopeClaim instanceof Collection<?> scopes) {
                matched = scopes.contains(requiredScope);
            }
            if (matched) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("insufficient_scope", "Missing required scope: " + requiredScope, null)
            );
        };
    }
}
