package com.bookstore.service;

import com.bookstore.dto.*;
import com.bookstore.exception.InsufficientStockException;
import com.bookstore.exception.InvalidOrderStatusException;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.model.*;
import com.bookstore.repository.*;
import com.stripe.exception.StripeException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderService {

    private static final int EXPIRED_ORDER_BATCH_SIZE = 50;

    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final BookRepository bookRepository;
    private final MessageSource messageSource;
    private final PaymentService paymentService;
    private final EmailService emailService;
    private final CouponService couponService;
    private final BulkDiscountService bulkDiscountService;
    private final GiftCardService giftCardService;

    @Value("${app.checkout.delivery-fee:4.00}")
    private BigDecimal checkoutDeliveryFee;

    @Value("${app.checkout.reservation-minutes:30}")
    private long reservationMinutes;

    @Value("${orders.page-size}")
    private int ordersPageSize;

    public OrderPageDTO getAllOrders(int page, Integer requestedSize, String idPrefix) {
        PageRequest pageable = createOrdersPageRequest(page, requestedSize);
        String normalizedPrefix = idPrefix == null ? null : idPrefix.trim();
        Page<Long> orderIdPage = normalizedPrefix == null || normalizedPrefix.isEmpty()
                ? orderRepository.findAllOrderIds(pageable)
                : orderRepository.findOrderIdsByIdPrefix(normalizedPrefix, pageable);
        return toOrderPage(orderIdPage);
    }

    public OrderDTO getOrderById(Long id) {
        Locale locale = LocaleContextHolder.getLocale();
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("order.notfound.id", new Object[]{id}, locale)));
        return convertToDTO(order);
    }

    public OrderPageDTO getOrdersByUserId(Long userId, int page, Integer requestedSize) {
        Locale locale = LocaleContextHolder.getLocale();
        // Validate user exists first
        userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("user.notfound.id", new Object[]{userId}, locale)));

        return toOrderPage(orderRepository.findOrderIdsByUserId(
                userId, createOrdersPageRequest(page, requestedSize)));
    }

    private PageRequest createOrdersPageRequest(int page, Integer requestedSize) {
        if (page < 1) {
            throw new IllegalArgumentException("Page number must be at least 1");
        }
        int size = requestedSize == null ? ordersPageSize : requestedSize;
        if (size < 1 || size > ordersPageSize) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and the configured maximum of " + ordersPageSize + " orders");
        }
        return PageRequest.of(page - 1, size);
    }

    private OrderPageDTO toOrderPage(Page<Long> orderIdPage) {
        List<Long> orderIds = orderIdPage.getContent();
        if (orderIds.isEmpty()) {
            return new OrderPageDTO(List.of(), orderIdPage.getNumber() + 1, orderIdPage.getSize(),
                    orderIdPage.getTotalElements(), orderIdPage.getTotalPages());
        }
        Map<Long, Order> ordersById = new HashMap<>();
        orderRepository.findOrderDetailsByIdIn(orderIds)
                .forEach(order -> ordersById.put(order.getId(), order));
        List<OrderDTO> content = orderIds.stream()
                .map(ordersById::get)
                .filter(Objects::nonNull)
                .map(this::convertToDTO)
                .toList();
        return new OrderPageDTO(content, orderIdPage.getNumber() + 1, orderIdPage.getSize(),
                orderIdPage.getTotalElements(), orderIdPage.getTotalPages());
    }

    @Transactional
    public OrderDTO createOrder(CreateOrderRequest request) {
        Locale locale = LocaleContextHolder.getLocale();
        // Validate user exists
        User user = userRepository.findByIdForUpdate(request.getUserId())
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("user.notfound.id", new Object[]{request.getUserId()}, locale)));

        // Validate that we have items to order
        List<CreateOrderItemRequest> itemRequests = request.getOrderItems();
        if (itemRequests == null || itemRequests.isEmpty()) {
            throw new IllegalArgumentException(messageSource.getMessage("order.items.required", null, locale));
        }

        // Check if user already has a PENDING or CONFIRMED (unpaid) order
        List<Order> existingPendingOrders = orderRepository.findByUserIdAndStatus(request.getUserId(), OrderStatus.PENDING);
        List<Order> existingConfirmedOrders = orderRepository.findByUserIdAndStatus(request.getUserId(), OrderStatus.CONFIRMED);
        
        Order existingOrder = null;
        if (!existingPendingOrders.isEmpty()) {
            existingOrder = existingPendingOrders.get(0);
            log.info("Found existing PENDING order {} for user {}, will update it", existingOrder.getId(), request.getUserId());
        } else if (!existingConfirmedOrders.isEmpty()) {
            existingOrder = existingConfirmedOrders.get(0);
            log.info("Found existing CONFIRMED order {} for user {}, will update it", existingOrder.getId(), request.getUserId());
        }

        LocalDateTime now = LocalDateTime.now();
        if (existingOrder != null && isReservationExpired(existingOrder, now)) {
            restoreStock(existingOrder);
            releaseCouponReservation(existingOrder);
            giftCardService.releaseOrderReservation(existingOrder);
            existingOrder.setStatus(OrderStatus.CANCELLED);
            orderRepository.save(existingOrder);
            existingOrder = null;
        }
        
        // If an existing order was found, update it instead of creating a new one
        if (existingOrder != null) {
            if (isLegacyCheckoutSessionActive(existingOrder, now)) {
                throw new IllegalStateException(
                        "A legacy payment session may still be active for this order. Wait for it to expire before starting another checkout.");
            }
            if (existingOrder.getCheckoutSessionId() != null) {
                if (matchesOrderRequest(existingOrder, request, itemRequests)) {
                    return convertToDTO(existingOrder);
                }
                throw new IllegalStateException(
                        "A payment session is already active for this order. Complete or wait for it to expire before changing the order.");
            }
            return updateExistingOrder(existingOrder, request, itemRequests);
        }

        // No existing order found - create a new one
        log.info("No existing order found for user {}, creating new order", request.getUserId());

        // Create the order
        Order order = new Order();
        order.setUser(user);
        order.setShippingAddress(request.getShippingAddress());
        order.setBillingAddress(request.getBillingAddress());
        order.setOrderNotes(request.getOrderNotes());
        order.setStatus(OrderStatus.PENDING);
        order.setReservationExpiresAt(LocalDateTime.now().plusMinutes(reservationMinutes));

        // Process order items and validate stock
        List<OrderItem> orderItems = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;

        for (CreateOrderItemRequest itemRequest : itemsInLockOrder(itemRequests)) {
            // Find the book by title and author
            Book book = findBookByTitleAndAuthorForUpdate(itemRequest.getTitle(), itemRequest.getAuthor());

            // Check stock availability
            if (book.getStockQuantity() < itemRequest.getQuantity()) {
                String message = messageSource.getMessage("order.stock.insufficient", 
                    new Object[]{book.getTitle(), book.getStockQuantity(), itemRequest.getQuantity()}, locale);
                throw new InsufficientStockException(message);
            }

            // Deduct stock immediately when order is created
            book.setStockQuantity(book.getStockQuantity() - itemRequest.getQuantity());
            bookRepository.save(book);

            // Create order item
            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(order);
            orderItem.setBook(book);
            orderItem.setQuantity(itemRequest.getQuantity());
            orderItem.setPrice(book.getPrice()); // Use current book price

            orderItems.add(orderItem);
            totalAmount = totalAmount.add(book.getPrice().multiply(BigDecimal.valueOf(itemRequest.getQuantity())));
        }

        order.setOrderItems(orderItems);
        order.setTotalAmount(totalAmount.add(getCheckoutDeliveryFee()));

        // Apply bulk discount based on total quantity
        bulkDiscountService.applyBulkDiscountToOrder(order);
        log.info("Applied bulk discount to order. Bulk discount: ${}", order.getBulkDiscountAmount());

        // Apply coupon if provided
        if (request.getCouponCode() != null && !request.getCouponCode().isEmpty()) {
            // Validate and apply coupon before saving
            couponService.validateCoupon(request.getCouponCode(), user.getId());
            
            // Save order first to get an ID
            Order savedOrder = orderRepository.save(order);
            
            // Apply the coupon
            couponService.applyCoupon(savedOrder, request.getCouponCode());
            if (hasGiftCardCode(request.getGiftCardCode())) {
                giftCardService.reserveForOrder(savedOrder, request.getGiftCardCode());
                orderRepository.save(savedOrder);
            }
            return convertToDTO(savedOrder);
        }

        // Save the order without coupon
        Order savedOrder = orderRepository.save(order);
        if (hasGiftCardCode(request.getGiftCardCode())) {
            giftCardService.reserveForOrder(savedOrder, request.getGiftCardCode());
            orderRepository.save(savedOrder);
        }

        return convertToDTO(savedOrder);
    }

    @Transactional
    private OrderDTO updateExistingOrder(Order existingOrder, CreateOrderRequest request, List<CreateOrderItemRequest> itemRequests) {
        Locale locale = LocaleContextHolder.getLocale();
        
        // Restore stock from existing order items before updating
        restoreStock(existingOrder);
        giftCardService.releaseOrderReservation(existingOrder);
        
        // Revert previously applied coupon if any (only if it was used in THIS order)
        if (existingOrder.getAppliedCoupon() != null) {
            Coupon previousCoupon = existingOrder.getAppliedCoupon();
            // Only revert if this coupon was used in this specific order
            if (previousCoupon.getUsedInOrder() != null && 
                previousCoupon.getUsedInOrder().getId().equals(existingOrder.getId())) {
                previousCoupon.setUsed(false);
                previousCoupon.setUsedAt(null);
                previousCoupon.setUsedInOrder(null);
                couponService.saveCoupon(previousCoupon);
                log.info("Reverted previously applied coupon {} for order update", previousCoupon.getCode());
            }
            // Clear coupon from this order regardless
            existingOrder.setAppliedCoupon(null);
            existingOrder.setDiscountAmount(BigDecimal.ZERO);
        }
        
        // Update order addresses and notes
        existingOrder.setShippingAddress(request.getShippingAddress());
        existingOrder.setBillingAddress(request.getBillingAddress());
        existingOrder.setOrderNotes(request.getOrderNotes());
        
        // Reset order to PENDING if it was CONFIRMED (user went back to edit)
        if (existingOrder.getStatus() == OrderStatus.CONFIRMED) {
            existingOrder.setStatus(OrderStatus.PENDING);
            log.info("Reset order {} status from CONFIRMED to PENDING for update", existingOrder.getId());
        }
        
        // Clear existing order items
        existingOrder.getOrderItems().clear();
        
        // Process new order items and validate stock
        List<OrderItem> newOrderItems = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        
        for (CreateOrderItemRequest itemRequest : itemsInLockOrder(itemRequests)) {
            // Find the book by title and author
            Book book = findBookByTitleAndAuthorForUpdate(itemRequest.getTitle(), itemRequest.getAuthor());
            
            // Check stock availability
            if (book.getStockQuantity() < itemRequest.getQuantity()) {
                String message = messageSource.getMessage("order.stock.insufficient", 
                    new Object[]{book.getTitle(), book.getStockQuantity(), itemRequest.getQuantity()}, locale);
                throw new InsufficientStockException(message);
            }
            
            // Deduct stock for new order items
            book.setStockQuantity(book.getStockQuantity() - itemRequest.getQuantity());
            bookRepository.save(book);
            
            // Create order item
            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(existingOrder);
            orderItem.setBook(book);
            orderItem.setQuantity(itemRequest.getQuantity());
            orderItem.setPrice(book.getPrice());
            
            newOrderItems.add(orderItem);
            totalAmount = totalAmount.add(book.getPrice().multiply(BigDecimal.valueOf(itemRequest.getQuantity())));
        }
        
        existingOrder.getOrderItems().addAll(newOrderItems);
        existingOrder.setTotalAmount(totalAmount.add(getCheckoutDeliveryFee()));
        existingOrder.setReservationExpiresAt(LocalDateTime.now().plusMinutes(reservationMinutes));
        
        // Apply bulk discount based on total quantity
        bulkDiscountService.applyBulkDiscountToOrder(existingOrder);
        log.info("Applied bulk discount to updated order. Bulk discount: ${}", existingOrder.getBulkDiscountAmount());
        
        // Apply coupon if provided
        if (request.getCouponCode() != null && !request.getCouponCode().isEmpty()) {
            // Validate and apply coupon
            couponService.validateCoupon(request.getCouponCode(), existingOrder.getUser().getId());
            
            // Save order first to ensure it has the updated items
            Order savedOrder = orderRepository.save(existingOrder);
            
            // Apply the coupon
            couponService.applyCoupon(savedOrder, request.getCouponCode());
            if (hasGiftCardCode(request.getGiftCardCode())) {
                giftCardService.reserveForOrder(savedOrder, request.getGiftCardCode());
                orderRepository.save(savedOrder);
            }
            
            log.info("Successfully updated and applied coupon to existing order {} for user {}", 
                savedOrder.getId(), request.getUserId());
            return convertToDTO(savedOrder);
        }
        
        // Save the updated order
        Order updatedOrder = orderRepository.save(existingOrder);
        if (hasGiftCardCode(request.getGiftCardCode())) {
            giftCardService.reserveForOrder(updatedOrder, request.getGiftCardCode());
            orderRepository.save(updatedOrder);
        }
        log.info("Successfully updated existing order {} for user {}", updatedOrder.getId(), request.getUserId());
        
        return convertToDTO(updatedOrder);
    }

    @Transactional
    public OrderDTO confirmOrder(Long orderId) {
        Locale locale = LocaleContextHolder.getLocale();
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("order.notfound.id", new Object[]{orderId}, locale)));

        // If order is already confirmed or paid, just return it (don't send email again)
        if (order.getStatus() == OrderStatus.CONFIRMED || order.getStatus() == OrderStatus.PAID) {
            return convertToDTO(order);
        }

        // Only PENDING orders can be confirmed
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new InvalidOrderStatusException(
                messageSource.getMessage("order.status.invalid.confirm", null, locale));
        }


        // Update order status
        order.setStatus(OrderStatus.CONFIRMED);
        Order updatedOrder = orderRepository.save(order);

        return convertToDTO(updatedOrder);
    }

    @Transactional
    public int expireUnpaidOrders() {
        LocalDateTime now = LocalDateTime.now();
        List<Long> candidateOrderIds = orderRepository.findExpiredUnpaidOrderIds(
                now, now.minusHours(24), PageRequest.of(0, EXPIRED_ORDER_BATCH_SIZE));
        if (candidateOrderIds.isEmpty()) {
            return 0;
        }

        List<Order> lockedOrders = orderRepository.findByIdInForUpdate(candidateOrderIds);
        if (lockedOrders.isEmpty()) {
            return 0;
        }
        List<Long> lockedOrderIds = lockedOrders.stream().map(Order::getId).toList();
        List<Order> expiredOrders = orderRepository.findExpiredOrderDetailsByIdIn(lockedOrderIds);

        int expiredCount = 0;
        for (Order order : expiredOrders) {
            if ((order.getReservationExpiresAt() != null
                        ? order.getReservationExpiresAt().isAfter(now)
                        : order.getOrderDate().isAfter(now.minusHours(24)))
                    || (order.getStatus() != OrderStatus.PENDING && order.getStatus() != OrderStatus.CONFIRMED)
                    || order.getPaymentIntentId() != null) {
                continue;
            }

            restoreStock(order);
            releaseCouponReservation(order);
            giftCardService.releaseOrderReservation(order);
            order.setStatus(OrderStatus.CANCELLED);
            orderRepository.save(order);
            expiredCount++;
        }
        return expiredCount;
    }

    @Transactional
    public OrderDTO updateOrderStatus(Long orderId, OrderStatus newStatus) {
        Locale locale = LocaleContextHolder.getLocale();
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("order.notfound.id", new Object[]{orderId}, locale)));

        // Business logic for status transitions
        OrderStatus currentStatus = order.getStatus();
        if (!isValidStatusTransition(currentStatus, newStatus)) {
            String message = messageSource.getMessage("order.status.invalid.transition", 
                new Object[]{currentStatus, newStatus}, locale);
            throw new InvalidOrderStatusException(message);
        }

        // If canceling an order where stock was deducted, restore it
        // Stock is deducted during order creation for PENDING orders
        if (newStatus == OrderStatus.CANCELLED && 
            (currentStatus == OrderStatus.PENDING || currentStatus == OrderStatus.CONFIRMED)) {
            restoreStock(order);
            if (currentStatus == OrderStatus.PENDING || currentStatus == OrderStatus.CONFIRMED) {
                releaseCouponReservation(order);
                giftCardService.releaseOrderReservation(order);
            }
        }

        order.setStatus(newStatus);
        Order updatedOrder = orderRepository.save(order);

        return convertToDTO(updatedOrder);
    }

    @Transactional
    public void cancelOrder(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        messageSource.getMessage("order.notfound.id",
                                new Object[]{orderId}, LocaleContextHolder.getLocale())));
        if (order.getStatus() == OrderStatus.PAID) {
            refundOrder(orderId);
            return;
        }
        updateOrderStatus(orderId, OrderStatus.CANCELLED);
    }

    @Transactional
    public OrderDTO deliverOrder(Long orderId) {
        OrderDTO delivered = updateOrderStatus(orderId, OrderStatus.DELIVERED);
        orderRepository.findById(orderId).ifPresent(order -> {
            if (!Boolean.TRUE.equals(order.getDeliveryEmailSent())) {
                try {
                    emailService.sendDeliveryEmail(order);
                    order.setDeliveryEmailSent(true);
                    orderRepository.save(order);
                } catch (Exception e) {
                    log.warn("Order {} delivered, but delivery email failed and will be retried: {}", orderId, e.getMessage());
                }
            }
        });
        return delivered;
    }

    @Transactional
    public OrderDTO refundOrder(Long orderId) {
        Locale locale = LocaleContextHolder.getLocale();
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("order.notfound.id", new Object[]{orderId}, locale)));

        // Paid orders can be refunded before delivery; delivered orders follow the return/refund path.
        if (order.getStatus() != OrderStatus.PAID && order.getStatus() != OrderStatus.DELIVERED) {
            throw new InvalidOrderStatusException(
                messageSource.getMessage("order.status.invalid.refund", null, locale));
        }

        // Check if order has payment intent ID
        if (order.getPaymentIntentId() == null || order.getPaymentIntentId().isEmpty()) {
            throw new IllegalStateException(
                messageSource.getMessage("order.refund.nopayment", null, locale));
        }

        // Fully gift-card-funded orders have no Stripe payment to refund.
        if (!order.getPaymentIntentId().startsWith("gift-card:")) {
            try {
                paymentService.refundPayment(order.getPaymentIntentId());
            } catch (StripeException e) {
                throw new RuntimeException(
                    messageSource.getMessage("order.refund.failed", new Object[]{e.getMessage()}, locale), e);
            }
        }

        // Restore stock when refunding
        restoreStock(order);
        giftCardService.refundOrderCredit(order);

        // Update status to REFUNDED
        return updateOrderStatus(orderId, OrderStatus.REFUNDED);
    }

    @Transactional
    public void deleteOrder(Long id) {
        Locale locale = LocaleContextHolder.getLocale();
        Order order = orderRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                    messageSource.getMessage("order.notfound.id", new Object[]{id}, locale)));

        // Only allow deletion of cancelled or pending orders
        if (order.getStatus() != OrderStatus.CANCELLED && order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException(
                messageSource.getMessage("order.delete.invalid", null, locale));
        }

        if (order.getStatus() == OrderStatus.PENDING) {
            restoreStock(order);
            releaseCouponReservation(order);
            giftCardService.releaseOrderReservation(order);
        }

        orderRepository.deleteById(id);
    }

    private boolean isValidStatusTransition(OrderStatus current, OrderStatus target) {
        return switch (current) {
            case PENDING -> target == OrderStatus.PAID || target == OrderStatus.CONFIRMED || target == OrderStatus.CANCELLED;
            case PAID -> target == OrderStatus.DELIVERED || target == OrderStatus.REFUNDED;
            case CONFIRMED -> target == OrderStatus.PROCESSING || target == OrderStatus.DELIVERED || target == OrderStatus.CANCELLED;
            case PROCESSING -> target == OrderStatus.SHIPPED || target == OrderStatus.CANCELLED;
            case SHIPPED -> target == OrderStatus.DELIVERED;
            case DELIVERED -> target == OrderStatus.REFUNDED;
            case CANCELLED, REFUNDED -> false; // Terminal states
        };
    }

    private void restoreStock(Order order) {
        List<OrderItem> itemsInLockOrder = order.getOrderItems().stream()
                .sorted(Comparator.comparing((OrderItem item) -> item.getBook().getTitle())
                        .thenComparing(item -> item.getBook().getAuthor()))
                .toList();
        for (OrderItem orderItem : itemsInLockOrder) {
            Book book = bookRepository.findByIdForUpdate(orderItem.getBook().getId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Book not found while restoring stock for order " + order.getId()));
            book.setStockQuantity(book.getStockQuantity() + orderItem.getQuantity());
            bookRepository.save(book);
        }
    }

    private void releaseCouponReservation(Order order) {
        Coupon coupon = order.getAppliedCoupon();
        if (coupon == null || coupon.getUsedInOrder() == null
                || !order.getId().equals(coupon.getUsedInOrder().getId())) {
            return;
        }
        coupon.setUsed(false);
        coupon.setUsedAt(null);
        coupon.setUsedInOrder(null);
        couponService.saveCoupon(coupon);
        order.setAppliedCoupon(null);
        order.setDiscountAmount(BigDecimal.ZERO);
    }

    private List<CreateOrderItemRequest> itemsInLockOrder(List<CreateOrderItemRequest> items) {
        return items.stream()
                .sorted(Comparator.comparing(
                                (CreateOrderItemRequest item) -> item.getTitle() == null ? "" : item.getTitle())
                        .thenComparing(item -> item.getAuthor() == null ? "" : item.getAuthor()))
                .toList();
    }

    private boolean matchesOrderRequest(Order order,
                                        CreateOrderRequest request,
                                        List<CreateOrderItemRequest> itemRequests) {
        if (!Objects.equals(order.getShippingAddress(), request.getShippingAddress())
                || !Objects.equals(order.getBillingAddress(), request.getBillingAddress())
                || !Objects.equals(order.getOrderNotes(), request.getOrderNotes())) {
            return false;
        }

        String appliedCouponCode = order.getAppliedCoupon() == null
                ? null
                : order.getAppliedCoupon().getCode();
        if (!Objects.equals(appliedCouponCode, request.getCouponCode())) {
            return false;
        }
        if (!giftCardService.matchesCode(order, request.getGiftCardCode())) {
            return false;
        }

        Map<List<String>, Integer> requestedQuantities = new HashMap<>();
        for (CreateOrderItemRequest item : itemRequests) {
            requestedQuantities.merge(List.of(item.getTitle(), item.getAuthor()), item.getQuantity(), Integer::sum);
        }

        Map<List<String>, Integer> orderedQuantities = new HashMap<>();
        for (OrderItem item : order.getOrderItems()) {
            orderedQuantities.merge(
                    List.of(item.getBook().getTitle(), item.getBook().getAuthor()),
                    item.getQuantity(),
                    Integer::sum);
        }
        return requestedQuantities.equals(orderedQuantities);
    }

    private boolean isReservationExpired(Order order, LocalDateTime now) {
        if (order.getReservationExpiresAt() != null) {
            return !order.getReservationExpiresAt().isAfter(now);
        }
        return order.getOrderDate() != null && !order.getOrderDate().isAfter(now.minusHours(24));
    }

    private boolean hasGiftCardCode(String code) {
        return code != null && !code.isBlank();
    }

    private boolean isLegacyCheckoutSessionActive(Order order, LocalDateTime now) {
        return order.getStatus() == OrderStatus.CONFIRMED
                && order.getReservationExpiresAt() == null
                && order.getCheckoutSessionId() == null
                && order.getOrderDate() != null
                && order.getOrderDate().isAfter(now.minusHours(24));
    }

    private BigDecimal getCheckoutDeliveryFee() {
        if (checkoutDeliveryFee == null || checkoutDeliveryFee.signum() < 0) {
            throw new IllegalStateException("Checkout delivery fee must be configured as a non-negative amount.");
        }
        if (reservationMinutes < 30 || reservationMinutes > 1440) {
            throw new IllegalStateException("Checkout reservation duration must be between 30 and 1440 minutes.");
        }
        return checkoutDeliveryFee;
    }

    private OrderDTO convertToDTO(Order order) {
        OrderDTO dto = new OrderDTO();
        dto.setId(order.getId());
        dto.setUserId(order.getUser().getId());
        dto.setOrderDate(order.getOrderDate());
        dto.setTotalAmount(order.getTotalAmount());
        BigDecimal itemSubtotal = order.getOrderItems().stream()
                .map(item -> item.getPrice().multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal discounts = (order.getDiscountAmount() != null ? order.getDiscountAmount() : BigDecimal.ZERO)
                .add(order.getBulkDiscountAmount() != null ? order.getBulkDiscountAmount() : BigDecimal.ZERO);
        BigDecimal giftCardAmount = order.getGiftCardAmount() != null
                ? order.getGiftCardAmount() : BigDecimal.ZERO;
        dto.setGiftCardAmount(giftCardAmount);
        dto.setDeliveryFee(order.getTotalAmount().add(discounts).subtract(itemSubtotal));
        dto.setStatus(order.getStatus());
        dto.setShippingAddress(order.getShippingAddress());
        dto.setBillingAddress(order.getBillingAddress());
        dto.setOrderNotes(order.getOrderNotes());
        dto.setAppliedCouponCode(order.getAppliedCoupon() != null ? order.getAppliedCoupon().getCode() : null);
        dto.setDiscountAmount(order.getDiscountAmount());
        dto.setBulkDiscountAmount(order.getBulkDiscountAmount());
        dto.setCreatedAt(order.getCreatedAt());
        dto.setUpdatedAt(order.getUpdatedAt());

        List<OrderItemDTO> orderItemDTOs = order.getOrderItems().stream()
                .map(this::convertOrderItemToDTO)
                .toList();
        dto.setOrderItems(orderItemDTOs);

        return dto;
    }

    private OrderItemDTO convertOrderItemToDTO(OrderItem orderItem) {
        OrderItemDTO dto = new OrderItemDTO();
        dto.setId(orderItem.getId());
        dto.setBookId(orderItem.getBook().getId());
        dto.setQuantity(orderItem.getQuantity());
        dto.setPrice(orderItem.getPrice());
        dto.setBookTitle(orderItem.getBook().getTitle());
        dto.setBookAuthor(orderItem.getBook().getAuthor());
        dto.setBookIsbn(orderItem.getBook().getIsbn());
        dto.setSubtotal(orderItem.getSubtotal());
        return dto;
    }


    private Book findBookByTitleAndAuthorForUpdate(String title, String author) {
        if (title == null || title.trim().isEmpty()) {
            throw new IllegalArgumentException("Book title cannot be empty");
        }
        if (author == null || author.trim().isEmpty()) {
            throw new IllegalArgumentException("Book author cannot be empty");
        }

        return bookRepository.findByTitleAndAuthorForUpdate(title.trim(), author.trim())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Book not found with title: '" + title + "' and author: '" + author + "'. " +
                                "Please verify the book information and try again."));
    }
}
