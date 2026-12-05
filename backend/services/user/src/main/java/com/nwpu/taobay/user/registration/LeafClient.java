package com.nwpu.taobay.user.registration;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "registrationLeaf", url = "${registration.leaf-url:http://localhost:9115}")
public interface LeafClient {
    @GetMapping("/api/segment/get/{key}")
    String nextId(@PathVariable("key") String key);
}
