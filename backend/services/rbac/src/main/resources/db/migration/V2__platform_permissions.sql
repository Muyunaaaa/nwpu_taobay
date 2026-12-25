CREATE TABLE platform_menu (
 menu_id BIGINT NOT NULL PRIMARY KEY CHECK(menu_id > 0),
 parent_id BIGINT NULL,
 name VARCHAR(255) NOT NULL,
 title VARCHAR(255) NOT NULL,
 route VARCHAR(512) NOT NULL,
 component VARCHAR(512) NOT NULL,
 menu_type TINYINT NOT NULL CHECK(menu_type IN (0,1)),
 hidden BOOLEAN NOT NULL,
 sort_order INT NOT NULL CHECK(sort_order >= 0),
 CONSTRAINT chk_platform_menu_not_self_parent CHECK(parent_id IS NULL OR parent_id<>menu_id),
 FOREIGN KEY(parent_id) REFERENCES platform_menu(menu_id)
);
CREATE TABLE platform_resource (
 resource_id BIGINT NOT NULL PRIMARY KEY CHECK(resource_id > 0),
 menu_id BIGINT NOT NULL,
 name VARCHAR(255) NOT NULL,
 permission_code VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 server_path VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 http_method VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 FOREIGN KEY(menu_id) REFERENCES platform_menu(menu_id)
);
CREATE TABLE platform_role (
 role_id BIGINT NOT NULL PRIMARY KEY CHECK(role_id > 0),
 name VARCHAR(255) NOT NULL UNIQUE,
 remark VARCHAR(1000) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE TABLE platform_role_menu (
 role_id BIGINT NOT NULL,menu_id BIGINT NOT NULL,
 PRIMARY KEY(role_id,menu_id),
 FOREIGN KEY(role_id) REFERENCES platform_role(role_id),
 FOREIGN KEY(menu_id) REFERENCES platform_menu(menu_id)
);
CREATE TABLE platform_role_resource (
 role_id BIGINT NOT NULL,resource_id BIGINT NOT NULL,
 PRIMARY KEY(role_id,resource_id),
 FOREIGN KEY(role_id) REFERENCES platform_role(role_id),
 FOREIGN KEY(resource_id) REFERENCES platform_resource(resource_id)
);
CREATE TABLE platform_staff_role (
 staff_id BIGINT NOT NULL CHECK(staff_id > 0),role_id BIGINT NOT NULL,
 PRIMARY KEY(staff_id,role_id),
 FOREIGN KEY(role_id) REFERENCES platform_role(role_id)
);
CREATE TABLE platform_permission_lock (lock_id TINYINT NOT NULL PRIMARY KEY CHECK(lock_id=1));
CREATE TABLE platform_permission_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 operator_id BIGINT NOT NULL CHECK(operator_id > 0),
 action VARCHAR(64) NOT NULL,
 target_id BIGINT NOT NULL CHECK(target_id > 0),
 detail JSON NOT NULL,
 occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
