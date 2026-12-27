package vn.company.sso.management.security;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebPushSubscriptionRepository extends JpaRepository<WebPushSubscriptionEntity, UUID> {

    List<WebPushSubscriptionEntity> findByUserIssuerAndUserSubject(String userIssuer, String userSubject);

    Optional<WebPushSubscriptionEntity> findByEndpoint(String endpoint);
}
