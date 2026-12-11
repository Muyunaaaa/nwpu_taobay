package com.nwpu.taobay.biz.sms;

import com.aliyun.dypnsapi20170525.Client;
import com.aliyun.dypnsapi20170525.models.SendSmsVerifyCodeRequest;
import com.aliyun.teaopenapi.models.Config;
import com.aliyun.teautil.models.RuntimeOptions;
import com.aliyun.tea.TeaException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "registration.sms.provider", havingValue = "aliyun")
class AliyunRegistrationSms {
    private static final Logger LOG = LoggerFactory.getLogger(AliyunRegistrationSms.class);
    @Bean
    RegistrationSmsSender aliyunSender(Environment env, ObjectMapper json) throws Exception {
        String phone = required(env, "SMS_TEST_PHONE");
        if (!phone.matches("1[3-9][0-9]{9}")) throw new IllegalStateException("Invalid SMS_TEST_PHONE");
        Client client = new Client(new Config().setAccessKeyId(required(env, "SMS_ACCESS_KEY_ID"))
                .setAccessKeySecret(required(env, "SMS_ACCESS_KEY_SECRET"))
                .setEndpoint("dypnsapi.aliyuncs.com").setProtocol("HTTPS"));
        return sender(client, json, phone, required(env, "SMS_SIGN_NAME"), required(env, "SMS_TEMPLATE_CODE"));
    }

    private static String required(Environment env, String key) {
        String value = env.getRequiredProperty(key);
        if (value.isBlank()) throw new IllegalStateException("Missing " + key);
        return value;
    }

    static RegistrationSmsSender sender(Client client, ObjectMapper json, String allowed, String sign, String template) {
        return (phone, code, seconds) -> {
            if (!allowed.equals(phone)) throw new IllegalArgumentException("Not the configured test recipient");
            try {
                var request = new SendSmsVerifyCodeRequest().setPhoneNumber(phone).setCountryCode("86")
                        .setSignName(sign).setTemplateCode(template).setValidTime((long) seconds).setCodeLength(6L)
                        .setTemplateParam(json.writeValueAsString(Map.of("code", code, "min", Integer.toString(seconds / 60))))
                        .setReturnVerifyCode(false).setAutoRetry(0L);
                var response = client.sendSmsVerifyCodeWithOptions(request, new RuntimeOptions().setAutoretry(false)
                        .setConnectTimeout(700).setReadTimeout(1600));
                if (response != null && response.body != null && Boolean.TRUE.equals(response.body.success)
                        && "OK".equals(response.body.code)) {
                    LOG.info("SMS provider accepted request: requestId={}", safeDiagnostic(response.body.requestId));
                    return;
                }
                LOG.warn("SMS provider rejected request: code={}, requestId={}",
                        safeDiagnostic(response == null || response.body == null ? null : response.body.code),
                        safeDiagnostic(response == null || response.body == null ? null : response.body.requestId));
            } catch (Exception failure) {
                // SDK errors may include request details. Never propagate these to registration clients.
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                if (failure instanceof TeaException cloud) {
                    LOG.warn("SMS provider API error: code={}, status={}", safeDiagnostic(cloud.getCode()), cloud.getStatusCode());
                } else {
                    LOG.warn("SMS provider transport error: type={}, cause={}", failure.getClass().getSimpleName(),
                            failure.getCause() == null ? "none" : failure.getCause().getClass().getSimpleName());
                }
            }
            throw new IllegalStateException("Registration SMS not confirmed by provider");
        };
    }

    private static String safeDiagnostic(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,128}") ? value : "unavailable";
    }
}
