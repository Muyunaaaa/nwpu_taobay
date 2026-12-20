package com.nwpu.taobay.auth.merchant;

import cloud.tianai.captcha.application.ImageCaptchaApplication;
import cloud.tianai.captcha.application.TACBuilder;
import cloud.tianai.captcha.common.constant.CaptchaTypeConstant;
import cloud.tianai.captcha.resource.common.model.dto.Resource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration
public class SliderConfiguration {
    @Bean(destroyMethod = "close")
    ImageCaptchaApplication merchantSliderEngine(StringRedisTemplate redis, ObjectMapper json,
            @Value("${merchant.captcha.background-resources:classpath:META-INF/cut-image/resource/1.jpg}") String resources) {
        var builder = TACBuilder.builder().addDefaultTemplate()
                .setCacheStore(new RedisCaptchaCache(redis, json)).prefix("merchant:slider")
                .expire(CaptchaTypeConstant.SLIDER, 120000L);
        for (String location : resources.split(",")) {
            String path = location.strip();
            int colon = path.indexOf(':');
            if (colon < 0 || !(path.startsWith("classpath:") || path.startsWith("file:")) || colon == path.length() - 1) {
                throw new IllegalArgumentException("Captcha backgrounds require classpath: or file: resources");
            }
            builder.addResource(CaptchaTypeConstant.SLIDER, new Resource(path.substring(0, colon), path.substring(colon + 1)));
        }
        return builder.build();
    }
}
