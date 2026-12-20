package com.nwpu.taobay.product.cart;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@RestController
@Profile("product-db")
class MemberShoppingCartController {
    private static final String BASE = "/mall4cloud_product/a/shop_cart";
    private final MemberShoppingCart cart;
    private final ProductMemberAccess access;
    private final ObjectReader reader;

    MemberShoppingCartController(
            MemberShoppingCart cart, ProductMemberAccess access, ObjectMapper json) {
        this.cart = cart;
        this.access = access;
        this.reader =
                json.readerFor(JsonNode.class)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());
    }

    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping(BASE + "/info")
    Object info(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        return cart.info(member);
    }

    @GetMapping(BASE + "/amount_info")
    Object amount(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        return cart.quote(member);
    }

    @GetMapping(BASE + "/prod_count")
    Object count(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        return cart.count(member);
    }

    @GetMapping(BASE + "/expiry_prod_list")
    Object expired(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        return cart.expired(member);
    }

    @PostMapping(BASE + "/change_item")
    Object change(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody String raw,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        var b = parse(raw);
        String action = string(b, "action");
        MemberShoppingCart.Action parsed;
        try {
            parsed = MemberShoppingCart.Action.valueOf(action);
        } catch (IllegalArgumentException e) {
            throw MemberShoppingCart.bad("ADD or SET action required");
        }
        fields(
                b,
                parsed == MemberShoppingCart.Action.ADD
                        ? Set.of("action", "spuId", "skuId", "quantity", "deliveryMethod")
                        : Set.of("action", "cartItemId", "quantity", "deliveryMethod"));
        var quantity = b.path("quantity");
        if (!quantity.isIntegralNumber() || !quantity.canConvertToInt())
            throw MemberShoppingCart.bad("Integer quantity required");
        MemberShoppingCart.Delivery delivery;
        try {
            delivery = MemberShoppingCart.Delivery.valueOf(string(b, "deliveryMethod"));
        } catch (IllegalArgumentException e) {
            throw MemberShoppingCart.bad("EXPRESS, LOCAL or PICKUP delivery method required");
        }
        return cart.change(
                member,
                key,
                new MemberShoppingCart.Change(
                        parsed,
                        parsed == MemberShoppingCart.Action.ADD ? string(b, "spuId") : null,
                        parsed == MemberShoppingCart.Action.ADD ? string(b, "skuId") : null,
                        parsed == MemberShoppingCart.Action.SET ? string(b, "cartItemId") : null,
                        quantity.intValue(),
                        delivery));
    }

    @PostMapping(BASE + "/chek_items")
    Object select(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody String raw,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        var b = parse(raw);
        fields(b, Set.of("cartItemIds", "all", "selected"));
        if (!b.path("selected").isBoolean())
            throw MemberShoppingCart.bad("Boolean selected required");
        boolean all = b.has("all");
        if (all && (!b.path("all").isBoolean() || !b.path("all").booleanValue()))
            throw MemberShoppingCart.bad("all must be true");
        if (all == b.has("cartItemIds")) throw MemberShoppingCart.bad("Choose all or cartItemIds");
        return cart.select(member, all ? null : ids(b), all, b.path("selected").booleanValue());
    }

    @DeleteMapping(BASE + "/delete_item")
    void delete(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody String raw,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        var b = parse(raw);
        fields(b, Set.of("cartItemIds"));
        cart.delete(member, ids(b));
    }

    @DeleteMapping(BASE + "/delete_all")
    void clear(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody(required = false) String body,
            @RequestParam MultiValueMap<String, String> query) {
        String member = access.require(auth);
        query(query);
        if (body != null && !body.isBlank()) throw MemberShoppingCart.bad("No body expected");
        cart.clear(member);
    }

    @ExceptionHandler({
        DataAccessException.class,
        org.springframework.transaction.TransactionException.class
    })
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void unavailable() {}

    private JsonNode parse(String raw) {
        try {
            var b = (JsonNode) reader.readValue(raw);
            if (b == null || !b.isObject()) throw MemberShoppingCart.bad("Cart object required");
            return b;
        } catch (JsonProcessingException e) {
            throw MemberShoppingCart.bad("Valid cart JSON required");
        }
    }

    private static String string(JsonNode b, String key) {
        if (!b.path(key).isTextual()) throw MemberShoppingCart.bad("String " + key + " required");
        return b.path(key).textValue();
    }

    private static List<String> ids(JsonNode b) {
        if (!b.path("cartItemIds").isArray())
            throw MemberShoppingCart.bad("Cart item ID array required");
        var ids = new ArrayList<String>();
        for (var id : b.path("cartItemIds")) {
            if (!id.isTextual()) throw MemberShoppingCart.bad("String cart item ID required");
            ids.add(id.textValue());
        }
        return ids;
    }

    private static void fields(JsonNode b, Set<String> allowed) {
        if (!b.isObject()) throw MemberShoppingCart.bad("Cart object required");
        b.fieldNames()
                .forEachRemaining(
                        k -> {
                            if (!allowed.contains(k))
                                throw MemberShoppingCart.bad("Unknown cart field");
                        });
    }

    private static void query(MultiValueMap<String, String> query) {
        if (!query.isEmpty()) throw MemberShoppingCart.bad("Query parameters are not supported");
    }
}
