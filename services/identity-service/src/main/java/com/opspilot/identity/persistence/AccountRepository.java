package com.opspilot.identity.persistence;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    Optional<Account> findByProviderAndAccountId(Provider provider, String accountId);
    List<Account> findAllByUserId(UUID userId);
}
