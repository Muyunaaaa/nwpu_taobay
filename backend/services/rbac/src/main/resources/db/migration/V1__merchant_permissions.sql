CREATE TABLE merchant_menu (
 menu_id BIGINT NOT NULL PRIMARY KEY,
 parent_id BIGINT NULL,
 name VARCHAR(255) NOT NULL,
 title VARCHAR(255) NOT NULL,
 route VARCHAR(512) NOT NULL,
 component VARCHAR(512) NOT NULL,
 menu_type TINYINT NOT NULL CHECK(menu_type IN (0,1)),
 hidden BOOLEAN NOT NULL,
 sort_order INT NOT NULL CHECK(sort_order >= 0),
 FOREIGN KEY(parent_id) REFERENCES merchant_menu(menu_id)
);
CREATE TABLE merchant_resource (
 resource_id BIGINT NOT NULL PRIMARY KEY,
 menu_id BIGINT NOT NULL,
 name VARCHAR(255) NOT NULL,
 permission_code VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 server_path VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 http_method VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 FOREIGN KEY(menu_id) REFERENCES merchant_menu(menu_id)
);
CREATE TABLE merchant_role (
 role_id BIGINT NOT NULL PRIMARY KEY,
 shop_id BIGINT NOT NULL,
 name VARCHAR(255) NOT NULL,
 remark VARCHAR(1000) NOT NULL,
 created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE(shop_id,role_id),
 UNIQUE(shop_id,name)
);
CREATE TABLE merchant_role_menu (
 shop_id BIGINT NOT NULL,role_id BIGINT NOT NULL,menu_id BIGINT NOT NULL,
 PRIMARY KEY(shop_id,role_id,menu_id),
 FOREIGN KEY(shop_id,role_id) REFERENCES merchant_role(shop_id,role_id),
 FOREIGN KEY(menu_id) REFERENCES merchant_menu(menu_id)
);
CREATE TABLE merchant_role_resource (
 shop_id BIGINT NOT NULL,role_id BIGINT NOT NULL,resource_id BIGINT NOT NULL,
 PRIMARY KEY(shop_id,role_id,resource_id),
 FOREIGN KEY(shop_id,role_id) REFERENCES merchant_role(shop_id,role_id),
 FOREIGN KEY(resource_id) REFERENCES merchant_resource(resource_id)
);
CREATE TABLE merchant_staff_role (
 shop_id BIGINT NOT NULL,staff_id BIGINT NOT NULL,role_id BIGINT NOT NULL,
 PRIMARY KEY(shop_id,staff_id,role_id),
 FOREIGN KEY(shop_id,role_id) REFERENCES merchant_role(shop_id,role_id)
);
CREATE TABLE merchant_permission_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 operator_id BIGINT NOT NULL,
 shop_id BIGINT NOT NULL,
 action VARCHAR(64) NOT NULL,
 target_id BIGINT NOT NULL,
 detail TEXT NOT NULL,
 occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);
CREATE TABLE merchant_permission_lock (shop_id BIGINT NOT NULL PRIMARY KEY);
