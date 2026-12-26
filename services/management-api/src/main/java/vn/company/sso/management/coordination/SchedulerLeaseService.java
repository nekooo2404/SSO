package vn.company.sso.management.coordination;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Distributed DB-backed lease coordinator preventing multi-replica scheduler races
 * across management-api instances. Portable across PostgreSQL and H2.
 */
@Service
public class SchedulerLeaseService {

    private final SchedulerLeaseRepository leaseRepository;
    private final TransactionTemplate requiresNewTx;
    private final String defaultOwnerId;

    public SchedulerLeaseService(
            SchedulerLeaseRepository leaseRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.leaseRepository = Objects.requireNonNull(leaseRepository);
        this.requiresNewTx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.defaultOwnerId = resolveNodeId();
    }

    public String nodeOwnerId() {
        return defaultOwnerId;
    }

    public boolean tryAcquire(String leaseKey, Duration ttl) {
        return tryAcquire(leaseKey, defaultOwnerId, ttl, Instant.now());
    }

    public boolean tryAcquire(String leaseKey, String ownerId, Duration ttl) {
        return tryAcquire(leaseKey, ownerId, ttl, Instant.now());
    }

    public boolean tryAcquire(String leaseKey, String ownerId, Duration ttl, Instant now) {
        if (!StringUtils.hasText(leaseKey) || !StringUtils.hasText(ownerId)) {
            throw new IllegalArgumentException("leaseKey and ownerId must not be blank");
        }
        Duration effectiveTtl = (ttl == null || ttl.isNegative() || ttl.isZero()) ? Duration.ofMinutes(2) : ttl;
        Instant effectiveNow = now != null ? now : Instant.now();
        Instant expiresAt = effectiveNow.plus(effectiveTtl);

        // 1. Atomic conditional UPDATE if row exists and is expired or already owned by this node
        int updated = Boolean.TRUE.equals(requiresNewTx.execute(status ->
                leaseRepository.tryTakeoverOrRenew(leaseKey.trim(), ownerId.trim(), effectiveNow, expiresAt) > 0
        )) ? 1 : 0;
        if (updated > 0) {
            return true;
        }

        // 2. If row does not exist yet, race to INSERT; PK constraint guarantees strictly 1 winner
        try {
            return Boolean.TRUE.equals(requiresNewTx.execute(status -> {
                if (leaseRepository.existsById(leaseKey.trim())) {
                    return false;
                }
                leaseRepository.saveAndFlush(new SchedulerLeaseEntity(
                        leaseKey.trim(),
                        ownerId.trim(),
                        effectiveNow,
                        expiresAt,
                        effectiveNow
                ));
                return true;
            }));
        } catch (DataIntegrityViolationException raceLost) {
            return false;
        }
    }

    public void release(String leaseKey) {
        release(leaseKey, defaultOwnerId);
    }

    public void release(String leaseKey, String ownerId) {
        if (!StringUtils.hasText(leaseKey) || !StringUtils.hasText(ownerId)) {
            return;
        }
        requiresNewTx.executeWithoutResult(status ->
                leaseRepository.releaseByOwner(leaseKey.trim(), ownerId.trim())
        );
    }

    public boolean isHeld(String leaseKey) {
        return isHeld(leaseKey, Instant.now());
    }

    public boolean isHeld(String leaseKey, Instant now) {
        Optional<SchedulerLeaseEntity> existing = leaseRepository.findById(leaseKey.trim());
        return existing.isPresent() && existing.get().getExpiresAt().isAfter(now != null ? now : Instant.now());
    }

    private static String resolveNodeId() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            return host + "-" + UUID.randomUUID().toString().substring(0, 8);
        } catch (Exception ignored) {
            return "node-" + UUID.randomUUID().toString().substring(0, 8);
        }
    }
}
