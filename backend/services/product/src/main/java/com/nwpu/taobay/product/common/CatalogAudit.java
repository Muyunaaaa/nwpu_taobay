package com.nwpu.taobay.product.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("product-db")
public class CatalogAudit {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public CatalogAudit(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(ProductActor actor, String action, String targetId, Object detail) {
        insert(actor.staffId(), actor.shopId(), action, targetId, detail);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void writePlatform(String operatorId, String action, String targetId, Object detail) {
        insert(ProductActor.id(operatorId), "0", action, targetId, detail);
    }

    private void insert(
            String staffId, String shopId, String action, String targetId, Object detail) {
        try {
            db.update(
                    "INSERT INTO product_catalog_audit(staff_id,shop_id,action,target_id,detail)"
                        + " VALUES(?,?,?,?,?)",
                    staffId,
                    shopId,
                    action,
                    ProductActor.id(targetId),
                    json.writeValueAsString(detail));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit serialization failed", e);
        }
    }
}
