package com.kgatliso.payments_api.account;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class AccountService {

    private final AccountRepository accounts;

    public AccountService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Transactional
    public Account create(UUID ownerId, String ownerName, CreateAccountRequest request) {
        Account account = new Account(
                ownerId,
                ownerName,
                request.currency(),
                request.initialBalance().setScale(2));
        return accounts.save(account);
    }

    /** Returns the account only if it belongs to the given user; otherwise behaves as "not found". */
    @Transactional(readOnly = true)
    public Account get(UUID id, UUID ownerId) {
        return accounts.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new AccountNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Account> list(UUID ownerId) {
        return accounts.findByOwnerIdOrderByCreatedAtDesc(ownerId);
    }
}