package com.nwpu.taobay.rbac.permission;

import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class RoleIds {
    private final RoleLeafClient client;
    private final String key;

    public RoleIds(RoleLeafClient client, @Value("${rbac.leaf-key:rbac_role}") String key) {
        this.key = key;
        this.client = client;
    }

    public String next() {
        if (!key.matches("[A-Za-z0-9_-]{1,128}"))
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        try {
            return MerchantIdentity.id(client.nextId(key));
        } catch (RuntimeException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Leaf unavailable");
        }
    }
}
