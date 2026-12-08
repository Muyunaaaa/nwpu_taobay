package com.nwpu.taobay.biz.sms;

/** Implement with the selected SMS provider. A return means delivery was accepted by the provider. */
@FunctionalInterface
public interface RegistrationSmsSender {
    void send(String phone, String code, int validForSeconds);
}
