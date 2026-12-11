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
    @org.springframework.data.jpa.repository.Query("select a.userId from Account a where a.provider = :provider and a.accountId = :subject")
    Optional<UUID> ownerOf(@org.springframework.data.repository.query.Param("provider") Provider provider,
            @org.springframework.data.repository.query.Param("subject") String subject);
}
