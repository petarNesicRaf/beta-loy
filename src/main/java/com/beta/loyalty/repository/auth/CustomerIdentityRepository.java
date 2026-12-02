package com.beta.loyalty.repository.auth;

import com.beta.loyalty.security.OauthProvider;
import com.beta.loyalty.domain.CustomerIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CustomerIdentityRepository extends JpaRepository<CustomerIdentity, Long> {
    Optional<CustomerIdentity> findByProviderAndProviderSubject(OauthProvider provider, String providerSubject);

    // Used on account deletion: drop the social links so the (provider, subject) is freed and a
    // later sign-in with the same Google/Apple account starts a fresh customer.
    long deleteByCustomer_Id(java.util.UUID customerId);
}
