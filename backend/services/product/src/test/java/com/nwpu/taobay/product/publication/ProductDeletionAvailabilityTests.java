package com.nwpu.taobay.product.publication;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;
import com.nwpu.taobay.product.common.ProductPlatformAccess;
import com.nwpu.taobay.product.common.ProductPlatformActor;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

class ProductDeletionAvailabilityTests {
    @Test
    void bothRealmsMapDatabaseAndTransactionFailuresToEmpty503AndReauthorizeEveryCall()
            throws Exception {
        var deletion = mock(ProductDeletion.class);
        var access = mock(ProductAccess.class);
        var platform = mock(ProductPlatformAccess.class);
        var actor = new ProductActor("1", "77", "1");
        var platformActor = new ProductPlatformActor("2", "1");
        String path = "/mall4cloud_product/admin/spu";
        when(access.require("Bearer merchant", "product:spu:delete", "DELETE", path))
                .thenReturn(actor);
        when(platform.require("Bearer platform", "product:spu:delete", "DELETE", path))
                .thenReturn(platformActor);
        var http =
                MockMvcBuilders.standaloneSetup(
                                new ProductDeletionController(deletion, access, platform))
                        .build();
        for (RuntimeException failure :
                java.util.List.of(
                        new CannotCreateTransactionException("private database connection"),
                        new TransactionSystemException("private commit information"),
                        new DataAccessResourceFailureException("private SQL information"))) {
            doThrow(failure).when(deletion).delete(actor, "1");
            doThrow(failure).when(deletion).deletePlatform(platformActor, "1");
            http.perform(
                            delete(path)
                                    .queryParam("spuId", "1")
                                    .header("Authorization", "Bearer merchant"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
            http.perform(
                            delete(path)
                                    .queryParam("spuId", "1")
                                    .header("Authorization", "Bearer platform")
                                    .header("X-Actor-Type", "PLATFORM"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
        }
        verify(access, times(3)).require("Bearer merchant", "product:spu:delete", "DELETE", path);
        verify(platform, times(3)).require("Bearer platform", "product:spu:delete", "DELETE", path);
    }
}
