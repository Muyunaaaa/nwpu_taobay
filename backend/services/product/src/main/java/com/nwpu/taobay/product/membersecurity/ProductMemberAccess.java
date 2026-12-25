package com.nwpu.taobay.product.membersecurity;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

import com.fasterxml.jackson.databind.JsonNode;
import com.nwpu.taobay.product.common.ProductActor;

import feign.FeignException;

import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Resolves identity afresh for every cart operation; account state belongs to the user service. */
@Component
public class ProductMemberAccess {
    private final ProductMemberProfilesClient profiles;

    public ProductMemberAccess(ProductMemberProfilesClient profiles) {
        this.profiles = profiles;
    }

    public String require(String authorization) {
        // This is the existing member session wire format, also enforced by user introspection.
        if (authorization == null || !authorization.matches("Bearer [a-f0-9]{32}\\.[a-f0-9]{64}"))
            throw new ResponseStatusException(UNAUTHORIZED, "Valid member bearer token required");
        JsonNode profile;
        try {
            profile = profiles.current(authorization);
        } catch (FeignException failure) {
            if (failure.status() == 401) throw new ResponseStatusException(UNAUTHORIZED);
            throw unavailable();
        } catch (RuntimeException failure) {
            throw unavailable();
        }
        if (profile == null
                || !profile.isObject()
                || !profile.path("memberId").isTextual()
                || profile.has("shopId")
                || profile.has("staffId")) throw unavailable();
        try {
            return ProductActor.id(profile.path("memberId").textValue());
        } catch (IllegalArgumentException invalidIdentity) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(
                SERVICE_UNAVAILABLE, "Member authentication unavailable");
    }
}
