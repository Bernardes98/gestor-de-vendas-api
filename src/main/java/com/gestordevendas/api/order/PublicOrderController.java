package com.gestordevendas.api.order;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/api/public/orders/{token}")
public class PublicOrderController {
    private final PublicOrderService service;
    public PublicOrderController(PublicOrderService service) { this.service = service; }

    @GetMapping("/catalog") public PublicOrderCatalogResponse catalog(@PathVariable String token) { return service.catalog(token); }
    @GetMapping(value = "/share", produces = MediaType.TEXT_HTML_VALUE) public String share(@PathVariable String token) { return service.sharePage(token); }
    @GetMapping("/recent") public ResponseEntity<CustomerOrderResponse> recent(@PathVariable String token) {
        CustomerOrderResponse response = service.recent(token); return response == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(response);
    }
    @GetMapping("/history") public java.util.List<PublicPurchaseHistoryResponse> history(@PathVariable String token) { return service.history(token); }
    @PostMapping public ResponseEntity<CustomerOrderResponse> create(@PathVariable String token, @Valid @RequestBody PublicOrderRequest request) {
        CustomerOrderResponse response = service.create(token, request);
        return ResponseEntity.created(URI.create("/api/orders/" + response.id())).body(response);
    }
    @DeleteMapping("/{orderId}") public org.springframework.http.ResponseEntity<Void> delete(@PathVariable String token, @PathVariable java.util.UUID orderId) {
        service.deletePending(token, orderId);
        return org.springframework.http.ResponseEntity.noContent().build();
    }
    @PutMapping("/{orderId}") public CustomerOrderResponse update(@PathVariable String token, @PathVariable java.util.UUID orderId,
                                                                  @Valid @RequestBody PublicOrderRequest request) {
        return service.update(token, orderId, request);
    }
}
