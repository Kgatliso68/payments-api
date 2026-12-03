package com.kgatliso.payments_api.transfer;

import com.kgatliso.payments_api.TestcontainersConfiguration;
import com.kgatliso.payments_api.account.Account;
import com.kgatliso.payments_api.account.AccountService;
import com.kgatliso.payments_api.account.CreateAccountRequest;
import com.kgatliso.payments_api.auth.User;
import com.kgatliso.payments_api.auth.UserRepository;
import com.kgatliso.payments_api.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TransferConcurrencyTest {

    private static final int THREADS = 20;

    @Autowired TransferService transferService;
    @Autowired AccountService accountService;
    @Autowired UserRepository userRepository;
    @Autowired TransferRepository transferRepository;
    @Autowired LedgerEntryRepository ledgerRepository;

    @Test
    void manyConcurrentTransfersNeverLoseOrCreateMoney() throws Exception {
        User owner = newUser("Thabo");
        Account thabo = newAccount(owner, "1000.00");
        Account lerato = newAccount(newUser("Lerato"), "0.00");

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> send(owner, thabo, lerato, "1.00", newKey()));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(balanceOf(thabo)).isEqualByComparingTo("900.00");
        assertThat(balanceOf(lerato)).isEqualByComparingTo("100.00");
        assertLedgerBalanced(thabo, lerato);
    }

    @Test
    void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
        User userA = newUser("User A");
        User userB = newUser("User B");
        Account a = newAccount(userA, "1000.00");
        Account b = newAccount(userB, "1000.00");

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> send(userA, a, b, "10.00", newKey()));
            tasks.add(() -> send(userB, b, a, "10.00", newKey()));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(balanceOf(a)).isEqualByComparingTo("1000.00");
        assertThat(balanceOf(b)).isEqualByComparingTo("1000.00");
        assertLedgerBalanced(a, b);
    }

    @Test
    void sameIdempotencyKeySentConcurrentlyMovesMoneyOnlyOnce() throws Exception {
        User owner = newUser("Thabo");
        Account thabo = newAccount(owner, "1000.00");
        Account lerato = newAccount(newUser("Lerato"), "0.00");
        String key = newKey();

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> send(owner, thabo, lerato, "100.00", key));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        long created = outcomes.stream().filter(o -> !o.result().replayed()).count();
        assertThat(created).isEqualTo(1);

        Transfer saved = transferRepository.findByInitiatedByAndIdempotencyKey(owner.getId(), key).orElseThrow();
        assertThat(ledgerRepository.findAll())
                .filteredOn(e -> e.getTransferId().equals(saved.getId()))
                .hasSize(2);
        assertThat(balanceOf(thabo)).isEqualByComparingTo("900.00");
        assertThat(balanceOf(lerato)).isEqualByComparingTo("100.00");
    }

    @Test
    void concurrentTransfersNeverOverdrawAnAccount() throws Exception {
        User owner = newUser("Thabo");
        Account thabo = newAccount(owner, "50.00");
        Account lerato = newAccount(newUser("Lerato"), "0.00");

        List<Callable<TransferResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> send(owner, thabo, lerato, "1.00", newKey()));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        long succeeded = outcomes.stream().filter(o -> o.error() == null).count();
        assertThat(succeeded).isEqualTo(50);

        List<Outcome> failures = outcomes.stream().filter(o -> o.error() != null).toList();
        assertThat(failures).hasSize(50).allSatisfy(o ->
                assertThat(o.error()).isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)));

        assertThat(balanceOf(thabo)).isEqualByComparingTo("0.00");
        assertThat(balanceOf(lerato)).isEqualByComparingTo("50.00");
        assertLedgerBalanced(thabo, lerato);
    }

    // ---------- helpers ----------

    private record Outcome(TransferResult result, Throwable error) {
    }

    private List<Outcome> runConcurrently(List<Callable<TransferResult>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<TransferResult>> futures = new ArrayList<>();
        for (Callable<TransferResult> task : tasks) {
            futures.add(pool.submit(() -> {
                start.await();          // everyone waits, then all go at once
                return task.call();
            }));
        }
        start.countDown();

        List<Outcome> outcomes = new ArrayList<>();
        for (Future<TransferResult> future : futures) {
            try {
                outcomes.add(new Outcome(future.get(60, TimeUnit.SECONDS), null));
            } catch (ExecutionException e) {
                outcomes.add(new Outcome(null, e.getCause()));
            }
        }
        pool.shutdownNow();
        return outcomes;
    }

    private User newUser(String name) {
        return userRepository.save(new User(UUID.randomUUID() + "@test.local", name, "{test}"));
    }

    private Account newAccount(User owner, String balance) {
        return accountService.create(owner.getId(), owner.getFullName(),
                new CreateAccountRequest("ZAR", new BigDecimal(balance)));
    }

    private TransferResult send(User caller, Account from, Account to, String amount, String key) {
        return transferService.transfer(caller.getId(), key,
                new CreateTransferRequest(from.getId(), to.getId(), "ZAR", new BigDecimal(amount)));
    }

    private BigDecimal balanceOf(Account account) {
        return accountService.get(account.getId(), account.getOwnerId()).getBalance();
    }

    private String newKey() {
        return UUID.randomUUID().toString();
    }

    private void assertLedgerBalanced(Account a, Account b) {
        Set<UUID> ids = Set.of(a.getId(), b.getId());
        BigDecimal net = ledgerRepository.findAll().stream()
                .filter(e -> ids.contains(e.getAccountId()))
                .map(e -> e.getDirection() == EntryDirection.CREDIT ? e.getAmount() : e.getAmount().negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(net).isEqualByComparingTo(BigDecimal.ZERO);
    }
}
