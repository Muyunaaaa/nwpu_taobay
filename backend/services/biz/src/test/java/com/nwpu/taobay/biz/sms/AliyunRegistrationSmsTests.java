package com.nwpu.taobay.biz.sms;

import com.aliyun.dypnsapi20170525.Client;
import com.aliyun.dypnsapi20170525.models.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class AliyunRegistrationSmsTests {
    final Client client = mock(Client.class);
    final ObjectMapper json = new ObjectMapper();
    final String phone = "13800000001";
    final RegistrationSmsSender sender = AliyunRegistrationSms.sender(client, json, phone, "sign", "100001");

    @Test void forwardsOriginalCodeAndLifetime() throws Exception {
        when(client.sendSmsVerifyCodeWithOptions(any(), any())).thenReturn(new SendSmsVerifyCodeResponse()
                .setBody(new SendSmsVerifyCodeResponseBody().setSuccess(true).setCode("OK")));
        sender.send(phone, "012345", 600);
        var arg = ArgumentCaptor.forClass(SendSmsVerifyCodeRequest.class);
        verify(client).sendSmsVerifyCodeWithOptions(arg.capture(), any());
        var req = arg.getValue();
        assertThat(req.phoneNumber).isEqualTo(phone);
        assertThat(json.readTree(req.templateParam)).isEqualTo(json.readTree("{\"code\":\"012345\",\"min\":\"10\"}"));
        assertThat(req.validTime).isEqualTo(600L);
        assertThat(req.autoRetry).isZero();
    }

    @Test void failsClosedForProviderRejectionOrTimeout() throws Exception {
        when(client.sendSmsVerifyCodeWithOptions(any(), any())).thenReturn(new SendSmsVerifyCodeResponse()
                .setBody(new SendSmsVerifyCodeResponseBody().setSuccess(false).setCode("DENIED")))
                .thenThrow(new java.net.SocketTimeoutException());
        for (int i = 0; i < 2; i++) assertThatThrownBy(() -> sender.send(phone, "012345", 600))
                .isInstanceOf(IllegalStateException.class).hasNoCause();
        verify(client, times(2)).sendSmsVerifyCodeWithOptions(any(), any());
    }

    @Test void blocksOtherPhonesBeforeCallingProvider() {
        assertThatThrownBy(() -> sender.send("13800000002", "012345", 600)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test void recordsOnlySafeCloudErrorMetadata(CapturedOutput output) throws Exception {
        var failure = new com.aliyun.tea.TeaException();
        failure.setCode("InvalidAccessKeyId.NotFound");
        failure.setStatusCode(400);
        failure.setMessage("sensitive-request-code-012345");
        when(client.sendSmsVerifyCodeWithOptions(any(), any())).thenThrow(failure);
        assertThatThrownBy(() -> sender.send(phone, "012345", 600)).hasNoCause();
        assertThat(output.getOut()).contains("InvalidAccessKeyId.NotFound").doesNotContain("sensitive-request", phone, "012345");
    }
}
