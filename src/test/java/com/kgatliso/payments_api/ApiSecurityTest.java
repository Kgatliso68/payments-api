package com.kgatliso.payments_api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiSecurityTest {

    private static final String PASSWORD = "Password123";

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private record TestUser(String email, String token) {
    }

    @Test
    void protectedEndpointsRequireAValidToken() throws Exception {
        assertThat(send("GET", "/api/v1/accounts", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/v1/transfers", null, "k-1", "{}").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/accounts", "not-a-real-token", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void healthCheckAndApiDocsArePublic() throws Exception {
        assertThat(send("GET", "/actuator/health", null, null, null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/v3/api-docs", null, null, null).statusCode()).isEqualTo(200);
    }

    @Test
    void registrationAndLoginRulesAreEnforced() throws Exception {
        TestUser user = registerAndLogin("Thabo");

        String duplicate = "{\"email\":\"%s\",\"fullName\":\"Thabo\",\"password\":\"%s\"}"
                .formatted(user.email(), PASSWORD);
        assertThat(send("POST", "/api/v1/auth/register", null, null, duplicate).statusCode()).isEqualTo(409);

        String weak = "{\"email\":\"%s@test.local\",\"fullName\":\"Weak\",\"password\":\"short\"}"
                .formatted(UUID.randomUUID());
        assertThat(send("POST", "/api/v1/auth/register", null, null, weak).statusCode()).isEqualTo(400);

        String wrongPassword = "{\"email\":\"%s\",\"password\":\"WrongPassword1\"}".formatted(user.email());
        assertThat(send("POST", "/api/v1/auth/login", null, null, wrongPassword).statusCode()).isEqualTo(401);

        String unknownEmail = "{\"email\":\"nobody-%s@test.local\",\"password\":\"%s\"}"
                .formatted(UUID.randomUUID(), PASSWORD);
        assertThat(send("POST", "/api/v1/auth/login", null, null, unknownEmail).statusCode()).isEqualTo(401);
    }

    @Test
    void usersCannotSeeOrSpendEachOthersMoney() throws Exception {
        TestUser alice = registerAndLogin("Alice");
        TestUser bob = registerAndLogin("Bob");
        String aliceAccount = createAccount(alice.token(), "1000.00");
        String bobAccount = createAccount(bob.token(), "0.00");

        // Bob cannot read Alice's account, and his list only contains his own.
        assertThat(send("GET", "/api/v1/accounts/" + aliceAccount, bob.token(), null, null).statusCode())
                .isEqualTo(404);
        HttpResponse<String> bobList = send("GET", "/api/v1/accounts", bob.token(), null, null);
        assertThat(bobList.statusCode()).isEqualTo(200);
        assertThat(bobList.body()).contains(bobAccount).doesNotContain(aliceAccount);

        // Bob cannot move money out of Alice's account.
        assertThat(transfer(bob.token(), aliceAccount, bobAccount, "10.00", "steal-1").statusCode())
                .isEqualTo(404);
        assertThat(balance(alice.token(), aliceAccount)).isEqualByComparingTo("1000.00");

        // Alice can pay Bob, and retrying the same request does not pay twice.
        HttpResponse<String> first = transfer(alice.token(), aliceAccount, bobAccount, "100.00", "pay-1");
        assertThat(first.statusCode()).isEqualTo(201);
        HttpResponse<String> retry = transfer(alice.token(), aliceAccount, bobAccount, "100.00", "pay-1");
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(retry.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(field(retry.body(), "id")).isEqualTo(field(first.body(), "id"));

        assertThat(balance(alice.token(), aliceAccount)).isEqualByComparingTo("900.00");
        assertThat(balance(bob.token(), bobAccount)).isEqualByComparingTo("100.00");
    }

    @Test
    void idempotencyKeysAreScopedPerUser() throws Exception {
        TestUser alice = registerAndLogin("Alice");
        TestUser bob = registerAndLogin("Bob");
        String aliceAccount = createAccount(alice.token(), "1000.00");
        String bobAccount = createAccount(bob.token(), "1000.00");

        // Two different users may use the same key without clashing.
        assertThat(transfer(alice.token(), aliceAccount, bobAccount, "10.00", "shared-key").statusCode())
                .isEqualTo(201);
        assertThat(transfer(bob.token(), bobAccount, aliceAccount, "20.00", "shared-key").statusCode())
                .isEqualTo(201);
    }

    // ---------- helpers ----------

    private HttpResponse<String> send(String method, String path, String token,
                                      String idempotencyKey, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
            request.method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private TestUser registerAndLogin(String name) throws Exception {
        String email = UUID.randomUUID() + "@test.local";
        String register = "{\"email\":\"%s\",\"fullName\":\"%s\",\"password\":\"%s\"}"
                .formatted(email, name, PASSWORD);
        assertThat(send("POST", "/api/v1/auth/register", null, null, register).statusCode()).isEqualTo(201);

        String login = "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD);
        HttpResponse<String> response = send("POST", "/api/v1/auth/login", null, null, login);
        assertThat(response.statusCode()).isEqualTo(200);
        return new TestUser(email, field(response.body(), "accessToken"));
    }

    private String createAccount(String token, String balance) throws Exception {
        String body = "{\"currency\":\"ZAR\",\"initialBalance\":" + balance + "}";
        HttpResponse<String> response = send("POST", "/api/v1/accounts", token, null, body);
        assertThat(response.statusCode()).isEqualTo(201);
        return field(response.body(), "id");
    }

    private HttpResponse<String> transfer(String token, String from, String to,
                                          String amount, String key) throws Exception {
        String body = "{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"currency\":\"ZAR\",\"amount\":%s}"
                .formatted(from, to, amount);
        return send("POST", "/api/v1/transfers", token, key, body);
    }

    private BigDecimal balance(String token, String accountId) throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/accounts/" + accountId, token, null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        Matcher matcher = Pattern.compile("\"balance\"\\s*:\\s*([0-9.]+)").matcher(response.body());
        assertThat(matcher.find()).as("balance in %s", response.body()).isTrue();
        return new BigDecimal(matcher.group(1));
    }

    private static String field(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        assertThat(matcher.find()).as("field %s in %s", name, json).isTrue();
        return matcher.group(1);
    }
}