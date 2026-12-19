package com.nwpu.taobay.product.publication;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.ProductAccess;
import com.nwpu.taobay.product.common.ProductActor;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

class ProductQuickEditAvailabilityTests {
    @Test
    void databaseAndTransactionFailuresReturn503WithoutLeakingDetails() throws Exception {
        var edit = mock(ProductQuickEdit.class);
        var access = mock(ProductAccess.class);
        var actor = new ProductActor("1", "77", "1");
        String path = "/mall4cloud_product/m/spu/update_spu_data";
        when(access.require("Bearer merchant", "product:spu:update_data", "PUT", path))
                .thenReturn(actor);
        var http =
                MockMvcBuilders.standaloneSetup(
                                new ProductQuickEditController(edit, access, new ObjectMapper()))
                        .build();
        for (RuntimeException failure :
                java.util.List.of(
                        new CannotCreateTransactionException(
                                "private database connection information"),
                        new TransactionSystemException("private commit information"),
                        new DataAccessResourceFailureException(
                                "private SQL connection information"))) {
            doThrow(failure).when(edit).update(eq(actor), eq("1"), any());
            http.perform(
                            put(path)
                                    .header("Authorization", "Bearer merchant")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"spuId\":\"1\",\"name\":\"Edited\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
        }
        verify(access, times(3)).require("Bearer merchant", "product:spu:update_data", "PUT", path);
    }
}
