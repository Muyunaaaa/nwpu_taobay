package com.nwpu.taobay.rbac.permission;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@Profile("rbac-db")
class PermissionController {
    private final MerchantAuthentication authentication;
    private final MerchantPermissions permissions;
    private final String secret;
    private final RoleIds roleIds;

    PermissionController(
            MerchantAuthentication authentication,
            MerchantPermissions permissions,
            RoleIds roleIds,
            @Value("${login.service-token}") String secret) {
        this.roleIds = roleIds;
        this.authentication = authentication;
        this.permissions = permissions;
        this.secret = secret;
    }

    private MerchantIdentity actor(String header) {
        return authentication.authenticate(header);
    }

    @GetMapping("/mall4cloud_rbac/menu/route")
    Object route(@RequestHeader(value = "Authorization", required = false) String auth) {
        return permissions.menus(actor(auth));
    }

    @GetMapping("/mall4cloud_rbac/menu/list_menu_ids")
    Object menuIds(@RequestHeader(value = "Authorization", required = false) String auth) {
        return permissions.menus(actor(auth)).stream()
                .map(MerchantPermissions.Menu::menuId)
                .toList();
    }

    @GetMapping("/mall4cloud_rbac/menu_permission/list")
    Object resources(@RequestHeader(value = "Authorization", required = false) String auth) {
        return permissions.resources(actor(auth));
    }

    @GetMapping("/mall4cloud_rbac/role/list")
    Object roles(@RequestHeader(value = "Authorization", required = false) String auth) {
        return permissions.roles(actor(auth));
    }

    @GetMapping("/mall4cloud_rbac/role")
    Object role(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String roleId) {
        return permissions.roles(actor(auth)).stream()
                .filter(r -> r.roleId().equals(roleId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @PostMapping("/mall4cloud_rbac/role")
    Object create(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode input) {
        var identity = actor(auth);
        permissions.requireCreate(identity);
        if (input.has("roleId") || input.has("shopId"))
            throw new ResponseStatusException(BAD_REQUEST, "Server assigns role ID and tenant");
        var draft =
                new MerchantPermissions.RoleInput(
                        "1",
                        text(input, "name"),
                        remark(input),
                        ids(input, "menuIds"),
                        ids(input, "resourceIds"));
        String id = roleIds.next();
        permissions.saveRole(
                identity,
                new MerchantPermissions.RoleInput(
                        id, draft.name(), draft.remark(), draft.menuIds(), draft.resourceIds()),
                false);
        return Map.of("roleId", id);
    }

    @PutMapping("/mall4cloud_rbac/role")
    void update(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody JsonNode input) {
        permissions.saveRole(actor(auth), roleInput(input), true);
    }

    @DeleteMapping("/mall4cloud_rbac/role")
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String roleId) {
        permissions.deleteRole(actor(auth), roleId);
    }

    @PostMapping("/internal/merchant-permissions/check")
    Object check(
            @RequestHeader(value = "X-Login-Service-Token", required = false) String token,
            @RequestBody JsonNode input) {
        if (secret.length() < 32) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (token == null
                || !MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
        var identity = actor("Bearer " + text(input, "token"));
        boolean allowed =
                permissions.allowed(
                        identity,
                        text(input, "permissionCode"),
                        text(input, "httpMethod"),
                        text(input, "serverPath"));
        return Map.of("allowed", allowed, "identity", identity);
    }

    private static String remark(JsonNode input) {
        if (!input.has("remark") || input.path("remark").isNull()) return "";
        return text(input, "remark");
    }

    @GetMapping("/mall4cloud_rbac/role/page")
    Object page(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        if (page < 1 || size < 1 || size > 100) throw new ResponseStatusException(BAD_REQUEST);
        var all = permissions.roles(actor(auth));
        long offset = (long) (page - 1) * size;
        var items =
                offset >= all.size()
                        ? List.of()
                        : all.subList((int) offset, Math.min(all.size(), (int) offset + size));
        return Map.of("records", items, "total", all.size(), "page", page, "size", size);
    }

    private static String text(JsonNode input, String name) {
        if (!input.path(name).isTextual())
            throw new ResponseStatusException(BAD_REQUEST, "Text required: " + name);
        return input.path(name).textValue();
    }

    private static List<String> ids(JsonNode input, String name) {
        if (!input.path(name).isArray() || input.path(name).size() > 1000)
            throw new ResponseStatusException(BAD_REQUEST);
        var values = new ArrayList<String>();
        for (var id : input.path(name)) {
            if (!id.isTextual()) throw new ResponseStatusException(BAD_REQUEST);
            values.add(id.textValue());
        }
        return values;
    }

    private static MerchantPermissions.RoleInput roleInput(JsonNode input) {
        return new MerchantPermissions.RoleInput(
                text(input, "roleId"),
                text(input, "name"),
                remark(input),
                ids(input, "menuIds"),
                ids(input, "resourceIds"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(BAD_REQUEST)
    void invalid() {}
}
