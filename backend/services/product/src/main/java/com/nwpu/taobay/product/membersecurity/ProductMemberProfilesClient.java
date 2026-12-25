package com.nwpu.taobay.product.membersecurity;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

/** The user self-profile endpoint checks both the live member session and ACTIVE account state. */
@FeignClient(name = "productMemberProfiles", url = "${product.user-url:http://localhost:9105}")
public interface ProductMemberProfilesClient {
    @GetMapping("/mall4cloud_user/a/user/ma/user_detail_info")
    JsonNode current(@RequestHeader("Authorization") String authorization);
}
