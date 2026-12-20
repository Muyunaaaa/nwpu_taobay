package com.nwpu.taobay.auth.merchant;

import cloud.tianai.captcha.common.AnyMap;
import cloud.tianai.captcha.generator.common.model.dto.GenerateParam;
import cloud.tianai.captcha.generator.common.model.dto.ImageCaptchaInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

class SliderCaptchaTests {
    private static GenericContainer<?> container;
    private static LettuceConnectionFactory connection;
    private static StringRedisTemplate redis;
    private static final ObjectMapper json = new ObjectMapper();

    @BeforeAll
    static void startRedis() {
        String host = System.getenv("TAOBAY_TEST_REDIS_HOST");
        int port;
        if (host == null) {
            container = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);
            container.start(); host = container.getHost(); port = container.getMappedPort(6379);
        } else port = Integer.parseInt(System.getenv("TAOBAY_TEST_REDIS_PORT"));
        connection = new LettuceConnectionFactory(host, port); connection.afterPropertiesSet(); connection.start();
        redis = new StringRedisTemplate(connection); redis.afterPropertiesSet();
    }

    @AfterAll
    static void closeRedis() { connection.destroy(); if (container != null) container.stop(); }

    @Test
    void generatesRealSliderImagesAndDelegatesMatchingToTheLibrary() throws Exception {
        var engine = new SliderConfiguration().merchantSliderEngine(redis, json, "classpath:META-INF/cut-image/resource/1.jpg");
        var slider = new TianaiSliderCaptcha(engine, json);
        try {
            var captcha = slider.generate();
            assertThat(captcha.getType()).isEqualTo("SLIDER");
            byte[] imageBytes = Base64.getDecoder().decode(captcha.getBackgroundImage().replaceFirst("^data:image/[^;]+;base64,", ""));
            var image = ImageIO.read(new ByteArrayInputStream(imageBytes));
            assertThat(image.getWidth()).isEqualTo(captcha.getBackgroundImageWidth());
            assertThat(image.getHeight()).isEqualTo(captcha.getBackgroundImageHeight());
            long start = System.currentTimeMillis();
            var track = json.valueToTree(Map.of("bgImageWidth", captcha.getBackgroundImageWidth(),
                    "bgImageHeight", captcha.getBackgroundImageHeight(), "templateImageWidth", captcha.getTemplateImageWidth(),
                    "templateImageHeight", captcha.getTemplateImageHeight(), "startTime", start, "stopTime", start + 1000,
                    "trackList", List.of(Map.of("x", 0, "y", 0, "t", 0), Map.of("x", 1000000, "y", 0, "t", 1000))));
            assertThat(slider.verify(captcha.getId(), track)).isFalse();
            assertThat(slider.verify(captcha.getId(), track)).isFalse();
            assertThatThrownBy(() -> slider.verify(captcha.getId(), json.valueToTree(Map.of("trackList", List.of()))))
                    .isInstanceOf(ResponseStatusException.class);
        } finally { engine.close(); }
    }

    @Test
    void acceptsTheGeneratedFixtureThroughRealValidatorAndRedisThenRejectsReplay() throws Exception {
        var engine = new SliderConfiguration().merchantSliderEngine(redis, json, "classpath:META-INF/cut-image/resource/1.jpg");
        try {
            // Capture server-side generation metadata only in this test; the HTTP response never exposes it.
            var generated = new AtomicReference<ImageCaptchaInfo>();
            var generator = spy(engine.getImageCaptchaGenerator());
            doAnswer(call -> {
                var info = (ImageCaptchaInfo) call.callRealMethod(); generated.set(info); return info;
            }).when(generator).generateCaptchaImage(any(GenerateParam.class));
            engine.setImageCaptchaGenerator(generator);
            var slider = new TianaiSliderCaptcha(engine, json);
            var captcha = slider.generate();
            long start = System.currentTimeMillis();
            int target = generated.get().getRandomX();
            var track = json.valueToTree(Map.of("bgImageWidth", captcha.getBackgroundImageWidth(),
                    "bgImageHeight", captcha.getBackgroundImageHeight(), "templateImageWidth", captcha.getTemplateImageWidth(),
                    "templateImageHeight", captcha.getTemplateImageHeight(), "startTime", start, "stopTime", start + 1000,
                    "trackList", List.of(Map.of("x", 0, "y", 0, "t", 0, "type", "down"),
                            Map.of("x", target / 2, "y", 0, "t", 500, "type", "move"),
                            Map.of("x", target, "y", 0, "t", 1000, "type", "up"))));
            assertThat(slider.verify(captcha.getId(), track)).isTrue();
            assertThat(slider.verify(captcha.getId(), track)).isFalse();
        } finally { engine.close(); }
    }

    @Test
    void redisCacheRoundTripsLibraryDataAndConsumesItAtomically() {
        var cache = new RedisCaptchaCache(redis, json);
        String key = "merchant:slider:test:" + UUID.randomUUID();
        try {
            assertThat(cache.setCache(key, new AnyMap(Map.of("number", 0.25f, "type", "SLIDER")), 120L, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.getCache(key).getFloat("number")).isEqualTo(0.25f);
            assertThat(cache.getAndRemoveCache(key).getString("type")).isEqualTo("SLIDER");
            assertThat(cache.getAndRemoveCache(key)).isNull();
            assertThat(cache.incr(key, 1, 120L, TimeUnit.SECONDS)).isEqualTo(1L);
            assertThat(cache.incr(key, 1, 120L, TimeUnit.SECONDS)).isEqualTo(2L);
            assertThat(cache.getLong(key)).isEqualTo(2L);
            assertThat(redis.getExpire(key)).isBetween(110L, 120L);
        } finally { redis.delete(key); }
    }
}
