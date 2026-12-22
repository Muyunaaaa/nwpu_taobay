package com.nwpu.taobay.user.address;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AddressCreationController {
    private static final int MAX_BYTES = 8192;
    private static final Pattern INVALID_TEXT = Pattern.compile("[\\p{Cc}\\p{Cs}\\p{Zl}\\p{Zp}]");
    private static final Pattern VISIBLE = Pattern.compile("[^\\p{Z}\\p{Cf}]");
    private final AddressCreation creation;
    private final ObjectReader reader;

    AddressCreationController(AddressCreation creation, ObjectMapper mapper) {
        this.creation = creation;
        this.reader = mapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @PostMapping(value = "/mall4cloud_user/user_addr", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Created> create(@AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal,
            HttpServletRequest request) {
        if (request.getQueryString() != null) throw invalid();
        JsonNode body = read(request);
        if (!body.isObject() || body.size() != 4) throw invalid();
        String recipient = text(body, "recipient", 64);
        String detail = text(body, "detail", 255);
        String phone = body.path("phone").textValue();
        String districtId = body.path("districtId").textValue();
        if (phone == null || !phone.matches("[+]?[0-9]{7,15}")
                || districtId == null || !districtId.matches("[1-9][0-9]{5}")) throw invalid();
        long id = creation.create(Long.parseLong(principal.getName()), recipient, phone, districtId, detail);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(new Created(Long.toString(id)));
    }

    private JsonNode read(HttpServletRequest request) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
            return reader.readValue(bytes);
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    private static String text(JsonNode body, String field, int limit) {
        String value = body.path(field).textValue();
        if (value == null || INVALID_TEXT.matcher(value).find() || !VISIBLE.matcher(value).find()) throw invalid();
        value = value.strip();
        if (value.codePointCount(0, value.length()) > limit) throw invalid();
        return value;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "收货地址格式错误");
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "收货地址暂时不可用");
    }

    record Created(String addressId) { }
}
