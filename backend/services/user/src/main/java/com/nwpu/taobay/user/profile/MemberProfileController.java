package com.nwpu.taobay.user.profile;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class MemberProfileController {
    @GetMapping("/mall4cloud_user/a/user/ma/user_detail_info")
    public ResponseEntity<MemberProfiles.Profile> current(
            @AuthenticationPrincipal OAuth2AuthenticatedPrincipal principal, HttpServletRequest request) {
        // This self endpoint takes no selectors; identity always comes from the verified session.
        if (!request.getParameterMap().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Member selectors are not accepted");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(principal.getAttribute("memberProfile"));
    }
}
