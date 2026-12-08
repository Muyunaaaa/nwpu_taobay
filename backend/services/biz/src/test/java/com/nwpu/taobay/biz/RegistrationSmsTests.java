package com.nwpu.taobay.biz;

import com.nwpu.taobay.biz.sms.RegistrationSmsController;
import com.nwpu.taobay.biz.sms.RegistrationSmsSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RegistrationSmsTests {
    private static final String TOKEN = "registration-test-service-token-32-chars";
    private static final String BODY = "{\"phone\":\"13800000091\",\"code\":\"123456\",\"validForSeconds\":600}";

    @Test
    void authenticatesAndNeverPretendsAnUnconfiguredProviderSentSms() throws Exception {
        var beans = new StaticListableBeanFactory();
        var controller = new RegistrationSmsController(beans.getBeanProvider(RegistrationSmsSender.class), TOKEN);
        var http = MockMvcBuilders.standaloneSetup(controller).build();
        http.perform(post("/internal/sms/registration").contentType("application/json").content(BODY))
                .andExpect(status().isForbidden());
        http.perform(post("/internal/sms/registration").contentType("application/json").content(BODY)
                .header("X-Registration-Service-Token", TOKEN)).andExpect(status().isServiceUnavailable());
    }

    @Test
    void passesValidatedMessagesToProviderAndHandlesFailure() throws Exception {
        var sender = mock(RegistrationSmsSender.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("smsSender", sender);
        var http = MockMvcBuilders.standaloneSetup(new RegistrationSmsController(
                beans.getBeanProvider(RegistrationSmsSender.class), TOKEN)).build();
        http.perform(post("/internal/sms/registration").contentType("application/json").content(BODY)
                .header("X-Registration-Service-Token", TOKEN)).andExpect(status().isNoContent());
        verify(sender).send("13800000091", "123456", 600);
        doThrow(new IllegalStateException("provider failure")).when(sender).send(any(), any(), anyInt());
        http.perform(post("/internal/sms/registration").contentType("application/json").content(BODY)
                .header("X-Registration-Service-Token", TOKEN)).andExpect(status().isServiceUnavailable());
    }
}
