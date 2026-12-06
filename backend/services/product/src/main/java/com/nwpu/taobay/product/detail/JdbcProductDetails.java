package com.nwpu.taobay.product.detail;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("product-db")
class JdbcProductDetails implements ProductDetails {
    private static final TypeReference<List<String>> IMAGE_URLS = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> SPECIFICATIONS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    JdbcProductDetails(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<Detail> findPublished(long spuId) {
        return jdbc.sql("""
                SELECT p.spu_id, p.name, p.description, p.main_image, p.detail_images, p.thumbnails,
                       s.sku_id, s.specs, s.price, s.available_stock
                FROM product_spu p
                LEFT JOIN product_sku s ON s.spu_id = p.spu_id
                WHERE p.spu_id = :spuId AND p.published = TRUE
                ORDER BY s.sku_id
                """).param("spuId", spuId).query(this::readDetail);
    }

    private Optional<Detail> readDetail(ResultSet rows) throws SQLException {
        if (!rows.next()) {
            return Optional.empty();
        }
        String spuId = rows.getString("spu_id");
        String name = rows.getString("name");
        String description = rows.getString("description");
        var images = new Images(rows.getString("main_image"), readJson(rows, "detail_images", IMAGE_URLS),
                readJson(rows, "thumbnails", IMAGE_URLS));
        var skus = new ArrayList<Sku>();
        do {
            String skuId = rows.getString("sku_id");
            if (skuId != null) {
                skus.add(new Sku(skuId, readJson(rows, "specs", SPECIFICATIONS),
                        rows.getBigDecimal("price"), rows.getInt("available_stock")));
            }
        } while (rows.next());
        return Optional.of(new Detail(spuId, name, description, images, skus));
    }

    private <T> T readJson(ResultSet rows, String column, TypeReference<T> type) throws SQLException {
        try {
            return json.readValue(rows.getString(column), type);
        } catch (IOException exception) {
            throw new SQLException("Invalid product JSON in " + column, exception);
        }
    }
}
