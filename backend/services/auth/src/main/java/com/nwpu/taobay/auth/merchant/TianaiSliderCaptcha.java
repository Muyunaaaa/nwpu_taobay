package com.nwpu.taobay.auth.merchant;

import cloud.tianai.captcha.application.ImageCaptchaApplication;
import cloud.tianai.captcha.application.vo.ImageCaptchaVO;
import cloud.tianai.captcha.common.constant.CaptchaTypeConstant;
import cloud.tianai.captcha.validator.common.model.dto.ImageCaptchaTrack;
import cloud.tianai.captcha.validator.common.model.dto.MatchParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TianaiSliderCaptcha implements SliderCaptcha {
    private final ImageCaptchaApplication engine;
    private final ObjectMapper json;

    public TianaiSliderCaptcha(ImageCaptchaApplication engine, ObjectMapper json) {
        this.json = json;
        this.engine = engine;
    }

    @Override public ImageCaptchaVO generate() {
        try {
            var result = engine.generateCaptcha(CaptchaTypeConstant.SLIDER);
            if (result == null || !result.isSuccess() || result.getData() == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Slider generation unavailable");
            }
            return result.getData();
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Slider generation unavailable");
        }
    }

    @Override public boolean verify(String captchaId, JsonNode track) {
        validateTrack(track);
        try {
            var input = json.treeToValue(track, ImageCaptchaTrack.class);
            var result = engine.matching(captchaId, new MatchParam(input));
            return result != null && result.isSuccess();
        } catch (JsonProcessingException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid slider track");
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Slider verification unavailable");
        }
    }

    private static void validateTrack(JsonNode track) {
        if (track == null || !track.isObject()) throw invalid();
        for (String field : new String[]{"bgImageWidth", "bgImageHeight", "templateImageWidth", "templateImageHeight"}) {
            var value = track.path(field);
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0 || value.intValue() > 4096) {
                throw invalid();
            }
        }
        var start = track.path("startTime");
        var stop = track.path("stopTime");
        if (!start.isIntegralNumber() || !stop.isIntegralNumber() || !start.canConvertToLong() || !stop.canConvertToLong()
                || start.longValue() < 0 || stop.longValue() <= start.longValue()
                || stop.longValue() - start.longValue() > 120000) throw invalid();
        var points = track.path("trackList");
        if (!points.isArray() || points.size() < 2 || points.size() > 2000) throw invalid();
        for (var point : points) {
            for (String field : new String[]{"x", "y", "t"}) {
                var value = point.path(field);
                if (!value.isNumber() || !Double.isFinite(value.doubleValue()) || Math.abs(value.doubleValue()) > 1000000) {
                    throw invalid();
                }
            }
            if (point.has("type") && !point.path("type").isTextual()) throw invalid();
        }
        for (String field : new String[]{"left", "top"}) {
            if (track.has(field) && (!track.path(field).isIntegralNumber() || !track.path(field).canConvertToInt())) {
                throw invalid();
            }
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid slider track");
    }

}
