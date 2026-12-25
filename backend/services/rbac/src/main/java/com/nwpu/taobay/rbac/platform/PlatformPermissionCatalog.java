package com.nwpu.taobay.rbac.platform;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Administrative Java seam, with no HTTP/bootstrap endpoint or implicit administrator. An embedding
 * provisioning process must authenticate its operator, explicitly authorize catalog/initial-grant
 * administration, verify staff existence through platform-service, and obtain each business ID from
 * Leaf before invoking these methods.
 */
@Service
@Profile("rbac-db")
public class PlatformPermissionCatalog {
    private final JdbcTemplate db;
    private final PlatformPermissionLock lock;
    private final PlatformPermissions permissions;

    public PlatformPermissionCatalog(
            JdbcTemplate db, PlatformPermissionLock lock, PlatformPermissions permissions) {
        this.db = db;
        this.lock = lock;
        this.permissions = permissions;
    }

    @Transactional
    public void createMenu(String operator, PlatformPermissions.Menu menu) {
        PlatformIdentity.id(operator);
        PlatformIdentity.id(menu.menuId());
        if (menu.parentId() != null) PlatformIdentity.id(menu.parentId());
        if (menu.menuId().equals(menu.parentId()))
            throw new IllegalArgumentException("Menu cannot parent itself");
        PlatformPermissions.text(menu.name(), 255, false);
        PlatformPermissions.text(menu.title(), 255, false);
        PlatformPermissions.text(menu.route(), 512, false);
        PlatformPermissions.text(menu.component(), 512, menu.type() == 0);
        if (menu.type() < 0 || menu.type() > 1 || menu.sortOrder() < 0)
            throw new IllegalArgumentException("Invalid menu");
        lock.acquire();
        if (menu.parentId() != null) {
            int depth =
                    db.queryForObject(
                            "WITH RECURSIVE ancestors AS (SELECT menu_id,parent_id,1 depth FROM"
                                    + " platform_menu WHERE menu_id=? UNION ALL SELECT"
                                    + " p.menu_id,p.parent_id,a.depth+1 FROM platform_menu p JOIN"
                                    + " ancestors a ON p.menu_id=a.parent_id) SELECT"
                                    + " COALESCE(MAX(depth),0) FROM ancestors",
                            Integer.class,
                            menu.parentId());
            if (depth >= 32)
                throw new IllegalArgumentException("Platform menus have at most 32 levels");
        }
        db.update(
                "INSERT INTO platform_menu VALUES (?,?,?,?,?,?,?,?,?)",
                menu.menuId(),
                menu.parentId(),
                menu.name(),
                menu.title(),
                menu.route(),
                menu.component(),
                menu.type(),
                menu.hidden(),
                menu.sortOrder());
        permissions.audit(operator, "MENU_CREATE", menu.menuId(), menu);
    }

    @Transactional
    public void createResource(String operator, PlatformPermissions.Resource resource) {
        PlatformIdentity.id(operator);
        PlatformIdentity.id(resource.resourceId());
        PlatformIdentity.id(resource.menuId());
        PlatformPermissions.text(resource.name(), 255, false);
        if (resource.permissionCode() == null
                || !resource.permissionCode().matches("[a-zA-Z0-9:_-]{1,128}")
                || resource.serverPath() == null
                || !resource.serverPath().matches("/[a-zA-Z0-9/_{}.-]{1,511}")
                || !List.of("GET", "POST", "PUT", "PATCH", "DELETE")
                        .contains(resource.httpMethod()))
            throw new IllegalArgumentException("Invalid resource");
        lock.acquire();
        db.update(
                "INSERT INTO platform_resource VALUES (?,?,?,?,?,?)",
                resource.resourceId(),
                resource.menuId(),
                resource.name(),
                resource.permissionCode(),
                resource.serverPath(),
                resource.httpMethod());
        permissions.audit(operator, "RESOURCE_CREATE", resource.resourceId(), resource);
    }

    @Transactional
    public void provisionRole(String operator, String staffId, PlatformPermissions.Role role) {
        PlatformIdentity.id(operator);
        PlatformIdentity.id(staffId);
        PlatformIdentity.id(role.roleId());
        PlatformPermissions.text(role.name(), 255, false);
        PlatformPermissions.text(role.remark(), 1000, true);
        var menus = PlatformPermissions.ids(role.menuIds());
        var resources = PlatformPermissions.ids(role.resourceIds());
        lock.acquire();
        permissions.ensureStaffAssignable(staffId);
        for (String id : resources) {
            String menu =
                    db.queryForObject(
                            "SELECT menu_id FROM platform_resource WHERE resource_id=?",
                            String.class,
                            id);
            if (!menus.contains(menu))
                throw new IllegalArgumentException("Resource requires its menu");
        }
        db.update(
                "INSERT INTO platform_role(role_id,name,remark) VALUES (?,?,?)",
                role.roleId(),
                role.name(),
                role.remark());
        for (String id : menus)
            db.update("INSERT INTO platform_role_menu VALUES (?,?)", role.roleId(), id);
        for (String id : resources)
            db.update("INSERT INTO platform_role_resource VALUES (?,?)", role.roleId(), id);
        db.update("INSERT INTO platform_staff_role VALUES (?,?)", staffId, role.roleId());
        permissions.audit(
                operator,
                "ROLE_PROVISION",
                role.roleId(),
                Map.of(
                        "staffId",
                        staffId,
                        "role",
                        new PlatformPermissions.Role(
                                role.roleId(), role.name(), role.remark(), menus, resources)));
    }
}
