package com.nwpu.taobay.auth.merchant;

import cloud.tianai.captcha.application.vo.ImageCaptchaVO;
import com.fasterxml.jackson.databind.JsonNode;

/** Application boundary for the established image generation and verification library. */
public interface SliderCaptcha {
    ImageCaptchaVO generate();
    boolean verify(String captchaId, JsonNode track);
}
