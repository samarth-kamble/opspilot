package com.opspilot.identity.verification;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.*;
import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.RecoveryProperties;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("local-dev")
@Import(RecoveryIntegrationTests.MailConfiguration.class)
class RecoveryIntegrationTests extends PostgresIntegrationTest {
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired RecordingMail mail;
    @Autowired PasswordEncoder passwords;
    @Autowired RecoveryProperties properties;
    @MockitoSpyBean StringRedisTemplate redis;
    @MockitoSpyBean SessionRepository sessions;
    static final String PASSWORD = "original-recovery-passphrase";
    static final String REPLACEMENT = "new-secure-recovery-passphrase";
    private record User(UUID id, String email) {}
    private record Auth(String bearer, String cookie) {
        @Override public String toString() { return "Auth[redacted]"; }
    }
    static class RecordingMail extends JavaMailSenderImpl {
        final List<MimeMessage> messages = new CopyOnWriteArrayList<>();
        final AtomicInteger attempts = new AtomicInteger();
        volatile boolean fail;
        @Override public void send(MimeMessage message) {
            attempts.incrementAndGet();
            if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("SMTP ran inside a transaction");
            if (fail) throw new MailSendException("synthetic sensitive SMTP failure");
            try { message.saveChanges(); messages.add(message); }
            catch (MessagingException failure) { throw new MailSendException("Message creation failed"); }
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class MailConfiguration { @Bean @Primary RecordingMail recordingMail() { return new RecordingMail(); } }
    @DynamicPropertySource static void emailConfiguration(DynamicPropertyRegistry registry) {
        registry.add("identity.email.enabled", () -> true);
        registry.add("identity.email.frontend-base-url", () -> "http://localhost:3000");
        registry.add("identity.email.smtp.auth", () -> false);
        registry.add("identity.email.smtp.starttls", () -> false);
    }
    @BeforeEach void resetState() {
        mail.fail = false;
        try (var connection = redis.getConnectionFactory().getConnection()) { connection.serverCommands().flushDb(); }
    }

    @Test void registrationCreatesHashedVerificationAndEscapedMultipartEmailAfterCommit() throws Exception {
        User user = register("<script>alert(1)</script> & Team");
        var message = delivered(user.email(), "Verify your OpsPilot email"); String token = token(message);
        assertThat(jdbc.queryForObject("SELECT value_hash FROM verifications WHERE identifier=? AND consumed_at IS NULL", String.class, user.id().toString())).isEqualTo(OpaqueTokens.hash(token));
        assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32);
        String html = html(message);
        assertThat(html).contains("&lt;script&gt;", "&amp; Team", "http://localhost:3000/verify-email#token=")
                .doesNotContain("<script>", "{{name}}");
        assertThat(plain(message)).contains("OpsPilot", user.email().contains("never") ? "never" : "Verify email");
        assertThat(message.getContentType()).contains("multipart/");
        assertThat(jdbc.queryForObject("SELECT email_verified FROM users WHERE id=?", Boolean.class, user.id())).isFalse();
        Instant deadline = jdbc.queryForObject("SELECT expires_at FROM verifications WHERE value_hash=?", java.time.OffsetDateTime.class, OpaqueTokens.hash(token)).toInstant();
        assertThat(Duration.between(Instant.now(), deadline).toHours()).isBetween(23L, 24L);
    }

    @Test void verifiesEmailAndRejectsTokenReplayWithoutAuthentication() throws Exception {
        User user = register("Test"); String token = verification(user);
        assertStatus(post("verify-email", Map.of("token", token)), 204);
        assertThat(jdbc.queryForObject("SELECT email_verified FROM users WHERE id=?", Boolean.class, user.id())).isTrue();
        assertStatus(post("verify-email", Map.of("token", token)), 400);
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM verifications WHERE value_hash=?", Boolean.class, OpaqueTokens.hash(token))).isTrue();
    }

    @Test void concurrentVerificationConsumesTokenOnce() throws Exception {
        User user = register("Test"); String token = verification(user);
        assertThat(race(() -> post("verify-email", Map.of("token", token)), () -> post("verify-email", Map.of("token", token))))
                .containsExactlyInAnyOrder(204, 400);
    }

    @Test void invalidExpiredAndCrossPurposeTokensAreRejected() throws Exception {
        User user = register("Test"); String verify = verification(user);
        assertStatus(post("verify-email", Map.of("token", new OpaqueTokens().generate())), 400);
        assertStatus(post("reset-password", Map.of("token", verify, "newPassword", REPLACEMENT)), 400);
        expire(verify);
        assertStatus(post("verify-email", Map.of("token", verify)), 400);
        String reset = resetToken(user);
        assertStatus(post("verify-email", Map.of("token", reset)), 400);
        expire(reset);
        assertStatus(post("reset-password", Map.of("token", reset, "newPassword", REPLACEMENT)), 400);
    }

    @Test void resendReplacesPreviousTokenAndAlreadyVerifiedResponsesStayGeneric() throws Exception {
        User user = register("Test"); String original = verification(user);
        int previous = count(user.email(), "Verify your OpsPilot email");
        var response = post("resend-verification", Map.of("email", " " + user.email().toUpperCase(Locale.ROOT) + " ")); assertStatus(response, 202);
        await(() -> count(user.email(), "Verify your OpsPilot email") > previous);
        String replacement = verification(user);
        assertThat(replacement).isNotEqualTo(original);
        assertStatus(post("verify-email", Map.of("token", original)), 400);
        assertStatus(post("verify-email", Map.of("token", replacement)), 204);
        var verified = post("resend-verification", Map.of("email", user.email()));
        var missing = post("resend-verification", Map.of("email", UUID.randomUUID() + "@example.test"));
        assertStatus(verified, 202); assertStatus(missing, 202); assertThat(verified.body()).isEqualTo(missing.body());
    }

    @Test void forgotPasswordHasGenericResponsesAndSkipsInactiveAndOauthOnlyAccounts() throws Exception {
        User user = register("Test"), oauth = register("OAuth"), inactive = register("Inactive");
        jdbc.update("DELETE FROM accounts WHERE user_id=?", oauth.id());
        jdbc.update("INSERT INTO accounts(id,user_id,provider_id,account_id) VALUES (?,?,'google',?)", UUID.randomUUID(), oauth.id(), UUID.randomUUID().toString());
        jdbc.update("UPDATE users SET is_active=false WHERE id=?", inactive.id());
        var eligible = post("forgot-password", Map.of("email", user.email())); assertStatus(eligible, 202);
        for (String address : List.of(oauth.email(), inactive.email(), UUID.randomUUID() + "@example.test")) {
            var result = post("forgot-password", Map.of("email", address)); assertStatus(result, 202);
            assertThat(result.body()).isEqualTo(eligible.body());
        }
        delivered(user.email(), "Reset your OpsPilot password");
        // Execute the same eligibility logic synchronously to assert excluded rows deterministically.
        recovery.request(oauth.email(), com.opspilot.identity.verification.enums.VerificationType.PASSWORD_RESET);
        recovery.request(inactive.email(), com.opspilot.identity.verification.enums.VerificationType.PASSWORD_RESET);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM verifications WHERE identifier IN (?,?) AND type='PASSWORD_RESET'", Integer.class, oauth.id().toString(), inactive.id().toString())).isZero();
    }
    @Autowired com.opspilot.identity.verification.service.RecoveryService recovery;

    @Test void resetChangesHashRevokesEverySessionAndRejectsOldAccessAndRefreshTokens() throws Exception {
        User user = register("Test"); Auth first = login(user, PASSWORD), second = login(user, PASSWORD);
        String reset = resetToken(user);
        assertStatus(post("reset-password", Map.of("token", reset, "newPassword", REPLACEMENT)), 204);
        String hash = jdbc.queryForObject("SELECT password_hash FROM accounts WHERE user_id=?", String.class, user.id());
        assertThat(passwords.matches(REPLACEMENT, hash)).isTrue(); assertThat(passwords.matches(PASSWORD, hash)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND revoked_at IS NULL", Integer.class, user.id())).isZero();
        for (Auth auth : List.of(first, second)) {
            assertStatus(call("GET", "/api/v1/auth/sessions", null, auth.bearer()), 401);
            var request = HttpRequest.newBuilder(uri("/api/v1/auth/refresh")).header("Cookie", "opspilot_refresh=" + auth.cookie())
                    .header("Origin", "http://localhost:3000").header("X-OpsPilot-CSRF", "1").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertStatus(send(request), 401);
        }
        assertStatus(post("reset-password", Map.of("token", reset, "newPassword", REPLACEMENT)), 400);
        delivered(user.email(), "Your OpsPilot password changed");
        login(user, REPLACEMENT);
    }

    @Test void concurrentPasswordResetsAllowOnlyOneSuccessfulConsumer() throws Exception {
        User user = register("Test"); String token = resetToken(user);
        assertThat(race(() -> post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)),
                () -> post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT + "-other"))))
                .containsExactlyInAnyOrder(204, 400);
    }

    @Test void resetReusesPasswordValidationAndDoesNotConsumeOnValidationErrors() throws Exception {
        User user = register("Test"); String token = resetToken(user);
        for (String password : List.of("short", "😀".repeat(19))) {
            var response = post("reset-password", Map.of("token", token, "newPassword", password)); assertStatus(response, 400);
            assertThat(response.body()).doesNotContain(password, token);
        }
        assertStatus(post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)), 204);
    }

    @Test void repeatedForgotRequestInvalidatesOldResetToken() throws Exception {
        User user = register("Test"); String old = resetToken(user);
        int previous = count(user.email(), "Reset your OpsPilot password");
        assertStatus(post("forgot-password", Map.of("email", user.email())), 202);
        await(() -> count(user.email(), "Reset your OpsPilot password") > previous);
        String replacement = token(delivered(user.email(), "Reset your OpsPilot password"));
        assertStatus(post("reset-password", Map.of("token", old, "newPassword", REPLACEMENT)), 400);
        assertStatus(post("reset-password", Map.of("token", replacement, "newPassword", REPLACEMENT)), 204);
    }

    @Test void resetRevocationFailureRollsBackPasswordAndTokenConsumption() throws Exception {
        User user = register("Test"); Auth auth = login(user, PASSWORD); String token = resetToken(user);
        doThrow(new IllegalStateException("simulated revocation failure")).when(sessions).revokeAll(eq(user.id()), any());
        try { assertStatus(post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)), 500); }
        finally { reset(sessions); }
        assertThat(passwords.matches(PASSWORD, jdbc.queryForObject("SELECT password_hash FROM accounts WHERE user_id=?", String.class, user.id()))).isTrue();
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM verifications WHERE value_hash=?", Boolean.class, OpaqueTokens.hash(token))).isTrue();
        assertStatus(call("GET", "/api/v1/auth/sessions", null, auth.bearer()), 200);
        assertStatus(post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)), 204);
    }

    @Test void registrationSmtpFailureCannotUndoRegistrationAndResendRecovers() throws Exception {
        mail.fail = true; int attempts = mail.attempts.get();
        User user = register("Test"); await(() -> mail.attempts.get() > attempts);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE user_id=?", Integer.class, user.id())).isEqualTo(1);
        mail.fail = false;
        assertStatus(post("resend-verification", Map.of("email", user.email())), 202);
        assertStatus(post("verify-email", Map.of("token", verification(user))), 204);
    }

    @Test void notificationFailureCannotRollBackPasswordReset() throws Exception {
        User user = register("Test"); String token = resetToken(user); mail.fail = true;
        int before = mail.attempts.get();
        assertStatus(post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)), 204);
        await(() -> mail.attempts.get() > before);
        assertThat(passwords.matches(REPLACEMENT, jdbc.queryForObject("SELECT password_hash FROM accounts WHERE user_id=?", String.class, user.id()))).isTrue();
        mail.fail = false;
    }

    @Test void verifiedEmailAndSmtpInvitationOnboardingWorkWithoutPublicVerificationBypass() throws Exception {
        User owner = register("Inviter <b>name</b>"), recipient = register("Recipient");
        Auth admin = login(owner, PASSWORD), member = login(recipient, PASSWORD);
        var created = call("POST", "/api/v1/organizations", Map.of("name", "Ops <script>team</script>", "slug", "team-" + UUID.randomUUID()), admin.bearer());
        assertStatus(created, 201); String org = tree(created).get("id").asString();
        var invited = call("POST", "/api/v1/organizations/" + org + "/invitations", Map.of("email", recipient.email(), "role", "ENGINEER"), admin.bearer()); assertStatus(invited, 201);
        var message = delivered(recipient.email(), "Your OpsPilot organization invitation"); String invitation = token(message);
        assertThat(html(message)).contains("Ops &lt;script&gt;team&lt;/script&gt;", "Inviter &lt;b&gt;name&lt;/b&gt;", "ENGINEER");
        assertThat(invited.body()).doesNotContain(invitation, "tokenHash", "token_hash");
        assertStatus(call("POST", "/api/v1/invitations/accept", Map.of("token", invitation), member.bearer()), 403);
        assertStatus(post("verify-email", Map.of("token", verification(recipient))), 204);
        assertStatus(call("POST", "/api/v1/invitations/accept", Map.of("token", invitation), member.bearer()), 200);
    }

    @Test void invitationSmtpFailureLeavesCommittedPendingRowAndResendRecovers() throws Exception {
        User owner = register("Inviter"); Auth auth = login(owner, PASSWORD);
        var created = call("POST", "/api/v1/organizations", Map.of("name", "Team", "slug", "team-" + UUID.randomUUID()), auth.bearer());
        String org = tree(created).get("id").asString(), recipient = UUID.randomUUID() + "@example.test";
        mail.fail = true; int attempts = mail.attempts.get();
        var response = call("POST", "/api/v1/organizations/" + org + "/invitations", Map.of("email", recipient, "role", "VIEWER"), auth.bearer()); assertStatus(response, 201);
        await(() -> mail.attempts.get() > attempts); mail.fail = false;
        String id = tree(response).get("id").asString();
        String oldHash = jdbc.queryForObject("SELECT token_hash FROM invitations WHERE id=?", String.class, UUID.fromString(id));
        assertStatus(call("POST", "/api/v1/organizations/" + org + "/invitations/" + id + "/resend", null, auth.bearer()), 200);
        String delivered = token(delivered(recipient, "Your OpsPilot organization invitation"));
        assertThat(OpaqueTokens.hash(delivered)).isNotEqualTo(oldHash);
        assertThat(jdbc.queryForObject("SELECT token_hash FROM invitations WHERE id=?", String.class, UUID.fromString(id))).isEqualTo(OpaqueTokens.hash(delivered));
    }

    @Test void recoveryAndRegistrationRateLimitsApplyRegardlessOfAccountExistence() throws Exception {
        String email = UUID.randomUUID() + "@example.test", token = new OpaqueTokens().generate();
        for (String action : List.of("registration", "resend", "forgot", "verify", "reset")) {
            String identifier = action.equals("verify") || action.equals("reset") ? token : email;
            redis.opsForValue().set("opspilot:identity:recovery:" + action + ":id:" + OpaqueTokens.hash(identifier), Integer.toString(properties.limits().get(action).identifier()), Duration.ofMinutes(1));
            String path = switch(action) { case "registration" -> "register"; case "resend" -> "resend-verification"; case "forgot" -> "forgot-password"; case "verify" -> "verify-email"; default -> "reset-password"; };
            Map<String, String> body = action.equals("registration") ? Map.of("name", "Test", "email", email, "password", PASSWORD)
                    : action.equals("reset") ? Map.of("token", token, "newPassword", REPLACEMENT)
                    : action.equals("verify") ? Map.of("token", token) : Map.of("email", email);
            var response = post(path, body); assertStatus(response, 429);
            assertThat(Long.parseLong(response.headers().firstValue("retry-after").orElseThrow())).isPositive();
        }
    }

    @Test void redisFailureFailsClosedForEveryNewPublicOperation() throws Exception {
        doThrow(new DataAccessResourceFailureException("simulated Redis unavailable")).when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        try {
            String token = new OpaqueTokens().generate();
            assertStatus(post("forgot-password", Map.of("email", "missing@example.test")), 503);
            assertStatus(post("resend-verification", Map.of("email", "missing@example.test")), 503);
            assertStatus(post("verify-email", Map.of("token", token)), 503);
            assertStatus(post("reset-password", Map.of("token", token, "newPassword", REPLACEMENT)), 503);
            assertStatus(post("register", Map.of("name", "Test", "email", UUID.randomUUID()+"@example.test", "password", PASSWORD)), 503);
        } finally { reset(redis); }
    }

    private User register(String name) throws Exception {
        String address = UUID.randomUUID() + "@example.test";
        var response = post("register", Map.of("name", name, "email", address, "password", PASSWORD)); assertStatus(response, 201);
        assertThat(response.body()).doesNotContain("token", "hash", PASSWORD);
        return new User(UUID.fromString(tree(response).get("id").asString()), address);
    }
    private Auth login(User user, String password) throws Exception {
        var response = post("login", Map.of("email", user.email(), "password", password)); assertStatus(response, 200);
        return new Auth(tree(response).get("accessToken").asString(), response.headers().firstValue("set-cookie").orElseThrow().split(";")[0].substring("opspilot_refresh=".length()));
    }
    private String verification(User user) throws Exception { return token(delivered(user.email(), "Verify your OpsPilot email")); }
    private String resetToken(User user) throws Exception {
        assertStatus(post("forgot-password", Map.of("email", user.email())), 202);
        return token(delivered(user.email(), "Reset your OpsPilot password"));
    }
    private void expire(String token) { jdbc.update("UPDATE verifications SET expires_at=now()-interval '1 second' WHERE value_hash=?", OpaqueTokens.hash(token)); }
    private int count(String recipient, String subject) {
        return (int) mail.messages.stream().filter(message -> matches(message, recipient, subject)).count();
    }
    private boolean matches(MimeMessage message, String recipient, String subject) {
        try { return message.getAllRecipients()[0].toString().equals(recipient) && message.getSubject().equals(subject); }
        catch (MessagingException failure) { throw new IllegalStateException(failure); }
    }
    private MimeMessage delivered(String recipient, String subject) throws Exception {
        await(() -> count(recipient, subject) > 0);
        return mail.messages.stream().filter(m -> matches(m, recipient, subject)).reduce((a,b) -> b).orElseThrow();
    }
    private String token(MimeMessage message) throws Exception {
        Matcher matcher = Pattern.compile("#token=([A-Za-z0-9_-]{43})").matcher(plain(message));
        assertThat(matcher.find()).isTrue(); return matcher.group(1);
    }
    private String part(Part part, String type) throws Exception {
        if (part.isMimeType(type)) return (String) part.getContent();
        if (part.getContent() instanceof Multipart multipart)
            for (int i=0;i<multipart.getCount();i++) { String found=part(multipart.getBodyPart(i), type); if (found!=null) return found; }
        return null;
    }
    private String plain(MimeMessage message) throws Exception { return part(message, "text/plain"); }
    private String html(MimeMessage message) throws Exception { return part(message, "text/html"); }
    private void await(java.util.function.BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime()<deadline) Thread.sleep(20);
        assertThat(condition.getAsBoolean()).as("background email work completed").isTrue();
    }
    private HttpResponse<String> post(String action, Object body) throws Exception { return call("POST", "/api/v1/auth/"+action, body, null); }
    private HttpResponse<String> call(String method, String path, Object body, String bearer) throws Exception {
        var request=HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20));
        if(body!=null) request.header("Content-Type","application/json");
        if(bearer!=null) request.header("Authorization","Bearer "+bearer);
        return send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build());
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:"+port+path); }
    private HttpResponse<String> send(HttpRequest request) throws Exception { try(var client=HttpClient.newHttpClient()){return client.send(request,HttpResponse.BodyHandlers.ofString());} }
    private JsonNode tree(HttpResponse<String> response){return json.readTree(response.body());}
    private void assertStatus(HttpResponse<String> response,int status){
        assertThat(response.statusCode()).as("HTTP response: %s",response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store");
    }
    private int[] race(Callable<HttpResponse<String>> a, Callable<HttpResponse<String>> b) throws Exception {
        CyclicBarrier start=new CyclicBarrier(2);
        try(var executor=Executors.newFixedThreadPool(2)){
            var x=executor.submit(()->{start.await(5,TimeUnit.SECONDS);return a.call();});
            var y=executor.submit(()->{start.await(5,TimeUnit.SECONDS);return b.call();});
            return new int[]{x.get(25,TimeUnit.SECONDS).statusCode(),y.get(25,TimeUnit.SECONDS).statusCode()};
        }
    }
}
