package com.nwpu.taobay.product.publication;

import com.nwpu.taobay.product.common.CatalogAudit;
import com.nwpu.taobay.product.common.CatalogLock;
import com.nwpu.taobay.product.common.ProductActor;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Narrow merchant updates preserve publication metadata and existing SKU identities. */
@Service
@Profile("product-db")
public class ProductQuickEdit {
    private final JdbcTemplate db;
    private final ProductPublication publication;
    private final CatalogLock lock;
    private final CatalogAudit audit;

    public ProductQuickEdit(
            JdbcTemplate db, ProductPublication publication, CatalogLock lock, CatalogAudit audit) {
        this.db = db;
        this.publication = publication;
        this.lock = lock;
        this.audit = audit;
    }

    public record SkuChange(String skuId, BigDecimal price, Integer stock) {}

    public record Input(String name, Integer sortOrder, List<SkuChange> skus) {}

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(ProductActor actor, String spuId, Input input) {
        id(spuId);
        validate(input);
        // Read ownership and stock only after every earlier catalog writer has completed.
        lock.acquire("0");
        lock.acquire(actor.shopId());
        var before = publication.get(actor, spuId);
        var existing = new HashMap<String, ProductPublication.Sku>();
        before.skus().forEach(sku -> existing.put(sku.skuId(), sku));
        boolean stocksChanged = false;
        var requestedStock = new HashMap<String, Integer>();
        if (input.skus() != null) {
            for (var change : input.skus()) {
                if (!existing.containsKey(change.skuId()))
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            for (var change : input.skus()) {
                var current = existing.get(change.skuId());
                if (change.stock() != null) {
                    if (change.stock() < current.stock())
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT, "Stock cannot be reduced");
                    stocksChanged = true;
                    requestedStock.put(change.skuId(), change.stock());
                }
            }
        }
        long totalStock = 0;
        if (stocksChanged) {
            try {
                for (var sku : before.skus())
                    totalStock =
                            Math.addExact(
                                    totalStock,
                                    requestedStock.getOrDefault(sku.skuId(), sku.stock()));
            } catch (ArithmeticException e) {
                throw invalid("Total stock outside range");
            }
        }
        // No database mutation occurs until the complete patch has been validated.
        var columns = new ArrayList<String>();
        var values = new ArrayList<Object>();
        var fields = new ArrayList<String>();
        if (input.name() != null) {
            columns.add("name=?");
            values.add(input.name());
            fields.add("name");
        }
        if (input.sortOrder() != null) {
            columns.add("sort_order=?");
            values.add(input.sortOrder());
            fields.add("sortOrder");
        }
        if (stocksChanged) {
            columns.add("total_stock=?");
            values.add(totalStock);
        }
        columns.add("content_revision=content_revision+1");
        columns.add("updated_at=CURRENT_TIMESTAMP(6)");
        values.add(spuId);
        values.add(actor.shopId());
        db.update(
                "UPDATE product_spu SET "
                        + String.join(",", columns)
                        + " WHERE spu_id=? AND shop_id=?",
                values.toArray());
        var changedSkus = new ArrayList<Map<String, Object>>();
        if (input.skus() != null) {
            for (var change : input.skus()) {
                var skuColumns = new ArrayList<String>();
                var skuValues = new ArrayList<Object>();
                var skuFields = new ArrayList<String>();
                if (change.price() != null) {
                    skuColumns.add("price=?");
                    skuValues.add(change.price());
                    skuColumns.add("price_fen=?");
                    skuValues.add(fen(change.price()));
                    skuFields.add("price");
                }
                if (change.stock() != null) {
                    // Merchant stock includes units already reserved by unpaid orders.
                    skuColumns.add("available_stock=?-locked_stock");
                    skuValues.add(change.stock());
                    skuFields.add("stock");
                }
                skuValues.add(change.skuId());
                skuValues.add(spuId);
                db.update(
                        "UPDATE product_sku SET "
                                + String.join(",", skuColumns)
                                + " WHERE sku_id=? AND spu_id=?",
                        skuValues.toArray());
                changedSkus.add(Map.of("skuId", change.skuId(), "fields", skuFields));
            }
        }
        var detail = new LinkedHashMap<String, Object>();
        detail.put("fields", fields);
        detail.put("skus", changedSkus);
        audit.write(actor, "SPU_QUICK_UPDATE", spuId, detail);
    }

    private static void validate(Input input) {
        if (input == null
                || (input.name() == null && input.sortOrder() == null && input.skus() == null))
            throw invalid("Product changes required");
        if (input.name() != null && input.name().isBlank()) throw invalid("Name required");
        if (input.sortOrder() != null && (input.sortOrder() < 0 || input.sortOrder() > 32767))
            throw invalid("Sort outside range");
        if (input.skus() == null) return;
        if (input.skus().isEmpty()) throw invalid("SKU changes required");
        var seen = new HashSet<String>();
        for (var change : input.skus()) {
            if (change == null || (change.price() == null && change.stock() == null))
                throw invalid("SKU price or stock required");
            id(change.skuId());
            if (!seen.add(change.skuId())) throw invalid("Duplicate SKU");
            if (change.price() != null) fen(change.price());
            if (change.stock() != null && change.stock() < 0) throw invalid("Invalid stock");
        }
    }

    private static long fen(BigDecimal price) {
        try {
            if (price.signum() <= 0) throw invalid("Positive SKU price required");
            return price.movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw invalid("Price must be exact cents within signed long range");
        }
    }

    private static void id(String value) {
        try {
            ProductActor.id(value);
        } catch (IllegalArgumentException e) {
            throw invalid("Canonical positive ID required");
        }
    }

    static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
