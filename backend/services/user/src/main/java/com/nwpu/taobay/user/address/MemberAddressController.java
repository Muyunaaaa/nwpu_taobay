package com.nwpu.taobay.user.address;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MemberAddressController {
    private final MemberAddresses addresses;

    public MemberAddressController(MemberAddresses addresses) {
        this.addresses = addresses;
    }

    @GetMapping("/mall4cloud_user/user_addr/list")
    public ResponseEntity<List<MemberAddresses.Address>> list(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal, HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No parameters expected");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(addresses.list(Long.parseLong(principal.getName())));
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "收货地址暂时不可用");
    }
}
