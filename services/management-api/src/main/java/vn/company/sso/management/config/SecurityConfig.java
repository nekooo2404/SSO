package vn.company.sso.management.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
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
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.company.sso.management.audit.AuditService;
import vn.company.sso.management.secret.SecretStore;
import vn.company.sso.management.security.AdminJwtValidators;
import vn.company.sso.management.security.DynamicOidcClientRegistrationRepository;
import vn.company.sso.management.security.HrmHmacFilter;
import vn.company.sso.management.security.HrmHmacVerifier;
import vn.company.sso.management.security.StepUpOAuth2AuthorizationRequestResolver;
import vn.company.sso.management.tenant.TenantRepository;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /**
     * Filter chain 1: Authoritative HRM inbound sync API (/api/v1/hrm/**).
     * Strictly stateless Bearer JWT from platform issuer (aud=management-api, scope=hrm:sync) + HMAC-SHA256.
     */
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

    /**
     * Filter chain 2: Admin Management API (/api/v1/admin/**).
     * Accepts server-side Portal BFF OIDC sessions (protected by Cookie CSRF) and, when enabled via
     * sso.security.admin-bearer-enabled, strictly scoped Bearer access tokens carrying dedicated
     * admin audience (sso-management-admin-api) and scope (sso:admin). Rejects CRM tokens, HRM tokens,
     * ID tokens, logout tokens, and unscoped tokens.
     */
    @Bean
    @Order(2)
    public SecurityFilterChain adminApiSecurityFilterChain(
            HttpSecurity http,
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate
    ) throws Exception {
        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        http.securityMatcher("/api/v1/admin/**")
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfHandler)
                        .ignoringRequestMatchers(request -> {
                            if (!securityProperties.isAdminBearerEnabled()) {
                                return false;
                            }
                            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
                            if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                                return true;
                            }
                            Authentication current = SecurityContextHolder.getContext().getAuthentication();
                            return current instanceof JwtAuthenticationToken;
                        })
                )
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().access((authenticationSupplier, context) -> {
                            Authentication authentication = authenticationSupplier.get();
                            if (authentication == null || !authentication.isAuthenticated()) {
                                return new AuthorizationDecision(false);
                            }
                            if (authentication instanceof OAuth2AuthenticationToken oauth2Auth
                                    && oauth2Auth.getPrincipal() instanceof OidcUser) {
                                return new AuthorizationDecision(true);
                            }
                            if (authentication instanceof JwtAuthenticationToken jwtAuth) {
                                boolean allowed = AdminJwtValidators.validateAdminJwt(
                                        jwtAuth.getToken(), securityProperties) == null;
                                return new AuthorizationDecision(allowed);
                            }
                            return new AuthorizationDecision(false);
                        })
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                );

        if (securityProperties.isAdminBearerEnabled()) {
            JwtIssuerAuthenticationManagerResolver resolver =
                    buildAdminMultiIssuerResolver(securityProperties, jdbcTemplate);
            http.oauth2ResourceServer(oauth2 -> oauth2
                    .authenticationManagerResolver(resolver)
            );
        }

        return http.build();
    }

    /**
     * Filter chain 3: Portal BFF, OIDC Login/Logout, User Self-Service, Public Endpoints, and Actuator.
     * Strictly server-side OIDC BFF session + Cookie CSRF for authenticated endpoints; Bearer JWTs are
     * NOT accepted on this chain.
     */
    @Bean
    @Order(3)
    public SecurityFilterChain portalSecurityFilterChain(
            HttpSecurity http,
            ClientRegistrationRepository clientRegistrationRepository,
            GovernanceProperties governanceProperties,
            ObjectMapper objectMapper
    ) throws Exception {
        StepUpOAuth2AuthorizationRequestResolver authorizationRequestResolver =
                new StepUpOAuth2AuthorizationRequestResolver(
                        clientRegistrationRepository,
                        "/oauth2/authorization",
                        governanceProperties
                );

        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        csrfHandler.setCsrfRequestAttributeName(null);

        http.csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfHandler)
                        .ignoringRequestMatchers(request -> "/api/v1/auth/discover".equals(request.getRequestURI()))
                )
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .authorizeHttpRequests(auth -> auth
                        // /actuator/prometheus stays internally reachable for Prometheus scrape & Phase 4 probes;
                        // public exposure is blocked (HTTP 403) at Nginx & K8s Ingress edge.
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/**",
                                "/actuator/prometheus",
                                "/oauth2/**",
                                "/login/oauth2/**",
                                "/api/v1/auth/tenants",
                                "/api/v1/auth/discover",
                                "/api/v1/public/**"
                        ).permitAll()
                        .requestMatchers(
                                "/api/v1/auth/me",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/security/**",
                                "/api/v1/workspace/**"
                        ).access((authenticationSupplier, context) -> {
                            Authentication authentication = authenticationSupplier.get();
                            boolean isPortalSession = authentication != null
                                    && authentication.isAuthenticated()
                                    && authentication instanceof OAuth2AuthenticationToken oauth2Auth
                                    && oauth2Auth.getPrincipal() instanceof OidcUser;
                            return new AuthorizationDecision(isPortalSession);
                        })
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
                        .failureHandler(oauth2FailureHandler(clientRegistrationRepository))
                )
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("JSESSIONID", "XSRF-TOKEN")
                        .logoutSuccessHandler(oidcRpInitiatedLogoutSuccessHandler(objectMapper))
                );

        return http.build();
    }

    static final String OAUTH2_STALE_RETRY_ATTR = "qts.oauth2.stale_retry_at";
    private static final long OAUTH2_STALE_RETRY_WINDOW_MS = 60_000L;
    private static final java.util.regex.Pattern SAFE_REGISTRATION_ID_PATTERN =
            java.util.regex.Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final String OAUTH2_CALLBACK_PREFIX = "/login/oauth2/code/";

    public AuthenticationFailureHandler oauth2FailureHandler(ClientRegistrationRepository clientRegistrationRepository) {
        return (request, response, exception) -> {
            if (isStaleOAuth2StateFailure(exception)) {
                String registrationId = extractCallbackRegistrationId(request.getRequestURI());
                if (registrationId != null
                        && SAFE_REGISTRATION_ID_PATTERN.matcher(registrationId).matches()
                        && hasClientRegistration(clientRegistrationRepository, registrationId)) {
                    HttpSession session = request.getSession(true);
                    long now = System.currentTimeMillis();
                    Object lastRetryObj = session.getAttribute(OAUTH2_STALE_RETRY_ATTR);
                    boolean recentlyRetried = lastRetryObj instanceof Long lastRetry
                            && (now - lastRetry) < OAUTH2_STALE_RETRY_WINDOW_MS;
                    if (!recentlyRetried) {
                        session.setAttribute(OAUTH2_STALE_RETRY_ATTR, now);
                        response.sendRedirect("/oauth2/authorization/" + registrationId);
                        return;
                    }
                }
                response.sendRedirect("/?auth_error=expired");
                return;
            }
            response.sendRedirect("/?auth_error=1");
        };
    }

    private static boolean isStaleOAuth2StateFailure(AuthenticationException exception) {
        if (!(exception instanceof OAuth2AuthenticationException oauth2Ex) || oauth2Ex.getError() == null) {
            return false;
        }
        String code = oauth2Ex.getError().getErrorCode();
        return "authorization_request_not_found".equals(code)
                || "invalid_state_parameter".equals(code);
    }

    private static String extractCallbackRegistrationId(String requestUri) {
        if (requestUri == null || !requestUri.startsWith(OAUTH2_CALLBACK_PREFIX)) {
            return null;
        }
        String remainder = requestUri.substring(OAUTH2_CALLBACK_PREFIX.length());
        if (remainder.isBlank() || remainder.contains("/")) {
            return null;
        }
        return remainder.trim();
    }

    private static boolean hasClientRegistration(
            ClientRegistrationRepository repository,
            String registrationId
    ) {
        try {
            return repository != null && repository.findByRegistrationId(registrationId) != null;
        } catch (RuntimeException ignored) {
            return false;
        }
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
                                    AdminJwtValidators.accessTokenOnlyValidator(),
                                    AdminJwtValidators.audienceValidator(securityProperties.getHrmAudience()),
                                    AdminJwtValidators.scopeValidator(securityProperties.getHrmRequiredScope())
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

    JwtIssuerAuthenticationManagerResolver buildAdminMultiIssuerResolver(
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate
    ) {
        return buildAdminMultiIssuerResolver(
                securityProperties,
                jdbcTemplate,
                iss -> buildValidatedAdminJwtDecoder(iss, securityProperties)
        );
    }

    JwtIssuerAuthenticationManagerResolver buildAdminMultiIssuerResolver(
            SecurityProperties securityProperties,
            JdbcTemplate jdbcTemplate,
            Function<String, JwtDecoder> decoderFactory
    ) {
        Map<String, AuthenticationManager> managersByIssuer = new ConcurrentHashMap<>();
        return new JwtIssuerAuthenticationManagerResolver(issuer -> {
            if (!isTrustedIssuer(issuer, securityProperties, jdbcTemplate)) {
                throw new InvalidBearerTokenException("Untrusted JWT issuer: " + issuer);
            }
            return managersByIssuer.computeIfAbsent(issuer, iss -> {
                JwtDecoder decoder = decoderFactory.apply(iss);
                JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
                return provider::authenticate;
            });
        });
    }

    static JwtDecoder buildValidatedAdminJwtDecoder(String issuer, SecurityProperties securityProperties) {
        NimbusJwtDecoder nimbus = JwtDecoders.fromIssuerLocation(issuer);
        configureAdminJwtValidators(nimbus, issuer, securityProperties);
        return nimbus;
    }

    public static void configureAdminJwtValidators(
            NimbusJwtDecoder decoder,
            String issuer,
            SecurityProperties securityProperties
    ) {
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                AdminJwtValidators.accessTokenOnlyValidator(),
                AdminJwtValidators.audienceValidator(securityProperties.getAdminAudience()),
                AdminJwtValidators.scopeValidator(securityProperties.getAdminRequiredScope())
        ));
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
}
