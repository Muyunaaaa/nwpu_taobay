package com.nwpu.taobay.product.publication;

import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Removes catalog records while retaining independent cart snapshots and audit history. */
@Service
@Profile("product-db")
public class ProductDeletion {
    private final JdbcTemplate db;
    private final CatalogLock lock;
    private final CatalogAudit audit;

    public ProductDeletion(JdbcTemplate db, CatalogLock lock, CatalogAudit audit) {
        this.db = db;
        this.lock = lock;
        this.audit = audit;
    }

    private record Target(String shopId) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(ProductActor actor, String spuId) {
        id(spuId);
        lock.acquire("0");
        lock.acquire(actor.shopId());
        var target = target(spuId);
        if (!actor.shopId().equals(target.shopId())) throw missing();
        var detail = remove(spuId, target);
        audit.write(actor, "SPU_DELETE", spuId, detail);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deletePlatform(ProductPlatformActor actor, String spuId) {
        id(spuId);
        lock.acquire("0");
        var initial = target(spuId);
        if (initial.shopId() != null) lock.acquire(initial.shopId());
        // READ_COMMITTED observes the latest row/SKUs after waiting for directory locks.
        var target = target(spuId);
        var detail = remove(spuId, target);
        audit.writePlatform(actor.staffId(), "SPU_DELETE", spuId, detail);
    }

    private Target target(String spuId) {
        var rows =
                db.query(
                        "SELECT shop_id FROM product_spu WHERE spu_id=?",
                        (rs, row) -> new Target(rs.getString("shop_id")),
                        spuId);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    private Map<String, Object> remove(String spuId, Target target) {
        if (Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM product_sku WHERE spu_id=? AND locked_stock>0)",
                Boolean.class, spuId)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product has reserved stock");
        var skuIds =
                db.query(
                        "SELECT sku_id FROM product_sku WHERE spu_id=? ORDER BY sku_id",
                        (rs, row) -> rs.getString("sku_id"),
                        spuId);
        try {
            db.update("DELETE FROM product_spu_attr_reference WHERE spu_id=?", spuId);
            db.update("DELETE FROM product_sku WHERE spu_id=?", spuId);
            if (db.update("DELETE FROM product_spu WHERE spu_id=?", spuId) != 1) throw missing();
        } catch (DataIntegrityViolationException failure) {
            // A nested database cause would be handled as an infrastructure 503 by MVC.
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Referenced product cannot be removed");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("targetShopId", target.shopId());
        detail.put("skuIds", skuIds);
        return detail;
    }

    static void id(String value) {
        try {
            ProductActor.id(value);
        } catch (IllegalArgumentException failure) {
            throw invalid("Canonical positive product ID required");
        }
    }

    static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
    }
}
