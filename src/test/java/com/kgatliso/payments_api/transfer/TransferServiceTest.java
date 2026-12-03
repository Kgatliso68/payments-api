package com.kgatliso.payments_api.transfer;

import com.kgatliso.payments_api.account.Account;
import com.kgatliso.payments_api.account.AccountNotFoundException;
import com.kgatliso.payments_api.account.AccountRepository;
import com.kgatliso.payments_api.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock AccountRepository accounts;
    @Mock TransferRepository transfers;
    @Mock LedgerEntryRepository ledger;
    @InjectMocks TransferService service;

    private final UUID userId = UUID.randomUUID();
    private final Account thabo = new Account(userId, "Thabo", "ZAR", new BigDecimal("1000.00"));
    private final Account lerato = new Account(UUID.randomUUID(), "Lerato", "ZAR", new BigDecimal("0.00"));

    private void givenBothAccountsExist() {
        when(accounts.findByIdForUpdate(thabo.getId())).thenReturn(Optional.of(thabo));
        when(accounts.findByIdForUpdate(lerato.getId())).thenReturn(Optional.of(lerato));
    }

    private CreateTransferRequest request(String amount, String currency) {
        return new CreateTransferRequest(thabo.getId(), lerato.getId(), currency, new BigDecimal(amount));
    }

    @Test
    void movesMoneyAndWritesBalancedLedgerEntries() {
        givenBothAccountsExist();
        when(transfers.save(any(Transfer.class))).thenAnswer(inv -> inv.getArgument(0));

        TransferResult result = service.transfer(userId, "key-1", request("100.00", "ZAR"));

        assertThat(result.replayed()).isFalse();
        assertThat(thabo.getBalance()).isEqualByComparingTo("900.00");
        assertThat(lerato.getBalance()).isEqualByComparingTo("100.00");

        ArgumentCaptor<LedgerEntry> captor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(ledger, times(2)).save(captor.capture());
        List<LedgerEntry> entries = captor.getAllValues();
        assertThat(entries).extracting(LedgerEntry::getDirection)
                .containsExactly(EntryDirection.DEBIT, EntryDirection.CREDIT);
        assertThat(entries).extracting(LedgerEntry::getAccountId)
                .containsExactly(thabo.getId(), lerato.getId());
    }

    @Test
    void rejectsTransferWhenFundsAreInsufficient() {
        givenBothAccountsExist();

        assertThatThrownBy(() -> service.transfer(userId, "key-2", request("5000.00", "ZAR")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThat(thabo.getBalance()).isEqualByComparingTo("1000.00");
        assertThat(lerato.getBalance()).isEqualByComparingTo("0.00");
        verify(transfers, never()).save(any());
        verify(ledger, never()).save(any());
    }

    @Test
    void rejectsTransferWhenCurrencyDoesNotMatch() {
        givenBothAccountsExist();

        assertThatThrownBy(() -> service.transfer(userId, "key-3", request("10.00", "USD")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThat(thabo.getBalance()).isEqualByComparingTo("1000.00");
        verify(ledger, never()).save(any());
    }

    @Test
    void rejectsTransferToTheSameAccount() {
        CreateTransferRequest sameAccount =
                new CreateTransferRequest(thabo.getId(), thabo.getId(), "ZAR", new BigDecimal("10.00"));

        assertThatThrownBy(() -> service.transfer(userId, "key-4", sameAccount))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void rejectsMissingOrBlankIdempotencyKey() {
        assertThatThrownBy(() -> service.transfer(userId, " ", request("10.00", "ZAR")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.transfer(userId, null, request("10.00", "ZAR")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void failsWhenAnAccountDoesNotExist() {
        assertThatThrownBy(() -> service.transfer(userId, "key-6", request("10.00", "ZAR")))
                .isInstanceOf(AccountNotFoundException.class);
    }

    @Test
    void repeatedIdempotencyKeyReturnsOriginalTransferWithoutMovingMoney() {
        givenBothAccountsExist();
        Transfer original = new Transfer(userId, "key-7", thabo.getId(), lerato.getId(),
                new BigDecimal("100.00"), "ZAR");
        when(transfers.findByInitiatedByAndIdempotencyKey(userId, "key-7")).thenReturn(Optional.of(original));

        TransferResult result = service.transfer(userId, "key-7", request("100.00", "ZAR"));

        assertThat(result.replayed()).isTrue();
        assertThat(result.transfer()).isSameAs(original);
        assertThat(thabo.getBalance()).isEqualByComparingTo("1000.00");
        assertThat(lerato.getBalance()).isEqualByComparingTo("0.00");
        verify(transfers, never()).save(any());
        verify(ledger, never()).save(any());
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() {
        givenBothAccountsExist();
        Transfer original = new Transfer(userId, "key-8", thabo.getId(), lerato.getId(),
                new BigDecimal("100.00"), "ZAR");
        when(transfers.findByInitiatedByAndIdempotencyKey(userId, "key-8")).thenReturn(Optional.of(original));

        assertThatThrownBy(() -> service.transfer(userId, "key-8", request("50.00", "ZAR")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(thabo.getBalance()).isEqualByComparingTo("1000.00");
    }

    @Test
    void cannotTransferFromAnAccountTheCallerDoesNotOwn() {
        givenBothAccountsExist();
        UUID stranger = UUID.randomUUID();

        assertThatThrownBy(() -> service.transfer(stranger, "key-9", request("10.00", "ZAR")))
                .isInstanceOf(AccountNotFoundException.class);

        assertThat(thabo.getBalance()).isEqualByComparingTo("1000.00");
        assertThat(lerato.getBalance()).isEqualByComparingTo("0.00");
        verify(transfers, never()).save(any());
        verify(ledger, never()).save(any());
    }
}