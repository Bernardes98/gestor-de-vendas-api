package com.gestordevendas.api.transaction;

import com.fasterxml.jackson.databind.JsonNode;
import com.gestordevendas.api.client.Client;
import com.gestordevendas.api.pricing.ClientProductPrice;
import com.gestordevendas.api.pricing.ClientProductPriceRepository;
import com.gestordevendas.api.product.Product;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PublicOrderIntegrationTest extends BusinessIntegrationTestSupport {

    @Autowired ClientProductPriceRepository priceRepository;
    @Autowired JdbcTemplate jdbcTemplate;

    @Test
    void publicCatalogUsesClientPriceAndHiddenProductsAndRegenerationInvalidatesOldToken() throws Exception {
        Client client = createClient("Cliente Pedido");
        Product visible = createProduct("Produto Público", new BigDecimal("10.00"), new BigDecimal("20.00"), false);
        Product hidden = createProduct("Produto Oculto", new BigDecimal("4.00"), new BigDecimal("8.00"), false);
        priceRepository.save(ClientProductPrice.create(company, client, visible, new BigDecimal("17.50")));

        mvc.perform(put("/api/clients/{id}/hidden-products", client.getId())
                .header("Authorization", bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productIds\":[\"" + hidden.getId() + "\"]}"))
            .andExpect(status().isNoContent());

        String oldToken = client.getOrderToken();
        mvc.perform(get("/api/public/orders/{token}/catalog", oldToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.clientName").value("Cliente Pedido"))
            .andExpect(jsonPath("$.products.length()").value(1))
            .andExpect(jsonPath("$.products[0].id").value(visible.getId().toString()))
            .andExpect(jsonPath("$.products[0].price").value(17.50));

        String body = mvc.perform(post("/api/clients/{id}/order-link/regenerate", client.getId())
                .header("Authorization", bearer(adminToken)))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        String newToken = json(body).get("token").asText();

        mvc.perform(get("/api/public/orders/{token}/catalog", oldToken))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/public/orders/{token}/catalog", newToken))
            .andExpect(status().isOk());
    }

    @Test
    void publicOrderIsServerPricedAndSellerCanRunWorkflowWithoutCrossTenantAccess() throws Exception {
        Client client = createClient("Cliente Fluxo");
        Product product = createProduct("Produto Fluxo", new BigDecimal("20.00"), new BigDecimal("30.00"), false);
        priceRepository.save(ClientProductPrice.create(company, client, product, new BigDecimal("27.00")));

        String createBody = mvc.perform(post("/api/public/orders/{token}", client.getOrderToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":\"Entregar cedo\",\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":2}]}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.total").value(54.00))
            .andExpect(jsonPath("$.items[0].unitPrice").value(27.00))
            .andReturn().getResponse().getContentAsString();
        String orderId = json(createBody).get("id").asText();

        mvc.perform(get("/api/orders").header("Authorization", bearer(sellerToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(orderId))
            .andExpect(jsonPath("$[0].status").value("PENDING"));

        mvc.perform(post("/api/orders/{id}/viewed", orderId).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.viewedAt").isNotEmpty());

        mvc.perform(post("/api/orders/{id}/conversion/claim", orderId).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.claimed").value(true));
        mvc.perform(post("/api/orders/{id}/conversion/claim", orderId).header("Authorization", bearer(adminToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.claimed").value(false));
        mvc.perform(post("/api/orders/{id}/conversion/release", orderId).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isNoContent());

        String saleBody = mvc.perform(post("/api/sales")
                .header("Authorization", bearer(sellerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"paymentType\":\"AVISTA\",\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":2,\"unitPrice\":27.00}]}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String saleId = json(saleBody).get("id").asText();

        mvc.perform(post("/api/orders/{id}/converted", orderId)
                .header("Authorization", bearer(sellerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"saleId\":\"" + saleId + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CONVERTED"))
            .andExpect(jsonPath("$.saleId").value(saleId));

        mvc.perform(get("/api/orders/{id}", orderId).header("Authorization", bearer(otherOwnerToken)))
            .andExpect(status().isNotFound());

        mvc.perform(get("/api/public/orders/{token}/recent", client.getOrderToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CONVERTED"))
            .andExpect(jsonPath("$.total").value(54.00));
    }


    @Test
    void itemOrderSurvivesPublicEditSaleAndReceiptReloads() throws Exception {
        Client client = createClient("Cliente Ordem");
        Product first = createProduct("A", BigDecimal.ONE, BigDecimal.TEN, false);
        Product second = createProduct("B", BigDecimal.ONE, BigDecimal.TEN, false);
        Product third = createProduct("C", BigDecimal.ONE, BigDecimal.TEN, false);
        String orderBody = mvc.perform(post("/api/public/orders/{token}", client.getOrderToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + third.getId() + "\",\"quantity\":1},"
                    + "{\"productId\":\"" + first.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String orderId = json(orderBody).get("id").asText();

        mvc.perform(put("/api/public/orders/{token}/{id}", client.getOrderToken(), orderId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + second.getId() + "\",\"quantity\":1},"
                    + "{\"productId\":\"" + third.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/orders/{id}", orderId).header("Authorization", bearer(sellerToken)))
            .andExpect(jsonPath("$.items[0].productId").value(second.getId().toString()))
            .andExpect(jsonPath("$.items[1].productId").value(third.getId().toString()));
        mvc.perform(get("/api/public/orders/{token}/recent", client.getOrderToken()))
            .andExpect(jsonPath("$.items[0].productId").value(second.getId().toString()));

        String saleBody = mvc.perform(post("/api/sales")
                .header("Authorization", bearer(sellerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"paymentType\":\"AVISTA\",\"items\":["
                    + "{\"productId\":\"" + second.getId() + "\",\"quantity\":1},"
                    + "{\"productId\":\"" + third.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String saleId = json(saleBody).get("id").asText();
        mvc.perform(get("/api/sales/{id}", saleId).header("Authorization", bearer(sellerToken)))
            .andExpect(jsonPath("$.items[0].productId").value(second.getId().toString()))
            .andExpect(jsonPath("$.items[1].productId").value(third.getId().toString()));
        mvc.perform(get("/api/sales/{id}/receipt", saleId).header("Authorization", bearer(sellerToken)))
            .andExpect(jsonPath("$.items[0].productName").value("B"))
            .andExpect(jsonPath("$.items[1].productName").value("C"));
        mvc.perform(put("/api/sales/{id}", saleId)
                .header("Authorization", bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"paymentType\":\"AVISTA\",\"items\":["
                    + "{\"productId\":\"" + third.getId() + "\",\"quantity\":1},"
                    + "{\"productId\":\"" + second.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/sales/{id}/receipt", saleId).header("Authorization", bearer(sellerToken)))
            .andExpect(jsonPath("$.items[0].productName").value("C"))
            .andExpect(jsonPath("$.items[1].productName").value("B"));
    }

    @Test
    void orderListKeepsHistoricalMissingSaleIdWithoutFailing() throws Exception {
        Client client = createClient("Cliente Histórico");
        Product product = createProduct("Produto Histórico", BigDecimal.ONE, BigDecimal.TEN, false);

        String createBody = mvc.perform(post("/api/public/orders/{token}", client.getOrderToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();

        String orderId = json(createBody).get("id").asText();
        String missingSaleId = java.util.UUID.randomUUID().toString();

        jdbcTemplate.update(
            "update public.pedidos_cliente set status = 'CONVERTIDO', venda_id = ?::uuid where id = ?::uuid",
            missingSaleId, orderId
        );

        mvc.perform(get("/api/orders").header("Authorization", bearer(sellerToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(orderId))
            .andExpect(jsonPath("$[0].saleId").value(missingSaleId));
    }

    @Test
    void rejectedOrderCanOnlyBeDeletedByAdminOrOwner() throws Exception {
        Client client = createClient("Cliente Recusa");
        Product product = createProduct("Produto Recusa", BigDecimal.ONE, BigDecimal.TEN, false);
        String body = mvc.perform(post("/api/public/orders/{token}", client.getOrderToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String id = json(body).get("id").asText();

        mvc.perform(post("/api/orders/{id}/reject", id).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"));

        mvc.perform(delete("/api/orders/{id}", id).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isForbidden());
        mvc.perform(delete("/api/orders/{id}", id).header("Authorization", bearer(adminToken)))
            .andExpect(status().isNoContent());
    }

    @Test
    void sellerPreApprovedOrderKeepsAgreedPriceAndEntersPendingQueue() throws Exception {
        Client client = createClient("Cliente Pré-aprovado");
        Product agreed = createProduct("Produto Combinado", new BigDecimal("100.00"), new BigDecimal("156.00"), false);
        Product standard = createProduct("Produto Tabela", new BigDecimal("10.00"), new BigDecimal("20.00"), false);
        priceRepository.save(ClientProductPrice.create(company, client, standard, new BigDecimal("18.00")));

        mvc.perform(put("/api/clients/{id}/hidden-products", client.getId())
                .header("Authorization", bearer(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productIds\":[\"" + agreed.getId() + "\"]}"))
            .andExpect(status().isNoContent());

        String body = mvc.perform(post("/api/orders")
                .header("Authorization", bearer(sellerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"notes\":\"Pedido pré-aprovado\",\"items\":["
                    + "{\"productId\":\"" + agreed.getId() + "\",\"quantity\":6,\"unitPrice\":160.00},"
                    + "{\"productId\":\"" + standard.getId() + "\",\"quantity\":2}]}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.viewedAt").isNotEmpty())
            .andExpect(jsonPath("$.items[0].unitPrice").value(160.00))
            .andExpect(jsonPath("$.items[1].unitPrice").value(18.00))
            .andExpect(jsonPath("$.total").value(996.00))
            .andReturn().getResponse().getContentAsString();
        String orderId = json(body).get("id").asText();

        mvc.perform(get("/api/orders").header("Authorization", bearer(adminToken)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(orderId))
            .andExpect(jsonPath("$[0].total").value(996.00));

        mvc.perform(post("/api/orders")
                .header("Authorization", bearer(otherOwnerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"items\":[{\"productId\":\"" + standard.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isNotFound());

        mvc.perform(post("/api/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client.getId() + "\",\"items\":[{\"productId\":\"" + standard.getId() + "\",\"quantity\":1}]}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void clientWithPendingOrderMustEditOrDeleteItBeforeOrderingAgain() throws Exception {
        Client client = createClient("Cliente Pendente");
        Product product = createProduct("Produto Pendente", new BigDecimal("5.00"), new BigDecimal("12.00"), false);
        String token = client.getOrderToken();
        String itemJson = "{\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":1}]}";

        String firstBody = mvc.perform(post("/api/public/orders/{token}", token)
                .contentType(MediaType.APPLICATION_JSON).content(itemJson))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String firstId = json(firstBody).get("id").asText();

        mvc.perform(post("/api/public/orders/{token}", token)
                .contentType(MediaType.APPLICATION_JSON).content(itemJson))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PENDING_ORDER_EXISTS"));

        mvc.perform(put("/api/public/orders/{token}/{id}", token, firstId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":\"" + product.getId() + "\",\"quantity\":3}]}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(36.00));

        mvc.perform(post("/api/orders/{id}/conversion/claim", firstId).header("Authorization", bearer(sellerToken)))
            .andExpect(jsonPath("$.claimed").value(true));
        mvc.perform(delete("/api/public/orders/{token}/{id}", token, firstId))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ORDER_IN_CONVERSION"));
        mvc.perform(post("/api/orders/{id}/conversion/release", firstId).header("Authorization", bearer(sellerToken)))
            .andExpect(status().isNoContent());

        Client other = createClient("Outro Cliente");
        mvc.perform(delete("/api/public/orders/{token}/{id}", other.getOrderToken(), firstId))
            .andExpect(status().isNotFound());

        mvc.perform(delete("/api/public/orders/{token}/{id}", token, firstId))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/orders/{id}", firstId).header("Authorization", bearer(adminToken)))
            .andExpect(status().isNotFound());

        mvc.perform(post("/api/public/orders/{token}", token)
                .contentType(MediaType.APPLICATION_JSON).content(itemJson))
            .andExpect(status().isCreated());
    }
}
