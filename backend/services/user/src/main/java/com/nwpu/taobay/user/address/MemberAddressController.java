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

    @GetMapping("/mall4cloud_user/user_addr")
    public ResponseEntity<MemberAddresses.Address> detail(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal, HttpServletRequest request) {
        long addressId = requireAddressId(request);
        var address = addresses.find(Long.parseLong(principal.getName()), addressId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(address);
    }

    private static long requireAddressId(HttpServletRequest request) {
        String[] values = request.getParameterValues("addressId");
        if (request.getParameterMap().size() != 1 || values == null || values.length != 1
                || !values[0].matches("[1-9][0-9]{0,18}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Expected one positive addressId");
        }
        try {
            return Long.parseLong(values[0]);
        } catch (NumberFormatException overflow) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "addressId out of range");
        }
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "收货地址暂时不可用");
    }
}
