package com.nwpu.taobay.auth;

import com.nwpu.taobay.auth.registration.BizSmsClient;
import com.nwpu.taobay.auth.registration.RegistrationCodeController;
import com.nwpu.taobay.auth.registration.RegistrationCodes;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RegistrationCodesTests {
    private static final String TOKEN = "registration-test-service-token-32-chars";
    private static final String PHONE = "13800000091";
    private static GenericContainer<?> container;
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private final AtomicReference<BizSmsClient.Message> delivered = new AtomicReference<>();
    private BizSmsClient sms;
    private RegistrationCodes codes;
    private MockMvc http;

    @BeforeAll
    static void connectRedis() {
        String host = System.getenv("TAOBAY_TEST_REDIS_HOST");
        int port;
        if (host == null) {
            container = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);
            container.start();
            host = container.getHost();
            port = container.getMappedPort(6379);
        } else {
            port = Integer.parseInt(System.getenv("TAOBAY_TEST_REDIS_PORT"));
        }
        factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void disconnect() {
        if (factory != null) factory.destroy();
        if (container != null) container.stop();
    }

    @BeforeEach
    void prepare() {
        clearKeys();
        sms = mock(BizSmsClient.class);
        doAnswer(call -> { delivered.set(call.getArgument(1)); return null; }).when(sms).send(eq(TOKEN), any());
        codes = new RegistrationCodes(redis, sms, TOKEN, "independent-test-hmac-secret-32-characters");
        http = MockMvcBuilders.standaloneSetup(new RegistrationCodeController(codes, TOKEN)).build();
    }

    @AfterEach
    void clearKeys() {
        redis.delete(List.of(key(), key() + ":cooldown", key() + ":daily"));
    }

    @Test
    void publicSendHidesCodeAndPrivateConsumeRequiresAuthentication() throws Exception {
        http.perform(post("/mall4cloud_auth/ua/sms/send").contentType("application/json")
                .content("{\"phone\":\"" + PHONE + "\",\"purpose\":\"REGISTER\"}"))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        String code = delivered.get().code();
        assertThat(code).matches("[0-9]{6}");
        assertThat(delivered.get().validForSeconds()).isEqualTo(600);
        assertThat(redis.opsForHash().get(key(), "digest")).isNotEqualTo(code);
        assertThat(redis.getExpire(key())).isBetween(590L, 600L);
        String body = "{\"phone\":\"" + PHONE + "\",\"purpose\":\"REGISTER\",\"code\":\"" + code + "\"}";
        http.perform(post("/internal/registration-codes/consume").contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/registration-codes/consume").contentType("application/json").content(body)
                .header("X-Registration-Service-Token", TOKEN)).andExpect(status().isNoContent());
        assertThatThrownBy(() -> codes.consume(PHONE, "REGISTER", code)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void preventsResendAndBindsCodesToPhonePurposeAndExpiry() {
        codes.send(PHONE, "REGISTER");
        String code = delivered.get().code();
        assertThatThrownBy(() -> codes.send(PHONE, "REGISTER"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("429");
        assertThatThrownBy(() -> codes.consume("13800000092", "REGISTER", code))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> codes.consume(PHONE, "LOGIN", code))
                .isInstanceOf(ResponseStatusException.class);
        redis.expire(key(), Duration.ZERO);
        assertThatThrownBy(() -> codes.consume(PHONE, "REGISTER", code))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("expired");
    }

    @Test
    void invalidatesAfterFiveGuessesAndLimitsDailySends() {
        codes.send(PHONE, "REGISTER");
        String code = delivered.get().code();
        String wrong = code.equals("000000") ? "000001" : "000000";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> codes.consume(PHONE, "REGISTER", wrong))
                    .isInstanceOf(ResponseStatusException.class);
        }
        assertThatThrownBy(() -> codes.consume(PHONE, "REGISTER", code))
                .isInstanceOf(ResponseStatusException.class);
        for (int i = 1; i < 10; i++) {
            redis.delete(key() + ":cooldown");
            codes.send(PHONE, "REGISTER");
        }
        redis.delete(key() + ":cooldown");
        assertThatThrownBy(() -> codes.send(PHONE, "REGISTER"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("429");
        verify(sms, times(10)).send(eq(TOKEN), any());
    }

    @Test
    void concurrentConsumersHaveExactlyOneWinner() throws Exception {
        codes.send(PHONE, "REGISTER");
        String code = delivered.get().code();
        var workers = Executors.newFixedThreadPool(2);
        try {
            var task = (java.util.concurrent.Callable<Boolean>) () -> {
                try { codes.consume(PHONE, "REGISTER", code); return true; }
                catch (ResponseStatusException expected) { return false; }
            };
            var first = workers.submit(task);
            var second = workers.submit(task);
            assertThat(first.get(5, TimeUnit.SECONDS) ^ second.get(5, TimeUnit.SECONDS)).isTrue();
        } finally { workers.shutdownNow(); }
    }

    @Test
    void deliveryAndConfigurationFailuresNeverLeaveAUsableCode() {
        doThrow(new IllegalStateException("provider unavailable")).when(sms).send(any(), any());
        assertThatThrownBy(() -> codes.send(PHONE, "REGISTER"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("503");
        assertThat(redis.hasKey(key())).isFalse();
        assertThat(redis.hasKey(key() + ":cooldown")).isTrue();
        var unconfigured = new RegistrationCodes(redis, sms, "", "");
        assertThatThrownBy(() -> unconfigured.send(PHONE, "REGISTER"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("503");
    }

    private static String key() { return "registration:{" + PHONE + "}:code"; }
}
