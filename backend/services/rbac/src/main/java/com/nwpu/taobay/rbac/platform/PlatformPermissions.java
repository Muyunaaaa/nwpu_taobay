package com.nwpu.taobay.rbac.platform;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Platform authorization is independently stored; no merchant ID or role is consulted. This Java
 * service accepts a trusted identity, not a bearer credential. Every externally reachable caller
 * must obtain that identity through a live PlatformAuthentication check at its entry point for each
 * operation. Methods here check current grants in the database; they do not themselves inspect
 * session validity or credential versions.
 */
@Service
@Profile("rbac-db")
public class PlatformPermissions {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final PlatformPermissionLock lock;

    public PlatformPermissions(JdbcTemplate db, ObjectMapper json, PlatformPermissionLock lock) {
        this.db = db;
        this.json = json;
        this.lock = lock;
    }

    public record Menu(
            String menuId,
            String parentId,
            String name,
            String title,
            String route,
            String component,
            int type,
            boolean hidden,
            int sortOrder) {}

    public record Resource(
            String resourceId,
            String menuId,
            String name,
            String permissionCode,
            String serverPath,
            String httpMethod) {}

    public record Role(
            String roleId,
            String name,
            String remark,
            List<String> menuIds,
            List<String> resourceIds) {}

    public List<Resource> resources(PlatformIdentity actor) {
        return db.query(
                """
                SELECT DISTINCT r.* FROM platform_resource r
                JOIN platform_role_resource rr ON rr.resource_id=r.resource_id
                JOIN platform_staff_role sr ON sr.role_id=rr.role_id
                WHERE sr.staff_id=? ORDER BY r.resource_id
                """,
                (r, n) ->
                        new Resource(
                                r.getString("resource_id"),
                                r.getString("menu_id"),
                                r.getString("name"),
                                r.getString("permission_code"),
                                r.getString("server_path"),
                                r.getString("http_method")),
                actor.staffId());
    }

    public boolean allowed(PlatformIdentity actor, String code, String method, String path) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        """
SELECT EXISTS(SELECT 1 FROM platform_resource r
 JOIN platform_role_resource rr ON rr.resource_id=r.resource_id
 JOIN platform_staff_role sr ON sr.role_id=rr.role_id
 WHERE sr.staff_id=? AND r.permission_code=? AND r.http_method=? AND r.server_path=?)
""",
                        Boolean.class,
                        actor.staffId(),
                        code,
                        method,
                        path));
    }

    private void require(PlatformIdentity actor, String code, String method, String path) {
        if (!allowed(actor, code, method, path)) throw new ResponseStatusException(FORBIDDEN);
    }

    public List<Menu> menus(PlatformIdentity actor) {
        return db.query(
                """
WITH RECURSIVE visible AS (
 SELECT m.* FROM platform_menu m JOIN platform_role_menu rm ON rm.menu_id=m.menu_id
 JOIN platform_staff_role sr ON sr.role_id=rm.role_id WHERE sr.staff_id=?
 UNION DISTINCT SELECT p.* FROM platform_menu p JOIN visible v ON p.menu_id=v.parent_id
) SELECT * FROM visible ORDER BY sort_order,menu_id
""",
                (r, n) ->
                        new Menu(
                                r.getString("menu_id"),
                                r.getString("parent_id"),
                                r.getString("name"),
                                r.getString("title"),
                                r.getString("route"),
                                r.getString("component"),
                                r.getInt("menu_type"),
                                r.getBoolean("hidden"),
                                r.getInt("sort_order")),
                actor.staffId());
    }

    @Transactional(readOnly = true)
    public Role role(PlatformIdentity actor, String roleId) {
        PlatformIdentity.id(roleId);
        require(actor, "platform:role:read", "GET", "/mall4cloud_rbac/role");
        var roles =
                db.query(
                        "SELECT * FROM platform_role WHERE role_id=?",
                        (r, n) ->
                                new Role(
                                        r.getString("role_id"),
                                        r.getString("name"),
                                        r.getString("remark"),
                                        List.of(),
                                        List.of()),
                        roleId);
        if (roles.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var role = roles.get(0);
        return new Role(
                role.roleId(),
                role.name(),
                role.remark(),
                grants(roleId, "menu"),
                grants(roleId, "resource"));
    }

    private List<String> grants(String roleId, String type) {
        return db.queryForList(
                "SELECT "
                        + type
                        + "_id FROM platform_role_"
                        + type
                        + " WHERE role_id=? ORDER BY "
                        + type
                        + "_id",
                String.class,
                roleId);
    }

    static List<String> ids(List<String> values) {
        if (values == null || values.size() > 1000)
            throw new IllegalArgumentException("Invalid IDs");
        values.forEach(PlatformIdentity::id);
        return List.copyOf(new LinkedHashSet<>(values));
    }

    static void text(String value, int max, boolean optional) {
        if (value == null
                || (!optional && value.isBlank())
                || value.codePointCount(0, value.length()) > max)
            throw new IllegalArgumentException("Invalid text");
    }

    private void checkGrants(PlatformIdentity actor, List<String> menus, List<String> resourceIds) {
        var ownedMenus = menus(actor).stream().map(Menu::menuId).toList();
        var ownedResources = resources(actor);
        if (!ownedMenus.containsAll(menus)
                || !ownedResources.stream()
                        .map(Resource::resourceId)
                        .toList()
                        .containsAll(resourceIds))
            throw new ResponseStatusException(FORBIDDEN, "Cannot delegate unowned permissions");
        for (var resource : ownedResources)
            if (resourceIds.contains(resource.resourceId()) && !menus.contains(resource.menuId()))
                throw new IllegalArgumentException("Resource requires its menu");
    }

    @Transactional
    public void saveRole(PlatformIdentity actor, Role role, boolean update) {
        PlatformIdentity.id(role.roleId());
        text(role.name(), 255, false);
        text(role.remark(), 1000, true);
        var menus = ids(role.menuIds());
        var resources = ids(role.resourceIds());
        lock.acquire();
        require(
                actor,
                update ? "platform:role:update" : "platform:role:create",
                update ? "PUT" : "POST",
                "/mall4cloud_rbac/role");
        checkGrants(actor, menus, resources);
        if (update) {
            exists(role.roleId());
            checkGrants(actor, grants(role.roleId(), "menu"), grants(role.roleId(), "resource"));
            db.update(
                    "UPDATE platform_role SET name=?,remark=?,updated_at=CURRENT_TIMESTAMP(6) WHERE"
                            + " role_id=?",
                    role.name(),
                    role.remark(),
                    role.roleId());
            db.update("DELETE FROM platform_role_menu WHERE role_id=?", role.roleId());
            db.update("DELETE FROM platform_role_resource WHERE role_id=?", role.roleId());
        } else
            db.update(
                    "INSERT INTO platform_role(role_id,name,remark) VALUES (?,?,?)",
                    role.roleId(),
                    role.name(),
                    role.remark());
        for (String id : menus)
            db.update("INSERT INTO platform_role_menu VALUES (?,?)", role.roleId(), id);
        for (String id : resources)
            db.update("INSERT INTO platform_role_resource VALUES (?,?)", role.roleId(), id);
        audit(
                actor.staffId(),
                update ? "ROLE_UPDATE" : "ROLE_CREATE",
                role.roleId(),
                new Role(role.roleId(), role.name(), role.remark(), menus, resources));
    }

    private void exists(String roleId) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM platform_role WHERE role_id=?", Integer.class, roleId)
                != 1) throw new ResponseStatusException(NOT_FOUND);
    }

    @Transactional
    public void deleteRole(PlatformIdentity actor, String roleId) {
        PlatformIdentity.id(roleId);
        lock.acquire();
        require(actor, "platform:role:delete", "DELETE", "/mall4cloud_rbac/role");
        exists(roleId);
        checkGrants(actor, grants(roleId, "menu"), grants(roleId, "resource"));
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM platform_staff_role WHERE role_id=?",
                        Integer.class,
                        roleId)
                > 0) throw new ResponseStatusException(CONFLICT, "Role is assigned");
        db.update("DELETE FROM platform_role_menu WHERE role_id=?", roleId);
        db.update("DELETE FROM platform_role_resource WHERE role_id=?", roleId);
        db.update("DELETE FROM platform_role WHERE role_id=?", roleId);
        audit(actor.staffId(), "ROLE_DELETE", roleId, Map.of("roleId", roleId));
    }

    /** Caller must verify staff existence in the platform service before invoking. */
    @Transactional
    public void assign(PlatformIdentity actor, String staffId, List<String> roleIds) {
        PlatformIdentity.id(staffId);
        var selected = ids(roleIds);
        lock.acquire();
        ensureStaffAssignable(staffId);
        var ownedResources = resources(actor);
        if (ownedResources.stream()
                .noneMatch(
                        r ->
                                r.permissionCode().equals("platform:staff:assign")
                                        && r.httpMethod().equals("PUT")
                                        && r.serverPath().equals("/internal/platform-staff/roles")))
            throw new ResponseStatusException(FORBIDDEN);
        var ownedMenuIds = new HashSet<>(menus(actor).stream().map(Menu::menuId).toList());
        var ownedResourceIds =
                new HashSet<>(ownedResources.stream().map(Resource::resourceId).toList());
        var before =
                db.queryForList(
                        "SELECT role_id FROM platform_staff_role WHERE staff_id=? ORDER BY role_id",
                        String.class,
                        staffId);
        var affected = new HashSet<>(before);
        affected.addAll(selected);
        var affectedIds = new ArrayList<>(affected);
        var named = new NamedParameterJdbcTemplate(db);
        for (int offset = 0; offset < affectedIds.size(); offset += 500) {
            var batch = affectedIds.subList(offset, Math.min(offset + 500, affectedIds.size()));
            var parameters = Map.of("roles", batch);
            if (named.queryForObject(
                            "SELECT COUNT(*) FROM platform_role WHERE role_id IN (:roles)",
                            parameters,
                            Integer.class)
                    != batch.size()) throw new ResponseStatusException(NOT_FOUND);
            var roleMenus = new HashMap<String, HashSet<String>>();
            named.query(
                    "SELECT role_id,menu_id FROM platform_role_menu WHERE role_id IN (:roles)",
                    parameters,
                    (org.springframework.jdbc.core.RowCallbackHandler)
                            row ->
                                    roleMenus
                                            .computeIfAbsent(
                                                    row.getString("role_id"),
                                                    ignored -> new HashSet<>())
                                            .add(row.getString("menu_id")));
            var roleResources = new HashMap<String, HashSet<String>>();
            named.query(
                    "SELECT role_id,resource_id FROM platform_role_resource WHERE role_id IN"
                            + " (:roles)",
                    parameters,
                    (org.springframework.jdbc.core.RowCallbackHandler)
                            row ->
                                    roleResources
                                            .computeIfAbsent(
                                                    row.getString("role_id"),
                                                    ignored -> new HashSet<>())
                                            .add(row.getString("resource_id")));
            for (String role : batch) {
                var grantedMenus = roleMenus.getOrDefault(role, new HashSet<>());
                var grantedResources = roleResources.getOrDefault(role, new HashSet<>());
                if (!ownedMenuIds.containsAll(grantedMenus)
                        || !ownedResourceIds.containsAll(grantedResources))
                    throw new ResponseStatusException(
                            FORBIDDEN, "Cannot delegate unowned permissions");
                for (var resource : ownedResources)
                    if (grantedResources.contains(resource.resourceId())
                            && !grantedMenus.contains(resource.menuId()))
                        throw new IllegalArgumentException("Resource requires its menu");
            }
        }
        db.update("DELETE FROM platform_staff_role WHERE staff_id=?", staffId);
        for (String role : selected)
            db.update("INSERT INTO platform_staff_role VALUES (?,?)", staffId, role);
        audit(
                actor.staffId(),
                "STAFF_ROLES_REPLACE",
                staffId,
                Map.of("before", before, "after", selected));
    }

    /** Caller holds the platform lock, shared with permanent staff cleanup. */
    void ensureStaffAssignable(String staffId) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM platform_staff_tombstone WHERE staff_id=?",
                        Integer.class,
                        staffId)
                > 0)
            throw new ResponseStatusException(
                    CONFLICT, "Platform staff has been permanently removed");
    }

    void audit(String operator, String action, String target, Object detail) {
        try {
            db.update(
                    "INSERT INTO platform_permission_audit(operator_id,action,target_id,detail)"
                            + " VALUES (?,?,?,?)",
                    PlatformIdentity.id(operator),
                    action,
                    PlatformIdentity.id(target),
                    json.writeValueAsString(detail));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit serialization failed", e);
        }
    }
}
