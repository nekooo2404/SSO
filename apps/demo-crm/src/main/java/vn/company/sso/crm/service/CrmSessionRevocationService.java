package vn.company.sso.crm.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.company.sso.crm.config.CrmProperties;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.crm.domain.CrmRevokedSessionEntity;
import vn.company.sso.crm.domain.CrmRevokedSessionRepository;
import vn.company.sso.sdk.jwt.VerifiedPrincipal;
import vn.company.sso.sdk.lifecycle.BackchannelLogoutClaims;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class CrmSessionRevocationService {

    private final CrmRevokedSessionRepository revokedSessionRepository;
    private final CrmLocalUserRepository localUserRepository;
    private final CrmProperties crmProperties;
    private final Clock clock;

    public CrmSessionRevocationService(
            CrmRevokedSessionRepository revokedSessionRepository,
            CrmLocalUserRepository localUserRepository,
            CrmProperties crmProperties,
            Clock clock
    ) {
        this.revokedSessionRepository = revokedSessionRepository;
        this.localUserRepository = localUserRepository;
        this.crmProperties = crmProperties;
        this.clock = clock;
    }

    /**
     * Records session revocation from a verified RFC 8962 Back-Channel Logout token.
     * Strictly terminates sessions and NEVER deletes or mutates local business grants.
     */
    @Transactional
    public void revokeFromLogout(BackchannelLogoutClaims claims) {
        Instant now = clock.instant();
        boolean hasSid = claims.sessionId() != null && !claims.sessionId().isBlank();
        if (hasSid) {
            String sid = claims.sessionId().trim();
            if (!revokedSessionRepository.existsById(sid)) {
                revokedSessionRepository.save(new CrmRevokedSessionEntity(
                        sid,
                        claims.issuer(),
                        claims.subject(),
                        now
                ));
            }
        } else if (claims.subject() != null && !claims.subject().isBlank()) {
            CrmLocalUserEntity user = localUserRepository
                    .findByIssuerAndSubject(claims.issuer(), claims.subject())
                    .orElseGet(() -> new CrmLocalUserEntity(
                            UUID.randomUUID(),
                            claims.issuer(),
                            claims.subject(),
                            crmProperties.getSso().getTenantSlug(),
                            null,
                            null,
                            true,
                            true,
                            false,
                            0L,
                            0L,
                            now,
                            now,
                            now
                    ));
            Instant cutoff = user.getSessionsRevokedBefore();
            if (cutoff == null || now.isAfter(cutoff)) {
                user.setSessionsRevokedBefore(now);
            }
            user.setUpdatedAt(now);
            localUserRepository.saveAndFlush(user);
        }
    }

    /**
     * Checks whether the session carried by {@code principal} has been revoked via Back-Channel Logout.
     */
    @Transactional(readOnly = true)
    public boolean isSessionRevoked(VerifiedPrincipal principal) {
        if (principal == null) {
            return true;
        }
        if (principal.sessionId() != null && !principal.sessionId().isBlank()) {
            if (revokedSessionRepository.existsById(principal.sessionId().trim())) {
                return true;
            }
        }
        Optional<CrmLocalUserEntity> userOpt =
                localUserRepository.findByIssuerAndSubject(principal.issuer(), principal.subject());
        if (userOpt.isPresent()) {
            CrmLocalUserEntity user = userOpt.get();
            // When user or tenant/app is currently disabled, defer to LocalAuthorizationService
            // so callers receive 403 USER_INACTIVE / TENANT_INACTIVE (matching QSystem semantics).
            // Once re-enabled, sessionsRevokedBefore still rejects any pre-disable JWT with 401.
            if (!user.isActive() || !user.isTenantActive() || user.isAppDetached()) {
                return false;
            }
            Instant cutoff = user.getSessionsRevokedBefore();
            if (cutoff != null) {
                Instant sessionTime = principal.issuedAt() != null ? principal.issuedAt() : principal.authTime();
                if (sessionTime == null || !sessionTime.isAfter(cutoff)) {
                    return true;
                }
            }
        }
        return false;
    }
}
