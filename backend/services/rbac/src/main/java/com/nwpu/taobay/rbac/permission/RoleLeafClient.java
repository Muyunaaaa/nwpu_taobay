package com.nwpu.taobay.rbac.permission;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "rbacLeaf", url = "${rbac.leaf-url:http://localhost:9115}")
public interface RoleLeafClient {
    @GetMapping("/api/segment/get/{key}")
    String nextId(@PathVariable("key") String key);
}
