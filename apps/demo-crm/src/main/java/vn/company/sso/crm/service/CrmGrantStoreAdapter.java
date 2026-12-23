package vn.company.sso.crm.service;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.company.sso.crm.domain.CrmGrantEntity;
import vn.company.sso.crm.domain.CrmGrantRepository;
import vn.company.sso.crm.domain.CrmLocalUserEntity;
import vn.company.sso.crm.domain.CrmLocalUserRepository;
import vn.company.sso.sdk.authz.GrantStoreUnavailableException;
import vn.company.sso.sdk.authz.LocalGrantRecord;
import vn.company.sso.sdk.authz.LocalGrantSnapshot;
import vn.company.sso.sdk.authz.LocalGrantStore;
import vn.company.sso.sdk.authz.LocalUserRecord;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class CrmGrantStoreAdapter implements LocalGrantStore {

    private final CrmLocalUserRepository localUserRepository;
    private final CrmGrantRepository grantRepository;
    private final TransactionTemplate readOnlyTxTemplate;

    public CrmGrantStoreAdapter(
            CrmLocalUserRepository localUserRepository,
            CrmGrantRepository grantRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.localUserRepository = localUserRepository;
        this.grantRepository = grantRepository;
        this.readOnlyTxTemplate = new TransactionTemplate(transactionManager);
        this.readOnlyTxTemplate.setReadOnly(true);
    }

    @Override
    public Optional<LocalGrantSnapshot> loadUserAndGrants(String issuer, String subject)
            throws GrantStoreUnavailableException {
        try {
            Optional<LocalGrantSnapshot> result = readOnlyTxTemplate.execute(status -> {
                Optional<CrmLocalUserEntity> userOpt = localUserRepository.findByIssuerAndSubject(issuer, subject);
                if (userOpt.isEmpty()) {
                    return Optional.empty();
                }
                CrmLocalUserEntity user = userOpt.get();
                LocalUserRecord userRecord = new LocalUserRecord(
                        user.getIssuer(),
                        user.getSubject(),
                        user.getTenantSlug(),
                        user.isActive(),
                        user.isTenantActive() && !user.isAppDetached(),
                        user.getGrantVersion()
                );

                List<LocalGrantRecord> grants = grantRepository.findByLocalUserId(user.getId())
                        .stream()
                        .map(CrmGrantStoreAdapter::toGrantRecord)
                        .toList();

                return Optional.of(new LocalGrantSnapshot(userRecord, grants));
            });
            return result != null ? result : Optional.empty();
        } catch (DataAccessException | TransactionException ex) {
            throw new GrantStoreUnavailableException("Failed to load CRM grants from local database", ex);
        }
    }

    private static LocalGrantRecord toGrantRecord(CrmGrantEntity entity) {
        Map<String, Object> abacScope = new LinkedHashMap<>();
        if (entity.getBranch() != null && !entity.getBranch().isBlank()) {
            abacScope.put("branch", entity.getBranch().trim());
        }
        if (entity.getMaxAmount() != null) {
            abacScope.put("maxAmount", entity.getMaxAmount());
        }
        return new LocalGrantRecord(
                entity.getId().toString(),
                entity.getPermission(),
                entity.getValidFrom(),
                entity.getValidUntil(),
                entity.isRevoked(),
                abacScope
        );
    }
}
