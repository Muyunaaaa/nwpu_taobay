package com.nwpu.taobay.product.publication;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.common.*;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

class ProductLifecycleAvailabilityTests {
    @Test
    void readsAndAllMutationsMapDatabaseAndTransactionFailuresTo503WithoutLeakingDetails()
            throws Exception {
        var lifecycle = mock(ProductLifecycle.class);
        var access = mock(ProductAccess.class);
        var platform = mock(ProductPlatformAccess.class);
        var actor = new ProductActor("1", "77", "1");
        var platformActor = new ProductPlatformActor("2", "1");
        String status = "/mall4cloud_product/m/spu/prod_status",
                apply = "/mall4cloud_product/m/spu/relisting_application",
                review = "/mall4cloud_product/platform/spu/relisting_review";
        when(access.require(eq("Bearer merchant"), anyString(), anyString(), anyString()))
                .thenReturn(actor);
        when(platform.require(eq("Bearer platform"), anyString(), anyString(), anyString()))
                .thenReturn(platformActor);
        var http =
                MockMvcBuilders.standaloneSetup(
                                new ProductLifecycleController(
                                        lifecycle, access, platform, new ObjectMapper()))
                        .build();
        for (RuntimeException failure :
                java.util.List.of(
                        new CannotCreateTransactionException("private connection information"),
                        new TransactionSystemException("private transaction information"),
                        new DataAccessResourceFailureException("private SQL information"))) {
            doThrow(failure).when(lifecycle).get(actor, "1");
            doThrow(failure).when(lifecycle).getPlatform(platformActor, "1");
            doThrow(failure).when(lifecycle).status(actor, "1", "UNPUBLISHED", null);
            doThrow(failure)
                    .when(lifecycle)
                    .statusPlatform(platformActor, "1", "UNPUBLISHED", null);
            doThrow(failure).when(lifecycle).apply(actor, "1", "1", "Review");
            doThrow(failure).when(lifecycle).review(platformActor, "1", "1", "APPROVE", null);
            for (var request :
                    java.util.List.of(
                            get(status)
                                    .queryParam("spuId", "1")
                                    .header("Authorization", "Bearer merchant"),
                            get(status)
                                    .queryParam("spuId", "1")
                                    .header("Authorization", "Bearer platform")
                                    .header("X-Actor-Type", "PLATFORM"),
                            put(status)
                                    .header("Authorization", "Bearer merchant")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"spuId\":\"1\",\"status\":\"UNPUBLISHED\"}"),
                            put(status)
                                    .header("Authorization", "Bearer platform")
                                    .header("X-Actor-Type", "PLATFORM")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"spuId\":\"1\",\"status\":\"UNPUBLISHED\"}"),
                            post(apply)
                                    .header("Authorization", "Bearer merchant")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"spuId\":\"1\",\"contentRevision\":\"1\",\"applicationText\":\"Review\"}"),
                            put(review)
                                    .header("Authorization", "Bearer platform")
                                    .header("X-Actor-Type", "PLATFORM")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"spuId\":\"1\",\"applicationNo\":\"1\",\"decision\":\"APPROVE\"}"))) {
                http.perform(request)
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(content().string(""));
            }
        }
        verify(access, times(3))
                .require("Bearer merchant", "product:spu:status:read", "GET", status);
        verify(platform, times(3))
                .require("Bearer platform", "product:spu:status:read", "GET", status);
        verify(access, times(3)).require("Bearer merchant", "product:spu:status", "PUT", status);
        verify(platform, times(3)).require("Bearer platform", "product:spu:status", "PUT", status);
        verify(access, times(3))
                .require("Bearer merchant", "product:spu:relisting:apply", "POST", apply);
        verify(platform, times(3))
                .require("Bearer platform", "product:spu:relisting:review", "PUT", review);
    }
}
