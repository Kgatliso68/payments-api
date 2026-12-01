package com.kgatliso.payments_api.transfer;

import com.kgatliso.payments_api.account.Account;
import com.kgatliso.payments_api.account.AccountNotFoundException;
import com.kgatliso.payments_api.account.AccountRepository;
import com.kgatliso.payments_api.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransferService {

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final LedgerEntryRepository ledger;

    public TransferService(AccountRepository accounts,
                           TransferRepository transfers,
                           LedgerEntryRepository ledger) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.ledger = ledger;
    }

    @Transactional
    public TransferResult transfer(String idempotencyKey, CreateTransferRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Invalid idempotency key",
                    "The Idempotency-Key header is required and must be 1 to 100 characters.");
        }

        UUID fromId = request.fromAccountId();
        UUID toId = request.toAccountId();
        if (fromId.equals(toId)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Invalid transfer",
                    "You cannot transfer to the same account.");
        }
        BigDecimal amount = request.amount().setScale(2);

        // Lock both accounts in a fixed order, so two opposite transfers can never deadlock.
        UUID firstId = fromId.compareTo(toId) < 0 ? fromId : toId;
        UUID secondId = firstId.equals(fromId) ? toId : fromId;
        Account first = lockAccount(firstId);
        Account second = lockAccount(secondId);
        Account from = first.getId().equals(fromId) ? first : second;
        Account to = (from == first) ? second : first;

        // Idempotency: if this key was already used, return the original result.
        Optional<Transfer> existing = transfers.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            Transfer previous = existing.get();
            boolean sameRequest = previous.getFromAccountId().equals(fromId)
                    && previous.getToAccountId().equals(toId)
                    && previous.getAmount().compareTo(amount) == 0
                    && previous.getCurrency().equals(request.currency());
            if (!sameRequest) {
                throw new BusinessException(HttpStatus.CONFLICT, "Idempotency key reused",
                        "This Idempotency-Key was already used for a different request.");
            }
            return new TransferResult(previous, true);
        }

        if (!from.getCurrency().equals(request.currency()) || !to.getCurrency().equals(request.currency())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_CONTENT, "Currency mismatch",
                    "Both accounts must use the currency of the transfer.");
        }
        if (from.getBalance().compareTo(amount) < 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds",
                    "The source account does not have enough funds.");
        }

        from.debit(amount);
        to.credit(amount);

        Transfer transfer = transfers.save(
                new Transfer(idempotencyKey, fromId, toId, amount, request.currency()));
        ledger.save(new LedgerEntry(transfer.getId(), fromId, EntryDirection.DEBIT, amount));
        ledger.save(new LedgerEntry(transfer.getId(), toId, EntryDirection.CREDIT, amount));

        return new TransferResult(transfer, false);
    }

    private Account lockAccount(UUID id) {
        return accounts.findByIdForUpdate(id).orElseThrow(() -> new AccountNotFoundException(id));
    }
}