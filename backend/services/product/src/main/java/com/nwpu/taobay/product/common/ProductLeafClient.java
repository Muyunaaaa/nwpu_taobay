package com.nwpu.taobay.product.common;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "productLeaf", url = "${product.leaf-url:http://localhost:9115}")
public interface ProductLeafClient {
    @GetMapping("/api/segment/get/{key}")
    String next(@PathVariable("key") String key);
}
