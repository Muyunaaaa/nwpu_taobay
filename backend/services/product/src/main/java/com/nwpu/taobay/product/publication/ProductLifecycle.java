package com.nwpu.taobay.product.publication;

import com.nwpu.taobay.product.common.*;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Service
@Profile("product-db")
public class ProductLifecycle {
    private final JdbcTemplate db;
    private final CatalogLock lock;
    private final CatalogAudit audit;
    private final ProductPublication publication;

    public ProductLifecycle(
            JdbcTemplate db, CatalogLock lock, CatalogAudit audit, ProductPublication publication) {
        this.db = db;
        this.lock = lock;
        this.audit = audit;
        this.publication = publication;
    }

    public record Detail(
            String spuId,
            String shopId,
            boolean published,
            String status,
            String contentRevision,
            String applicationNo,
            String submittedRevision,
            boolean applicationStale,
            String violationReason,
            String applicationText,
            String reviewDecision,
            String reviewNote,
            String requestedAt,
            String reviewedAt) {}

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Detail get(ProductActor actor, String spuId) {
        var row = read(spuId);
        own(actor, row);
        return detail(spuId, row);
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Detail getPlatform(ProductPlatformActor actor, String spuId) {
        return detail(spuId, read(spuId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void status(ProductActor actor, String spuId, String status, String reason) {
        if ("VIOLATION".equals(status)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var row = locked(spuId, actor);
        change(actor, null, spuId, row, status, reason);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void statusPlatform(
            ProductPlatformActor actor, String spuId, String status, String reason) {
        var row = locked(spuId, null);
        change(null, actor, spuId, row, status, reason);
    }

    private void change(
            ProductActor actor,
            ProductPlatformActor platform,
            String spuId,
            Map<String, Object> row,
            String status,
            String reason) {
        if (!"PUBLISHED".equals(status)
                && !"UNPUBLISHED".equals(status)
                && !"VIOLATION".equals(status)) throw invalid("Invalid target status");
        if ("VIOLATION".equals(status)) {
            text(reason);
            if ("BLOCKED".equals(row.get("moderation_state"))
                    && Objects.equals(reason, row.get("violation_reason"))
                    && row.get("submitted_revision") == null
                    && row.get("review_decision") == null) return;
            db.update(
                    "UPDATE product_spu SET"
                        + " published=FALSE,moderation_state='BLOCKED',violation_reason=?,submitted_revision=NULL,application_text=NULL,review_decision=NULL,review_note=NULL,requested_at=NULL,reviewed_at=NULL"
                        + " WHERE spu_id=?",
                    reason,
                    spuId);
        } else {
            if (reason != null) throw invalid("Reason is only supported for violation");
            boolean publish = "PUBLISHED".equals(status);
            if (publish && !"CLEAR".equals(row.get("moderation_state")))
                throw conflict("Relisting review required");
            if (flag(row.get("published")) == publish) return;
            if (publish) publication.requirePublishable(string(row.get("shop_id")), spuId);
            db.update("UPDATE product_spu SET published=? WHERE spu_id=?", publish, spuId);
        }
        var data = auditDetail(row);
        data.put("status", status);
        data.put("reason", reason);
        write(actor, platform, "SPU_STATUS_CHANGE", spuId, data);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail apply(
            ProductActor actor, String spuId, String contentRevision, String applicationText) {
        id(contentRevision);
        text(applicationText);
        var row = locked(spuId, actor);
        if (!contentRevision.equals(string(row.get("content_revision"))))
            throw conflict("Product revision changed");
        String state = string(row.get("moderation_state"));
        boolean sameRevision =
                Objects.equals(row.get("submitted_revision"), row.get("content_revision"));
        if ("PENDING".equals(state) && sameRevision) {
            if (applicationText.equals(row.get("application_text"))) return detail(spuId, row);
            throw conflict("Current application already submitted");
        }
        if (!"BLOCKED".equals(state) && !"PENDING".equals(state))
            throw conflict("Product is not blocked");
        if ("REJECTED".equals(row.get("review_decision"))
                && number(row, "content_revision") <= number(row, "submitted_revision"))
            throw conflict("Save a new revision before reapplying");
        if (number(row, "application_no") == Long.MAX_VALUE)
            throw conflict("Application sequence exhausted");
        publication.requirePublishable(string(row.get("shop_id")), spuId);
        db.update(
                "UPDATE product_spu SET"
                    + " published=FALSE,moderation_state='PENDING',application_no=application_no+1,submitted_revision=content_revision,application_text=?,review_decision=NULL,review_note=NULL,requested_at=CURRENT_TIMESTAMP(6),reviewed_at=NULL"
                    + " WHERE spu_id=?",
                applicationText,
                spuId);
        var after = read(spuId);
        audit.write(actor, "SPU_RELIST_APPLY", spuId, auditDetail(after));
        return detail(spuId, after);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void review(
            ProductPlatformActor actor,
            String spuId,
            String applicationNo,
            String decision,
            String note) {
        id(applicationNo);
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision))
            throw invalid("Invalid review decision");
        if ("REJECT".equals(decision) || note != null) text(note);
        var row = locked(spuId, null);
        if (!applicationNo.equals(string(row.get("application_no"))))
            throw conflict("Application changed");
        String saved = "APPROVE".equals(decision) ? "APPROVED" : "REJECTED";
        if (saved.equals(row.get("review_decision"))
                && Objects.equals(note, row.get("review_note"))) return;
        if (!"PENDING".equals(row.get("moderation_state"))
                || !Objects.equals(row.get("submitted_revision"), row.get("content_revision")))
            throw conflict("Application is no longer current");
        boolean approve = "APPROVE".equals(decision);
        if (approve) publication.requirePublishable(string(row.get("shop_id")), spuId);
        db.update(
                "UPDATE product_spu SET"
                    + " published=?,moderation_state=?,violation_reason=?,review_decision=?,review_note=?,reviewed_at=CURRENT_TIMESTAMP(6)"
                    + " WHERE spu_id=?",
                approve,
                approve ? "CLEAR" : "BLOCKED",
                approve ? null : row.get("violation_reason"),
                saved,
                note,
                spuId);
        var data = auditDetail(row);
        data.put("decision", saved);
        data.put("note", note);
        audit.writePlatform(actor.staffId(), "SPU_RELIST_REVIEW", spuId, data);
    }

    private Map<String, Object> locked(String spuId, ProductActor actor) {
        id(spuId);
        lock.acquire("0");
        if (actor != null) lock.acquire(actor.shopId());
        else {
            String shop = string(read(spuId).get("shop_id"));
            if (shop != null) lock.acquire(shop);
        }
        var row = read(spuId);
        if (actor != null) own(actor, row);
        return row;
    }

    private Map<String, Object> read(String spuId) {
        id(spuId);
        var rows = db.queryForList("SELECT * FROM product_spu WHERE spu_id=?", spuId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    private static void own(ProductActor actor, Map<String, Object> row) {
        if (!actor.shopId().equals(string(row.get("shop_id"))))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static Detail detail(String spuId, Map<String, Object> row) {
        boolean published = flag(row.get("published"));
        String state = string(row.get("moderation_state"));
        String status =
                "PENDING".equals(state)
                        ? "PENDING_REVIEW"
                        : "BLOCKED".equals(state)
                                ? "VIOLATION"
                                : published ? "PUBLISHED" : "UNPUBLISHED";
        return new Detail(
                spuId,
                string(row.get("shop_id")),
                published,
                status,
                string(row.get("content_revision")),
                string(row.get("application_no")),
                string(row.get("submitted_revision")),
                "PENDING".equals(state)
                        && !Objects.equals(
                                row.get("content_revision"), row.get("submitted_revision")),
                string(row.get("violation_reason")),
                string(row.get("application_text")),
                string(row.get("review_decision")),
                string(row.get("review_note")),
                time(row.get("requested_at")),
                time(row.get("reviewed_at")));
    }

    private static String time(Object value) {
        if (value == null) return null;
        if (value instanceof Timestamp t) return t.toLocalDateTime().toString();
        return value.toString();
    }

    private static Map<String, Object> auditDetail(Map<String, Object> row) {
        var data = new LinkedHashMap<String, Object>();
        data.put("targetShopId", string(row.get("shop_id")));
        data.put("contentRevision", string(row.get("content_revision")));
        data.put("applicationNo", string(row.get("application_no")));
        data.put("submittedRevision", string(row.get("submitted_revision")));
        data.put("violationReason", row.get("violation_reason"));
        data.put("applicationText", row.get("application_text"));
        return data;
    }

    private void write(
            ProductActor actor,
            ProductPlatformActor platform,
            String action,
            String spuId,
            Object data) {
        if (actor != null) audit.write(actor, action, spuId, data);
        else audit.writePlatform(platform.staffId(), action, spuId, data);
    }

    private static long number(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private static boolean flag(Object value) {
        return Boolean.TRUE.equals(value) || value instanceof Number n && n.intValue() == 1;
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    static void id(String value) {
        try {
            ProductActor.id(value);
        } catch (IllegalArgumentException failure) {
            throw invalid("Canonical positive ID required");
        }
    }

    static void text(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > 1000)
            throw invalid("Nonblank text up to 1000 characters required");
    }

    static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
