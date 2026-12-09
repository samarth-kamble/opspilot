package com.opspilot.identity.account.repository;

import com.opspilot.identity.account.entity.Account;
import com.opspilot.identity.account.enums.Provider;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    Optional<Account> findByProviderAndAccountId(Provider provider, String accountId);
    List<Account> findAllByUserId(UUID userId);
}
