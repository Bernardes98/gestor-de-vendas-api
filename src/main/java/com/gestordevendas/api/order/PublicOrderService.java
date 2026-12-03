package com.gestordevendas.api.order;

import com.gestordevendas.api.client.Client;
import com.gestordevendas.api.client.ClientRepository;
import com.gestordevendas.api.category.ProductCategory;
import com.gestordevendas.api.category.ProductCategoryRepository;
import com.gestordevendas.api.common.error.ApiException;
import com.gestordevendas.api.pricing.ClientProductPrice;
import com.gestordevendas.api.pricing.ClientProductPriceRepository;
import com.gestordevendas.api.product.*;
import com.gestordevendas.api.promotion.*;
import com.gestordevendas.api.storage.ObjectStorage;
import com.gestordevendas.api.sale.Sale;
import com.gestordevendas.api.sale.SaleRepository;
import com.gestordevendas.api.sale.SaleItem;
import com.gestordevendas.api.sale.SaleItemRepository;
import com.gestordevendas.api.mail.MailProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PublicOrderService {
    @org.springframework.beans.factory.annotation.Autowired private com.gestordevendas.api.push.PushService pushService;
    private final ClientRepository clientRepository;
    private final ProductRepository productRepository;
    private final ProductCategoryRepository categoryRepository;
    private final ProductPhotoRepository photoRepository;
    private final ClientProductPriceRepository priceRepository;
    private final ClientHiddenProductRepository hiddenRepository;
    private final ClientProductPromotionRepository promotionRepository;
    private final CustomerOrderRepository orderRepository;
    private final CustomerOrderItemRepository itemRepository;
    private final SaleItemRepository saleItemRepository;
    @org.springframework.beans.factory.annotation.Autowired private SaleRepository saleRepository;
    @org.springframework.beans.factory.annotation.Autowired private CustomerOrderLockRepository lockRepository;
    private final ObjectStorage objectStorage;
    private final MailProperties mailProperties;

    public PublicOrderService(ClientRepository clientRepository, ProductRepository productRepository,
                              ProductCategoryRepository categoryRepository, ProductPhotoRepository photoRepository, ClientProductPriceRepository priceRepository,
                              ClientHiddenProductRepository hiddenRepository, ClientProductPromotionRepository promotionRepository, CustomerOrderRepository orderRepository,
                              CustomerOrderItemRepository itemRepository, SaleItemRepository saleItemRepository, ObjectStorage objectStorage, MailProperties mailProperties) {
        this.clientRepository = clientRepository; this.productRepository = productRepository; this.categoryRepository = categoryRepository; this.photoRepository = photoRepository;
        this.priceRepository = priceRepository; this.hiddenRepository = hiddenRepository; this.promotionRepository = promotionRepository; this.orderRepository = orderRepository;
        this.itemRepository = itemRepository; this.saleItemRepository = saleItemRepository; this.objectStorage = objectStorage; this.mailProperties = mailProperties;
    }

    @Transactional(readOnly = true)
    public PublicOrderCatalogResponse catalog(String token) {
        Client client = requirePublicClient(token); UUID companyId = client.getCompany().getId();
        Set<UUID> hidden = hiddenRepository.findAllByCompanyIdAndClientId(companyId, client.getId()).stream()
            .map(v -> v.getProduct().getId()).collect(Collectors.toSet());
        Map<UUID, BigDecimal> prices = priceRepository.findAllByCompanyIdAndClientId(companyId, client.getId()).stream()
            .collect(Collectors.toMap(ClientProductPrice::getProductReferenceId, ClientProductPrice::getPrice));
        Map<UUID, ClientProductPromotion> promotions = promotionRepository.findAllByCompany_IdAndClient_Id(companyId, client.getId()).stream()
            .collect(Collectors.toMap(ClientProductPromotion::getProductId, Function.identity()));
        List<PublicOrderCatalogResponse.Group> groups = categoryRepository.findAllByCompanyIdOrderByOrderIndexAscNameAsc(companyId).stream()
            .map(group -> new PublicOrderCatalogResponse.Group(group.getId(), group.getName(), group.getOrderIndex()))
            .toList();
        List<PublicOrderCatalogResponse.Product> products = productRepository.findAllByCompanyIdAndActiveTrueOrderByOrderIndexAscNameAsc(companyId).stream()
            .filter(product -> !hidden.contains(product.getId()))
            .map(product -> {
                ClientProductPromotion promotion = promotions.get(product.getId());
                return new PublicOrderCatalogResponse.Product(product.getId(), product.getName(), product.getBrand(), product.getCode(),
                    prices.getOrDefault(product.getId(), product.getSalePrice()),
                    promotion == null ? null : promotion.getPromotionalPrice(),
                    promotion == null ? null : promotion.getMinimumQuantity(),
                    photoUrls(companyId, product.getId()), product.getCategory() == null ? null : product.getCategory().getId(),
                    product.getOrderIndex(), product.isStockControlled(), product.getCurrentStock(), product.getMinimumStock());
            })
            .toList();
        String logo = client.getCompany().getLogoKey() == null ? null : objectStorage.publicUrl(client.getCompany().getLogoKey());
        return new PublicOrderCatalogResponse(client.getCompany().getName(), logo, client.getCompany().getPrimaryColor(),
            client.getCompany().getSecondaryColor(), client.getName(), groups, products);
    }


    @Transactional(readOnly = true)
    public String sharePage(String token) {
        Client client = requirePublicClient(token);
        String companyName = client.getCompany().getName();
        String appBaseUrl = trimTrailingSlash(mailProperties.appBaseUrl());
        String targetUrl = appBaseUrl + "/pedido/" + token;
        String title = companyName + " • Pedido online";
        String description = "Acesse o site para fazer seu pedido online com " + companyName + ".";
        String logo = client.getCompany().getLogoKey() == null ? null
            : objectStorage.publicUrl(client.getCompany().getLogoKey());
        String imageMeta = logo == null || !logo.startsWith("https://") ? ""
            : "<meta property=\"og:image\" content=\"" + html(logo) + "\">"
            + "<meta name=\"twitter:image\" content=\"" + html(logo) + "\">";
        // Metadados renderizados no servidor para leitores de links (WhatsApp, Facebook etc.).
        // Navegadores comuns seguem para o site; o link visivel continua sendo HTTPS.
        return "<!doctype html><html lang=\"pt-BR\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<title>" + html(title) + "</title>"
            + "<meta property=\"og:type\" content=\"website\">"
            + "<meta property=\"og:title\" content=\"" + html(title) + "\">"
            + "<meta property=\"og:description\" content=\"" + html(description) + "\">"
            + "<meta property=\"og:url\" content=\"" + html(targetUrl) + "\">"
            + imageMeta
            + "<meta name=\"twitter:card\" content=\"summary_large_image\">"
            + "<meta name=\"twitter:title\" content=\"" + html(title) + "\">"
            + "<meta name=\"twitter:description\" content=\"" + html(description) + "\">"
            + "<link rel=\"canonical\" href=\"" + html(targetUrl) + "\">"
            + "<meta http-equiv=\"refresh\" content=\"2;url=" + html(targetUrl) + "\">"
            + "</head><body><p>Abrindo o site de pedidos de " + html(companyName) + "...</p>"
            + "<p><a href=\"" + html(targetUrl) + "\">Acessar pedido online</a></p>"
            + "<script>location.replace(" + jsString(targetUrl) + ");</script></body></html>";
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) return "http://localhost:5173";
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String html(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String jsString(String value) {
        String safe = value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c").replace(">", "\\u003e");
        return "\"" + safe + "\"";
    }

    @Transactional
    public CustomerOrderResponse create(String token, PublicOrderRequest request) {
        Client client = requirePublicClient(token); UUID companyId = client.getCompany().getId();
        if (orderRepository.existsByCompanyIdAndClientIdAndStatus(companyId, client.getId(), CustomerOrderStatus.PENDENTE)) {
            throw new ApiException(HttpStatus.CONFLICT, "PENDING_ORDER_EXISTS",
                "Você já tem um pedido pendente. Edite ou exclua esse pedido para fazer um novo.");
        }
        if (request.items().stream().map(PublicOrderRequest.Item::productId).distinct().count() != request.items().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_PRODUCT", "Produto duplicado no pedido.");
        }
        List<PreparedItem> prepared = request.items().stream().map(item -> prepare(client, item)).toList();
        BigDecimal total = prepared.stream().map(PreparedItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        CustomerOrder order = orderRepository.save(CustomerOrder.create(client.getCompany(), client, request.notes(), total));
        List<CustomerOrderItem> items = java.util.stream.IntStream.range(0, prepared.size()).mapToObj(position -> {
            PreparedItem value = prepared.get(position);
            return CustomerOrderItem.create(client.getCompany(), order, value.product(), value.quantity(),
                value.unitPrice(), value.lineTotal(), position);
        }).toList();
        itemRepository.saveAll(items);
        pushService.order(companyId,"product");
        return response(order, items);
    }

    @Transactional
    public CustomerOrderResponse update(String token, UUID orderId, PublicOrderRequest request) {
        Client client = requirePublicClient(token);
        UUID companyId = client.getCompany().getId();
        CustomerOrder order = orderRepository.findByIdAndCompanyIdAndClientId(orderId, companyId, client.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Pedido não encontrado."));
        if (order.getStatus() != CustomerOrderStatus.PENDENTE) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_EDITABLE", "Este pedido não pode mais ser editado.");
        }
        if (request.items().stream().map(PublicOrderRequest.Item::productId).distinct().count() != request.items().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_PRODUCT", "Produto duplicado no pedido.");
        }
        List<PreparedItem> prepared = request.items().stream().map(item -> prepare(client, item)).toList();
        BigDecimal total = prepared.stream().map(PreparedItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        order.updatePending(request.notes(), total);
        itemRepository.deleteAll(itemRepository.findAllByCompanyIdAndOrder_IdOrderByPositionAsc(companyId, order.getId()));
        itemRepository.flush();
        List<CustomerOrderItem> items = java.util.stream.IntStream.range(0, prepared.size()).mapToObj(position -> {
            PreparedItem value = prepared.get(position);
            return CustomerOrderItem.create(client.getCompany(), order, value.product(), value.quantity(),
                value.unitPrice(), value.lineTotal(), position);
        }).toList();
        itemRepository.saveAll(items);
        return response(orderRepository.save(order), items);
    }

    /** O cliente exclui o próprio pedido enquanto ele ainda está pendente. */
    @Transactional
    public void deletePending(String token, UUID orderId) {
        Client client = requirePublicClient(token);
        UUID companyId = client.getCompany().getId();
        CustomerOrder order = orderRepository.findByIdAndCompanyIdAndClientId(orderId, companyId, client.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Pedido não encontrado."));
        if (order.getStatus() != CustomerOrderStatus.PENDENTE) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_EDITABLE", "Este pedido não pode mais ser excluído.");
        }
        CustomerOrderLock lock = lockRepository.findById(orderId).orElse(null);
        if (lock != null && !lock.expired(java.time.Instant.now(), java.time.Duration.ofMinutes(10))) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_IN_CONVERSION",
                "O vendedor já está finalizando este pedido. Ele não pode mais ser excluído.");
        }
        if (lock != null) lockRepository.delete(lock);
        orderRepository.delete(order);
    }

    @Transactional(readOnly = true)
    public CustomerOrderResponse recent(String token) {
        Client client = requirePublicClient(token);
        return orderRepository.findFirstByCompanyIdAndClientIdAndStatusInOrderByCreatedAtDesc(client.getCompany().getId(), client.getId(),
                List.of(CustomerOrderStatus.PENDENTE, CustomerOrderStatus.CONVERTIDO))
             .map(order -> {
                // A compra aprovada deve refletir os itens efetivamente vendidos,
                // inclusive alterações posteriores feitas na edição da venda.
                if (order.getStatus() == CustomerOrderStatus.CONVERTIDO && order.getSaleId() != null) {
                    List<SaleItem> soldItems = saleItemRepository.findAllByCompanyIdAndSaleIdOrderByPositionAsc(
                        client.getCompany().getId(), order.getSaleId());
                    BigDecimal soldTotal = soldItems.stream().map(SaleItem::getLineTotal)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new CustomerOrderResponse(order.getId(), order.getClient().getId(), order.getClient().getName(),
                        apiStatus(order.getStatus()), order.getViewedAt(), order.getNotes(), soldTotal,
                        order.getSaleId(), order.getCreatedAt(), soldItems.stream()
                            .map(item -> new CustomerOrderItemResponse(item.getId(), item.getProduct().getId(),
                                item.getProductName(), item.getQuantity(), item.getUnitPrice(), item.getLineTotal()))
                            .toList());
                }
                return response(order, itemRepository.findAllByCompanyIdAndOrder_IdOrderByPositionAsc(
                    client.getCompany().getId(), order.getId()));
            })
            .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<PublicPurchaseHistoryResponse> history(String token) {
        Client client = requirePublicClient(token);
        UUID companyId = client.getCompany().getId();
        return saleRepository.findPublicClientHistory(companyId, client.getId()).stream().map(sale ->
            new PublicPurchaseHistoryResponse(sale.getId(), sale.getNumber(), sale.getSoldAt(), sale.getTotal(),
                saleItemRepository.findAllByCompanyIdAndSaleIdOrderByPositionAsc(companyId, sale.getId()).stream()
                    .map(item -> new PublicPurchaseHistoryResponse.Item(item.getProductName(), item.getQuantity(), item.getLineTotal()))
                    .toList())
        ).toList();
    }

    /**
     * Pedido pré-aprovado criado pelo vendedor. Usa o preço informado em cada item quando houver
     * (preço combinado na tela de venda); sem ele, aplica as mesmas regras do link do cliente.
     * Produtos ocultos no link podem ser incluídos, pois quem monta o pedido é o vendedor.
     */
    @Transactional
    public CustomerOrderResponse createPreApproved(Client client, PreApprovedOrderRequest request) {
        if (request.items().stream().map(PreApprovedOrderRequest.Item::productId).distinct().count() != request.items().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_PRODUCT", "Produto duplicado no pedido.");
        }
        List<PreparedItem> prepared = request.items().stream().map(item -> {
            PreparedItem base = prepare(client, item.productId(), item.quantity(), true);
            if (item.unitPrice() == null) return base;
            BigDecimal price = item.unitPrice().setScale(2, RoundingMode.HALF_UP);
            return new PreparedItem(base.product(), base.quantity(), price,
                price.multiply(base.quantity()).setScale(2, RoundingMode.HALF_UP));
        }).toList();
        BigDecimal total = prepared.stream().map(PreparedItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        CustomerOrder order = CustomerOrder.create(client.getCompany(), client, request.notes(), total);
        order.markViewed(java.time.Instant.now());
        CustomerOrder saved = orderRepository.save(order);
        List<CustomerOrderItem> items = java.util.stream.IntStream.range(0, prepared.size()).mapToObj(position -> {
            PreparedItem value = prepared.get(position);
            return CustomerOrderItem.create(client.getCompany(), saved, value.product(), value.quantity(),
                value.unitPrice(), value.lineTotal(), position);
        }).toList();
        itemRepository.saveAll(items);
        return response(saved, items);
    }

    private PreparedItem prepare(Client client, PublicOrderRequest.Item request) {
        return prepare(client, request.productId(), request.quantity(), false);
    }

    private PreparedItem prepare(Client client, UUID productId, BigDecimal quantity, boolean allowHidden) {
        PublicOrderRequest.Item request = new PublicOrderRequest.Item(productId, quantity);
        UUID companyId = client.getCompany().getId();
        Product product = productRepository.findByIdAndCompanyIdAndActiveTrue(request.productId(), companyId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Produto não encontrado."));
        if (!allowHidden && hiddenRepository.existsByCompanyIdAndClientIdAndProductId(companyId, client.getId(), product.getId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Produto não encontrado.");
        }
        if (product.isStockControlled() && product.getCurrentStock().compareTo(request.quantity()) < 0) {
            throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "Produto sem estoque suficiente para a quantidade solicitada.");
        }
        BigDecimal price = priceRepository.findByCompanyIdAndClientIdAndProductId(companyId, client.getId(), product.getId())
            .map(ClientProductPrice::getPrice).orElse(product.getSalePrice()).setScale(2, RoundingMode.HALF_UP);
        Optional<ClientProductPromotion> promotion = promotionRepository.findByCompany_IdAndClient_IdAndProduct_Id(companyId, client.getId(), product.getId());
        if (promotion.isPresent() && request.quantity().compareTo(promotion.get().getMinimumQuantity()) >= 0) {
            price = promotion.get().getPromotionalPrice().setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal total = price.multiply(request.quantity()).setScale(2, RoundingMode.HALF_UP);
        return new PreparedItem(product, request.quantity(), price, total);
    }

    private Client requirePublicClient(String token) {
        if (token == null || token.isBlank()) throw invalidLink();
        UUID orderToken;
        try { orderToken = UUID.fromString(token); } catch (IllegalArgumentException ex) { throw invalidLink(); }
        Client client = clientRepository.findByOrderTokenAndActiveTrue(orderToken).orElseThrow(this::invalidLink);
        if (!client.getCompany().isActive()) throw invalidLink();
        return client;
    }

    private ApiException invalidLink() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_LINK_NOT_FOUND", "Este link de pedido não é válido ou não está mais disponível.");
    }

    private List<String> photoUrls(UUID companyId, UUID productId) {
        return photoRepository.findAllByCompanyIdAndProductIdOrderByOrderIndexAsc(companyId, productId).stream()
            .map(photo -> photo.getUrl()).toList();
    }

    static CustomerOrderResponse response(CustomerOrder order, List<CustomerOrderItem> items) {
        return new CustomerOrderResponse(order.getId(), order.getClient().getId(), order.getClient().getName(), apiStatus(order.getStatus()),
            order.getViewedAt(), order.getNotes(), order.getTotal(), order.getSaleId(), order.getCreatedAt(),
            items.stream().map(item -> new CustomerOrderItemResponse(item.getId(), item.getProduct().getId(), item.getProductName(),
                item.getQuantity(), item.getUnitPrice(), item.getLineTotal())).toList());
    }

    static String apiStatus(CustomerOrderStatus status) {
        return switch (status) { case PENDENTE -> "PENDING"; case CONVERTIDO -> "CONVERTED"; case RECUSADO -> "REJECTED"; };
    }

    private record PreparedItem(Product product, BigDecimal quantity, BigDecimal unitPrice, BigDecimal lineTotal) {}
}
