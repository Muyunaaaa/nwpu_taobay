package com.nwpu.taobay.rbac.permission;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
@Profile("rbac-db")
public class MerchantPermissions {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ShopPermissionLock shopLock;

    public MerchantPermissions(JdbcTemplate db, ObjectMapper json, ShopPermissionLock shopLock) {
        this.db = db;
        this.shopLock = shopLock;
        this.json = json;
    }

    public record Resource(
            String resourceId,
            String menuId,
            String name,
            String permissionCode,
            String serverPath,
            String httpMethod) {}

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

    public record Role(
            String roleId,
            String name,
            String remark,
            String createdAt,
            String updatedAt,
            List<String> menuIds,
            List<String> resourceIds) {}

    public record RoleInput(
            String roleId,
            String name,
            String remark,
            List<String> menuIds,
            List<String> resourceIds) {}

    public List<Resource> resources(MerchantIdentity actor) {
        return db.query(
                """
                SELECT DISTINCT p.* FROM merchant_resource p
                JOIN merchant_role_resource rr ON rr.resource_id=p.resource_id
                JOIN merchant_staff_role sr ON sr.shop_id=rr.shop_id AND sr.role_id=rr.role_id
                WHERE sr.shop_id=? AND sr.staff_id=? ORDER BY p.resource_id
                """,
                (r, n) ->
                        new Resource(
                                r.getString("resource_id"),
                                r.getString("menu_id"),
                                r.getString("name"),
                                r.getString("permission_code"),
                                r.getString("server_path"),
                                r.getString("http_method")),
                actor.shopId(),
                actor.staffId());
    }

    public boolean allowed(MerchantIdentity actor, String code, String method, String path) {
        return resources(actor).stream()
                .anyMatch(
                        r ->
                                r.permissionCode().equals(code)
                                        && r.httpMethod().equals(method)
                                        && r.serverPath().equals(path));
    }

    private void require(MerchantIdentity actor, String code) {
        String method =
                switch (code) {
                    case "rbac:role:read" -> "GET";
                    case "rbac:role:create" -> "POST";
                    case "rbac:role:update", "rbac:staff:assign" -> "PUT";
                    case "rbac:role:delete" -> "DELETE";
                    default -> throw new IllegalArgumentException("Unknown management permission");
                };
        String path =
                code.equals("rbac:staff:assign")
                        ? "/internal/merchant-staff/roles"
                        : "/mall4cloud_rbac/role";
        if (!allowed(actor, code, method, path)) throw new ResponseStatusException(FORBIDDEN);
    }

    public List<Menu> menus(MerchantIdentity actor) {
        // Include ancestors so the granted routes remain navigable, never sibling menus.
        return db.query(
                """
                WITH RECURSIVE visible AS (
                 SELECT m.* FROM merchant_menu m JOIN merchant_role_menu rm ON rm.menu_id=m.menu_id
                 JOIN merchant_staff_role sr ON sr.shop_id=rm.shop_id AND sr.role_id=rm.role_id
                 WHERE sr.shop_id=? AND sr.staff_id=?
                 UNION DISTINCT
                 SELECT p.* FROM merchant_menu p JOIN visible v ON p.menu_id=v.parent_id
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
                actor.shopId(),
                actor.staffId());
    }

    public record RolePage(List<Role> records, long total, int page, int size) {}

    private static final RowMapper<Role> ROLE_ROW =
            (r, n) ->
                    new Role(
                            r.getString("role_id"),
                            r.getString("name"),
                            r.getString("remark"),
                            r.getString("created_at"),
                            r.getString("updated_at"),
                            List.of(),
                            List.of());

    @Transactional(readOnly = true)
    public List<Role> roles(MerchantIdentity actor) {
        require(actor, "rbac:role:read");
        return attachGrants(
                actor.shopId(),
                db.query(
                        "SELECT * FROM merchant_role WHERE shop_id=? ORDER BY role_id",
                        ROLE_ROW,
                        actor.shopId()));
    }

    @Transactional(readOnly = true)
    public Role role(MerchantIdentity actor, String roleId) {
        MerchantIdentity.id(roleId);
        require(actor, "rbac:role:read");
        var selected =
                db.query(
                        "SELECT * FROM merchant_role WHERE shop_id=? AND role_id=?",
                        ROLE_ROW,
                        actor.shopId(),
                        roleId);
        if (selected.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return attachGrants(actor.shopId(), selected).get(0);
    }

    @Transactional(readOnly = true)
    public RolePage rolePage(MerchantIdentity actor, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new ResponseStatusException(BAD_REQUEST);
        require(actor, "rbac:role:read");
        long total =
                db.queryForObject(
                        "SELECT COUNT(*) FROM merchant_role WHERE shop_id=?",
                        Long.class,
                        actor.shopId());
        long offset = (long) (page - 1) * size;
        var selected =
                db.query(
                        "SELECT * FROM merchant_role WHERE shop_id=? ORDER BY role_id LIMIT ?"
                            + " OFFSET ?",
                        ROLE_ROW,
                        actor.shopId(),
                        size,
                        offset);
        return new RolePage(attachGrants(actor.shopId(), selected), total, page, size);
    }

    private List<Role> attachGrants(String shop, List<Role> selected) {
        if (selected.isEmpty()) return List.of();
        var menus = new HashMap<String, List<String>>();
        var resources = new HashMap<String, List<String>>();
        // Keep IN parameters bounded for the unpaginated role/list endpoint as well.
        for (int start = 0; start < selected.size(); start += 500) {
            var ids =
                    selected.subList(start, Math.min(start + 500, selected.size())).stream()
                            .map(Role::roleId)
                            .toList();
            readGrants(shop, ids, "menu", menus);
            readGrants(shop, ids, "resource", resources);
        }
        return selected.stream()
                .map(
                        r ->
                                new Role(
                                        r.roleId(),
                                        r.name(),
                                        r.remark(),
                                        r.createdAt(),
                                        r.updatedAt(),
                                        List.copyOf(menus.getOrDefault(r.roleId(), List.of())),
                                        List.copyOf(resources.getOrDefault(r.roleId(), List.of()))))
                .toList();
    }

    private void readGrants(
            String shop, List<String> roleIds, String kind, Map<String, List<String>> target) {
        new NamedParameterJdbcTemplate(db)
                .query(
                        "SELECT role_id,"
                                + kind
                                + "_id FROM merchant_role_"
                                + kind
                                + " WHERE shop_id=:shop AND role_id IN (:roles) ORDER BY role_id,"
                                + kind
                                + "_id",
                        Map.of("shop", shop, "roles", roleIds),
                        (org.springframework.jdbc.core.RowCallbackHandler)
                                row ->
                                        target.computeIfAbsent(
                                                        row.getString("role_id"),
                                                        ignored -> new ArrayList<>())
                                                .add(row.getString(kind + "_id")));
    }

    private List<String> roleIds(String shop, String role, String kind) {
        return db.queryForList(
                "SELECT "
                        + kind
                        + "_id FROM merchant_role_"
                        + kind
                        + " WHERE shop_id=? AND role_id=? ORDER BY "
                        + kind
                        + "_id",
                String.class,
                shop,
                role);
    }

    private void audit(MerchantIdentity actor, String action, String target, Object detail) {
        try {
            db.update(
                    "INSERT INTO"
                        + " merchant_permission_audit(operator_id,shop_id,action,target_id,detail)"
                        + " VALUES (?,?,?,?,?)",
                    actor.staffId(),
                    actor.shopId(),
                    action,
                    target,
                    json.writeValueAsString(detail));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid audit detail", e);
        }
    }

    private void roleExists(String shop, String role) {
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM merchant_role WHERE shop_id=? AND role_id=?",
                        Integer.class,
                        shop,
                        role)
                != 1) throw new ResponseStatusException(NOT_FOUND);
    }

    private static void text(String value, int max, boolean blank) {
        if (value == null
                || (!blank && value.isBlank())
                || value.codePointCount(0, value.length()) > max)
            throw new ResponseStatusException(BAD_REQUEST, "Invalid text");
    }

    private static List<String> ids(List<String> ids) {
        if (ids == null || ids.size() > 1000)
            throw new ResponseStatusException(BAD_REQUEST, "Invalid IDs");
        ids.forEach(MerchantIdentity::id);
        return List.copyOf(new LinkedHashSet<>(ids));
    }

    private void checkGrants(
            MerchantIdentity actor, List<String> menuIds, List<String> resourceIds) {
        var menus = menus(actor).stream().map(Menu::menuId).toList();
        var resources = resources(actor);
        if (!menus.containsAll(menuIds)
                || !resources.stream().map(Resource::resourceId).toList().containsAll(resourceIds))
            throw new ResponseStatusException(FORBIDDEN, "Cannot delegate unowned permissions");
        for (var resource : resources)
            if (resourceIds.contains(resource.resourceId()) && !menuIds.contains(resource.menuId()))
                throw new ResponseStatusException(BAD_REQUEST, "Resource requires its menu");
    }

    public void requireCreate(MerchantIdentity actor) {
        require(actor, "rbac:role:create");
    }

    @Transactional
    public void saveRole(MerchantIdentity actor, RoleInput input, boolean update) {
        MerchantIdentity.id(input.roleId());
        text(input.name(), 255, false);
        text(input.remark(), 1000, true);
        var menus = ids(input.menuIds());
        var resources = ids(input.resourceIds());
        shopLock.acquire(actor.shopId());
        require(actor, update ? "rbac:role:update" : "rbac:role:create");
        checkGrants(actor, menus, resources);
        try {
            if (update) {
                roleExists(actor.shopId(), input.roleId());
                // Existing inaccessible grants must not be silently altered by a less privileged
                // operator.
                checkGrants(
                        actor,
                        roleIds(actor.shopId(), input.roleId(), "menu"),
                        roleIds(actor.shopId(), input.roleId(), "resource"));
                db.update(
                        "UPDATE merchant_role SET name=?,remark=?,updated_at=CURRENT_TIMESTAMP(6)"
                                + " WHERE shop_id=? AND role_id=?",
                        input.name(),
                        input.remark(),
                        actor.shopId(),
                        input.roleId());
                db.update(
                        "DELETE FROM merchant_role_menu WHERE shop_id=? AND role_id=?",
                        actor.shopId(),
                        input.roleId());
                db.update(
                        "DELETE FROM merchant_role_resource WHERE shop_id=? AND role_id=?",
                        actor.shopId(),
                        input.roleId());
            } else
                db.update(
                        "INSERT INTO merchant_role(role_id,shop_id,name,remark) VALUES (?,?,?,?)",
                        input.roleId(),
                        actor.shopId(),
                        input.name(),
                        input.remark());
            for (String id : menus)
                db.update(
                        "INSERT INTO merchant_role_menu VALUES (?,?,?)",
                        actor.shopId(),
                        input.roleId(),
                        id);
            for (String id : resources)
                db.update(
                        "INSERT INTO merchant_role_resource VALUES (?,?,?)",
                        actor.shopId(),
                        input.roleId(),
                        id);
            audit(actor, update ? "ROLE_UPDATE" : "ROLE_CREATE", input.roleId(), input);
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(CONFLICT, "Role already exists");
        }
    }

    @Transactional
    public void deleteRole(MerchantIdentity actor, String role) {
        MerchantIdentity.id(role);
        shopLock.acquire(actor.shopId());
        require(actor, "rbac:role:delete");
        roleExists(actor.shopId(), role);
        checkGrants(
                actor,
                roleIds(actor.shopId(), role, "menu"),
                roleIds(actor.shopId(), role, "resource"));
        if (db.queryForObject(
                        "SELECT COUNT(*) FROM merchant_staff_role WHERE shop_id=? AND role_id=?",
                        Integer.class,
                        actor.shopId(),
                        role)
                > 0) throw new ResponseStatusException(CONFLICT, "Role is assigned");
        db.update(
                "DELETE FROM merchant_role_resource WHERE shop_id=? AND role_id=?",
                actor.shopId(),
                role);
        db.update(
                "DELETE FROM merchant_role_menu WHERE shop_id=? AND role_id=?",
                actor.shopId(),
                role);
        db.update("DELETE FROM merchant_role WHERE shop_id=? AND role_id=?", actor.shopId(), role);
        audit(actor, "ROLE_DELETE", role, Map.of("roleId", role));
    }

    @Transactional
    public void assign(MerchantIdentity actor, String staff, List<String> roleIds) {
        MerchantIdentity.id(staff);
        var roles = ids(roleIds);
        shopLock.acquire(actor.shopId());
        require(actor, "rbac:staff:assign");
        var old =
                db.queryForList(
                        "SELECT role_id FROM merchant_staff_role WHERE shop_id=? AND staff_id=?",
                        String.class,
                        actor.shopId(),
                        staff);
        var affected = new LinkedHashSet<>(old);
        affected.addAll(roles);
        for (String role : affected) {
            roleExists(actor.shopId(), role);
            checkGrants(
                    actor,
                    roleIds(actor.shopId(), role, "menu"),
                    roleIds(actor.shopId(), role, "resource"));
        }
        db.update(
                "DELETE FROM merchant_staff_role WHERE shop_id=? AND staff_id=?",
                actor.shopId(),
                staff);
        for (String role : roles)
            db.update(
                    "INSERT INTO merchant_staff_role VALUES (?,?,?)", actor.shopId(), staff, role);
        audit(actor, "STAFF_ROLES_REPLACE", staff, Map.of("before", old, "after", roles));
    }
}
