package com.nwpu.taobay.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.nwpu.taobay.product.common.ProductIds;
import com.nwpu.taobay.product.common.ProductLeafClient;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ProductPublicationIdsTests {
    private final ProductLeafClient leaf = mock(ProductLeafClient.class);
    private final ProductIds ids = new ProductIds(leaf);

    @Test
    void allocatesSeparatePublicationTagsAndPreservesLargeStringIds() {
        doReturn("9007199254740993").when(leaf).next("product_spu");
        doReturn("9223372036854775807").when(leaf).next("product_sku");
        assertThat(ids.next("spu")).isEqualTo("9007199254740993");
        assertThat(ids.next("sku")).isEqualTo("9223372036854775807");
        verify(leaf).next("product_spu");
        verify(leaf).next("product_sku");
    }

    @Test
    void publicationAllocationsFailClosedWithoutInventingFallbackIds() {
        for (String kind : new String[] {"spu", "sku"}) {
            for (String invalid :
                    new String[] {null, "0", "-1", "1.1", "9223372036854775808", " 42"}) {
                doReturn(invalid).when(leaf).next("product_" + kind);
                unavailable(kind);
            }
            doThrow(new IllegalStateException("offline")).when(leaf).next("product_" + kind);
            unavailable(kind);
        }
    }

    private void unavailable(String kind) {
        assertThatThrownBy(() -> ids.next(kind))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(503));
    }
}
