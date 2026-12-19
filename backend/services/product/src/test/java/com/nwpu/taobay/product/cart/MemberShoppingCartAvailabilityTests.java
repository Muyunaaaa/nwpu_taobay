package com.nwpu.taobay.product.cart;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nwpu.taobay.product.membersecurity.ProductMemberAccess;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;

class MemberShoppingCartAvailabilityTests {
    @Test
    void databaseAndTransactionFailuresReturn503WithoutSensitiveDetails() throws Exception {
        var cart = mock(MemberShoppingCart.class);
        var access = mock(ProductMemberAccess.class);
        when(access.require("Bearer member")).thenReturn("1");
        var http =
                MockMvcBuilders.standaloneSetup(
                                new MemberShoppingCartController(cart, access, new ObjectMapper()))
                        .build();
        for (RuntimeException failure :
                java.util.List.of(
                        new CannotCreateTransactionException(
                                "private database connection information"),
                        new org.springframework.transaction.TransactionSystemException(
                                "private commit information"),
                        new DataAccessResourceFailureException(
                                "private SQL connection information"))) {
            doThrow(failure).when(cart).info("1");
            http.perform(
                            get("/mall4cloud_product/a/shop_cart/info")
                                    .header("Authorization", "Bearer member"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
        }
        verify(access, times(3)).require("Bearer member");
    }
}
