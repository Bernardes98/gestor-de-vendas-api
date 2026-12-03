package com.gestordevendas.api.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Pedido criado pelo vendedor na tela de venda; entra na fila de pedidos pendentes. */
public record PreApprovedOrderRequest(
    @NotNull UUID clientId,
    @Size(max = 1000) String notes,
    @NotEmpty List<@Valid Item> items
) {
    public record Item(
        @NotNull UUID productId,
        @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
        @DecimalMin("0.00") @Digits(integer = 12, fraction = 2) BigDecimal unitPrice
    ) {}
}
