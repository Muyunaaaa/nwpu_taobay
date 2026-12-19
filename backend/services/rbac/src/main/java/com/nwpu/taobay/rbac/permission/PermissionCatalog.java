package com.nwpu.taobay.rbac.permission;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Trusted provisioning seam, deliberately has no HTTP controller or default bootstrap identity. */
@Service
@Profile("rbac-db")
public class PermissionCatalog {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ShopPermissionLock shopLock;

    public PermissionCatalog(JdbcTemplate db, ObjectMapper json, ShopPermissionLock shopLock) {
        this.db = db;
        this.shopLock = shopLock;
        this.json = json;
    }

    @Transactional
    public void createMenu(String operatorId, MerchantPermissions.Menu menu) {
        MerchantIdentity.id(operatorId);
        MerchantIdentity.id(menu.menuId());
        if (menu.parentId() != null) MerchantIdentity.id(menu.parentId());
        if (menu.type() < 0
                || menu.type() > 1
                || menu.sortOrder() < 0
                || menu.name() == null
                || menu.name().isBlank()
                || menu.title() == null
                || menu.title().isBlank()
                || menu.route() == null
                || menu.route().isBlank()
                || menu.component() == null
                || (menu.type() == 1 && menu.component().isBlank()))
            throw new IllegalArgumentException("Invalid menu");
        db.update(
                "INSERT INTO merchant_menu VALUES (?,?,?,?,?,?,?,?,?)",
                menu.menuId(),
                menu.parentId(),
                menu.name(),
                menu.title(),
                menu.route(),
                menu.component(),
                menu.type(),
                menu.hidden(),
                menu.sortOrder());
        audit(operatorId, "CATALOG_MENU_CREATE", menu.menuId(), menu);
    }

    @Transactional
    public void createResource(String operatorId, MerchantPermissions.Resource resource) {
        MerchantIdentity.id(operatorId);
        MerchantIdentity.id(resource.resourceId());
        MerchantIdentity.id(resource.menuId());
        if (resource.permissionCode() == null
                || !resource.permissionCode().matches("[a-zA-Z0-9:_-]{1,128}")
                || resource.name() == null
                || resource.name().isBlank()
                || resource.serverPath() == null
                || !resource.serverPath().matches("/[a-zA-Z0-9/_{}.-]{1,511}")
                || !List.of("GET", "POST", "PUT", "PATCH", "DELETE")
                        .contains(resource.httpMethod()))
            throw new IllegalArgumentException("Invalid resource");
        db.update(
                "INSERT INTO merchant_resource VALUES (?,?,?,?,?,?)",
                resource.resourceId(),
                resource.menuId(),
                resource.name(),
                resource.permissionCode(),
                resource.serverPath(),
                resource.httpMethod());
        audit(operatorId, "CATALOG_RESOURCE_CREATE", resource.resourceId(), resource);
    }

    /** Called only by an explicitly authenticated administrative provisioning process. */
    @Transactional
    public void provisionRole(
            String operatorId, String shopId, String staffId, MerchantPermissions.RoleInput role) {
        MerchantIdentity.id(operatorId);
        MerchantIdentity.id(shopId);
        MerchantIdentity.id(staffId);
        MerchantIdentity.id(role.roleId());
        if (role.name() == null
                || role.name().isBlank()
                || role.remark() == null
                || role.menuIds() == null
                || role.resourceIds() == null) throw new IllegalArgumentException("Invalid role");
        shopLock.acquire(shopId);
        role.menuIds().forEach(MerchantIdentity::id);
        role.resourceIds().forEach(MerchantIdentity::id);
        for (String id : role.resourceIds()) {
            String menu =
                    db.queryForObject(
                            "SELECT menu_id FROM merchant_resource WHERE resource_id=?",
                            String.class,
                            id);
            if (!role.menuIds().contains(menu))
                throw new IllegalArgumentException("Resource requires its menu");
        }
        db.update(
                "INSERT INTO merchant_role(role_id,shop_id,name,remark) VALUES (?,?,?,?)",
                role.roleId(),
                shopId,
                role.name(),
                role.remark());
        for (String id : role.menuIds())
            db.update("INSERT INTO merchant_role_menu VALUES (?,?,?)", shopId, role.roleId(), id);
        for (String id : role.resourceIds())
            db.update(
                    "INSERT INTO merchant_role_resource VALUES (?,?,?)", shopId, role.roleId(), id);
        db.update("INSERT INTO merchant_staff_role VALUES (?,?,?)", shopId, staffId, role.roleId());
        try {
            db.update(
                    "INSERT INTO"
                        + " merchant_permission_audit(operator_id,shop_id,action,target_id,detail)"
                        + " VALUES (?,?, 'ROLE_PROVISION',?,?)",
                    operatorId,
                    shopId,
                    role.roleId(),
                    json.writeValueAsString(java.util.Map.of("staffId", staffId, "role", role)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private void audit(String operator, String action, String target, Object detail) {
        try {
            db.update(
                    "INSERT INTO"
                        + " merchant_permission_audit(operator_id,shop_id,action,target_id,detail)"
                        + " VALUES (?,0,?,?,?)",
                    operator,
                    action,
                    target,
                    json.writeValueAsString(detail));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
