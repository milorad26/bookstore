package com.bookstore.service;

import com.bookstore.dto.*;
import com.bookstore.exception.InsufficientStockException;
import com.bookstore.exception.InvalidOrderStatusException;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.model.*;
import com.bookstore.repository.*;
import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private BookRepository bookRepository;

    @Mock
    private MessageSource messageSource;

    @Mock
    private PaymentService paymentService;

    @Mock
    private EmailService emailService;

    @Mock
    private BulkDiscountService bulkDiscountService;

    @Mock
    private GiftCardService giftCardService;

    @InjectMocks
    private OrderService orderService;

    private User testUser;
    private Book testBook1;
    private Book testBook2;
    private Order testOrder;

    @BeforeEach
    void setUp() {
        // Setup mock for MessageSource - return a default error message
        lenient().when(messageSource.getMessage(anyString(), any(), any(Locale.class)))
            .thenAnswer(invocation -> {
                String key = invocation.getArgument(0);
                Object[] args = invocation.getArgument(1);
                if (args != null && args.length > 0) {
                    return key + ": " + Arrays.toString(args);
                }
                return key;
            });

        // Setup test user
        testUser = new User();
        testUser.setId(1L);
        testUser.setUsername("testuser");
        testUser.setEmail("test@example.com");
        testUser.setFirstName("Test");
        testUser.setLastName("User");

        // Setup test books
        testBook1 = new Book();
        testBook1.setId(1L);
        testBook1.setTitle("Clean Code");
        testBook1.setAuthor("Robert C. Martin");
        testBook1.setIsbn("978-0-13-235088-4");
        testBook1.setPrice(new BigDecimal("42.99"));
        testBook1.setStockQuantity(10);

        testBook2 = new Book();
        testBook2.setId(2L);
        testBook2.setTitle("Effective Java");
        testBook2.setAuthor("Joshua Bloch");
        testBook2.setIsbn("978-0-13-468599-1");
        testBook2.setPrice(new BigDecimal("49.99"));
        testBook2.setStockQuantity(5);

        // Setup test order
        testOrder = new Order();
        testOrder.setId(1L);
        testOrder.setUser(testUser);
        testOrder.setStatus(OrderStatus.PENDING);
        testOrder.setTotalAmount(new BigDecimal("42.99"));
        testOrder.setShippingAddress("123 Test St");
        testOrder.setOrderItems(new ArrayList<>());

        ReflectionTestUtils.setField(orderService, "checkoutDeliveryFee", new BigDecimal("4.00"));
        ReflectionTestUtils.setField(orderService, "reservationMinutes", 30L);
        ReflectionTestUtils.setField(orderService, "ordersPageSize", 20);
        lenient().when(giftCardService.matchesCode(any(Order.class), nullable(String.class))).thenReturn(true);
        lenient().when(bookRepository.findByIdForUpdate(anyLong())).thenAnswer(invocation -> {
            Long id = invocation.getArgument(0);
            if (testBook1.getId().equals(id)) return Optional.of(testBook1);
            if (testBook2.getId().equals(id)) return Optional.of(testBook2);
            return Optional.empty();
        });
    }

    @Test
    void testGetAllOrders_ShouldReturnRequestedPage() {
        when(orderRepository.findAllOrderIds(PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(1L), PageRequest.of(0, 20), 21));
        when(orderRepository.findOrderDetailsByIdIn(List.of(1L))).thenReturn(List.of(testOrder));

        OrderPageDTO result = orderService.getAllOrders(1, null, null);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getId()).isEqualTo(1L);
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(20);
        assertThat(result.getTotalElements()).isEqualTo(21);
        assertThat(result.getTotalPages()).isEqualTo(2);
        verify(orderRepository).findAllOrderIds(PageRequest.of(0, 20));
    }

    @Test
    void testGetOrderById_ShouldReturnOrderDTO() {
        // Given
        when(orderRepository.findById(1L)).thenReturn(Optional.of(testOrder));

        // When
        OrderDTO result = orderService.getOrderById(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1L);
        assertThat(result.getUserId()).isEqualTo(1L);
        verify(orderRepository).findById(1L);
    }

    @Test
    void testGetOrderById_WithNonExistentId_ShouldThrowException() {
        // Given
        when(orderRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> orderService.getOrderById(999L))
                .isInstanceOf(ResourceNotFoundException.class);
        
        verify(orderRepository).findById(999L);
    }

    @Test
    void testGetOrdersByUserId_ShouldReturnUserOrders() {
        // Given
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findOrderIdsByUserId(1L, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(1L), PageRequest.of(0, 20), 1));
        when(orderRepository.findOrderDetailsByIdIn(List.of(1L))).thenReturn(List.of(testOrder));

        OrderPageDTO result = orderService.getOrdersByUserId(1L, 1, null);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getUserId()).isEqualTo(1L);
        assertThat(result.getTotalElements()).isEqualTo(1);
        verify(userRepository).findById(1L);
        verify(orderRepository).findOrderIdsByUserId(1L, PageRequest.of(0, 20));
    }

    @Test
    void testGetOrdersByUserId_WithNonExistentUser_ShouldThrowException() {
        // Given
        when(userRepository.findById(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> orderService.getOrdersByUserId(999L, 1, null))
                .isInstanceOf(ResourceNotFoundException.class);
        
        verify(userRepository).findById(999L);
        verify(orderRepository, never()).findOrderIdsByUserId(anyLong(), any(Pageable.class));
    }

    @Test
    void testGetAllOrders_WithInvalidPageSize_ShouldThrowException() {
        assertThatThrownBy(() -> orderService.getAllOrders(1, 21, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("configured maximum");
    }

    @Test
    void testCreateOrder_ShouldCreateAndReturnOrderDTO() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        request.setShippingAddress("123 Test St");
        request.setBillingAddress("123 Test St");
        
        CreateOrderItemRequest itemRequest = new CreateOrderItemRequest();
        itemRequest.setTitle("Clean Code");
        itemRequest.setAuthor("Robert C. Martin");
        itemRequest.setQuantity(2);
        request.setOrderItems(Arrays.asList(itemRequest));
        request.setDeliveryFee(new BigDecimal("999.99"));

        Order savedOrder = new Order();
        savedOrder.setId(1L);
        savedOrder.setUser(testUser);
        savedOrder.setStatus(OrderStatus.PENDING);
        savedOrder.setTotalAmount(new BigDecimal("85.98"));
        savedOrder.setShippingAddress("123 Test St");
        savedOrder.setOrderItems(new ArrayList<>());

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findByUserIdAndStatus(1L, OrderStatus.PENDING))
                .thenReturn(new ArrayList<>()); // No existing pending orders
        when(bookRepository.findByTitleAndAuthorForUpdate("Clean Code", "Robert C. Martin"))
                .thenReturn(Optional.of(testBook1));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        when(orderRepository.save(any(Order.class))).thenReturn(savedOrder);

        // When
        OrderDTO result = orderService.createOrder(request);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1L);
        verify(userRepository).findByIdForUpdate(1L);
        verify(orderRepository).findByUserIdAndStatus(1L, OrderStatus.PENDING);
        verify(bookRepository).findByTitleAndAuthorForUpdate("Clean Code", "Robert C. Martin");
        verify(bookRepository).save(any(Book.class));
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(orderCaptor.capture());
        assertThat(orderCaptor.getValue().getTotalAmount()).isEqualByComparingTo("89.98");
        assertThat(orderCaptor.getValue().getReservationExpiresAt()).isNotNull();
    }

    @Test
    void testCreateOrder_WithNonExistentUser_ShouldThrowException() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(999L);
        request.setOrderItems(Arrays.asList(new CreateOrderItemRequest()));

        when(userRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> orderService.createOrder(request))
                .isInstanceOf(ResourceNotFoundException.class);
        
        verify(userRepository).findByIdForUpdate(999L);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testCreateOrder_WithEmptyItems_ShouldThrowException() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        request.setOrderItems(new ArrayList<>());

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));

        // When & Then
        assertThatThrownBy(() -> orderService.createOrder(request))
                .isInstanceOf(IllegalArgumentException.class);
        
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testCreateOrder_WithPendingOrder_ShouldAutoCancelAndCreateNew() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        
        CreateOrderItemRequest itemRequest = new CreateOrderItemRequest();
        itemRequest.setTitle("Clean Code");
        itemRequest.setAuthor("Robert C. Martin");
        itemRequest.setQuantity(1);
        request.setOrderItems(Arrays.asList(itemRequest));

        // Existing pending order
        Order existingPendingOrder = new Order();
        existingPendingOrder.setId(99L);
        existingPendingOrder.setUser(testUser);
        existingPendingOrder.setStatus(OrderStatus.PENDING);
        existingPendingOrder.setOrderItems(new ArrayList<>());

        Order savedOrder = new Order();
        savedOrder.setId(1L);
        savedOrder.setUser(testUser);
        savedOrder.setStatus(OrderStatus.PENDING);
        savedOrder.setOrderItems(new ArrayList<>());

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findByUserIdAndStatus(1L, OrderStatus.PENDING))
                .thenReturn(Arrays.asList(existingPendingOrder));
        when(bookRepository.findByTitleAndAuthorForUpdate("Clean Code", "Robert C. Martin"))
                .thenReturn(Optional.of(testBook1));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        when(orderRepository.save(any(Order.class))).thenReturn(savedOrder);

        // When
        OrderDTO result = orderService.createOrder(request);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(1L);
        assertThat(existingPendingOrder.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(existingPendingOrder.getOrderItems()).hasSize(1);
        verify(orderRepository).save(existingPendingOrder);
    }

    @Test
    void testCreateOrder_WithInsufficientStock_ShouldThrowException() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        
        CreateOrderItemRequest itemRequest = new CreateOrderItemRequest();
        itemRequest.setTitle("Clean Code");
        itemRequest.setAuthor("Robert C. Martin");
        itemRequest.setQuantity(100); // More than available stock
        request.setOrderItems(Arrays.asList(itemRequest));

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findByUserIdAndStatus(1L, OrderStatus.PENDING))
                .thenReturn(new ArrayList<>());
        when(bookRepository.findByTitleAndAuthorForUpdate("Clean Code", "Robert C. Martin"))
                .thenReturn(Optional.of(testBook1));

        // When & Then
        assertThatThrownBy(() -> orderService.createOrder(request))
                .isInstanceOf(InsufficientStockException.class);
        
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testCreateOrder_WithNonExistentBook_ShouldThrowException() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        
        CreateOrderItemRequest itemRequest = new CreateOrderItemRequest();
        itemRequest.setTitle("Non Existent Book");
        itemRequest.setAuthor("Unknown Author");
        itemRequest.setQuantity(1);
        request.setOrderItems(Arrays.asList(itemRequest));

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findByUserIdAndStatus(1L, OrderStatus.PENDING))
                .thenReturn(new ArrayList<>());
        when(bookRepository.findByTitleAndAuthorForUpdate("Non Existent Book", "Unknown Author"))
                .thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> orderService.createOrder(request))
                .isInstanceOf(ResourceNotFoundException.class);
        
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testConfirmOrder_ShouldUpdateStatusToConfirmed() {
        // Given
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        
        Order confirmedOrder = new Order();
        confirmedOrder.setId(1L);
        confirmedOrder.setUser(testUser);
        confirmedOrder.setStatus(OrderStatus.CONFIRMED);
        confirmedOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(confirmedOrder);

        // When
        OrderDTO result = orderService.confirmOrder(1L);

        // Then
        assertThat(result).isNotNull();
        verify(orderRepository).findByIdForUpdate(1L);
        verify(orderRepository).save(any(Order.class));
        verifyNoInteractions(emailService);
    }

    @Test
    void testExpireUnpaidOrders_CancelsOrderAndRestoresReservedStock() {
        testOrder.setStatus(OrderStatus.CONFIRMED);
        testOrder.setReservationExpiresAt(LocalDateTime.now().minusMinutes(1));
        testBook1.setStockQuantity(8);
        OrderItem orderItem = new OrderItem();
        orderItem.setOrder(testOrder);
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        testOrder.setOrderItems(new ArrayList<>(List.of(orderItem)));

        when(orderRepository.findExpiredUnpaidOrderIds(
                any(LocalDateTime.class), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of(testOrder.getId()));
        when(orderRepository.findByIdInForUpdate(List.of(testOrder.getId()))).thenReturn(List.of(testOrder));
        when(orderRepository.findExpiredOrderDetailsByIdIn(List.of(testOrder.getId())))
                .thenReturn(List.of(testOrder));

        int expiredCount = orderService.expireUnpaidOrders();

        assertThat(expiredCount).isEqualTo(1);
        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(testBook1.getStockQuantity()).isEqualTo(10);
        verify(orderRepository).findByIdInForUpdate(List.of(testOrder.getId()));
        verify(orderRepository).findExpiredOrderDetailsByIdIn(List.of(testOrder.getId()));
        verify(orderRepository).save(testOrder);
    }

    @Test
    void testConfirmOrder_AlreadyConfirmed_ShouldReturnOrder() {
        // Given
        testOrder.setStatus(OrderStatus.CONFIRMED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When
        OrderDTO result = orderService.confirmOrder(1L);

        // Then
        assertThat(result).isNotNull();
        verify(orderRepository).findByIdForUpdate(1L);
        verify(bookRepository, never()).save(any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testConfirmOrder_NotPending_ShouldThrowException() {
        // Given
        testOrder.setStatus(OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When & Then
        assertThatThrownBy(() -> orderService.confirmOrder(1L))
                .isInstanceOf(InvalidOrderStatusException.class);
        
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testUpdateOrderStatus_ShouldUpdateStatus() {
        // Given
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        
        Order updatedOrder = new Order();
        updatedOrder.setId(1L);
        updatedOrder.setUser(testUser);
        updatedOrder.setStatus(OrderStatus.CONFIRMED);
        updatedOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(updatedOrder);

        // When
        OrderDTO result = orderService.updateOrderStatus(1L, OrderStatus.CONFIRMED);

        // Then
        assertThat(result).isNotNull();
        verify(orderRepository).findByIdForUpdate(1L);
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void testUpdateOrderStatus_InvalidTransition_ShouldThrowException() {
        // Given
        testOrder.setStatus(OrderStatus.DELIVERED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When & Then
        assertThatThrownBy(() -> orderService.updateOrderStatus(1L, OrderStatus.PENDING))
                .isInstanceOf(InvalidOrderStatusException.class);
        
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testUpdateOrderStatus_CancelConfirmedOrder_ShouldRestoreStock() {
        // Given
        testOrder.setStatus(OrderStatus.CONFIRMED);
        
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        
        Order cancelledOrder = new Order();
        cancelledOrder.setId(1L);
        cancelledOrder.setUser(testUser);
        cancelledOrder.setStatus(OrderStatus.CANCELLED);
        cancelledOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(cancelledOrder);

        // When
        OrderDTO result = orderService.updateOrderStatus(1L, OrderStatus.CANCELLED);

        // Then
        assertThat(result).isNotNull();
        verify(bookRepository).save(any(Book.class)); // Stock should be restored
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void testCancelOrder_PaidOrderRefundsPaymentAndRestoresStock() throws StripeException {
        testOrder.setStatus(OrderStatus.PAID);
        testOrder.setPaymentIntentId("pi_test_12345");
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(paymentService.refundPayment("pi_test_12345")).thenReturn(mock(Refund.class));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        orderService.cancelOrder(1L);

        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(testBook1.getStockQuantity()).isEqualTo(12);
        verify(paymentService).refundPayment("pi_test_12345");
        verify(bookRepository).save(testBook1);
    }

    @Test
    void testCancelOrder_PaidOrderDoesNotRestoreStockWhenRefundFails() throws StripeException {
        testOrder.setStatus(OrderStatus.PAID);
        testOrder.setPaymentIntentId("pi_test_12345");
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(paymentService.refundPayment("pi_test_12345"))
                .thenThrow(new StripeException("Refund failed", "req_123", "code", 400) {});

        assertThatThrownBy(() -> orderService.cancelOrder(1L))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("order.refund.failed");

        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(testBook1.getStockQuantity()).isEqualTo(10);
        verify(bookRepository, never()).save(any(Book.class));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void testCancelOrder_ShouldUpdateStatusToCancelled() {
        // Given
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        
        Order cancelledOrder = new Order();
        cancelledOrder.setId(1L);
        cancelledOrder.setUser(testUser);
        cancelledOrder.setStatus(OrderStatus.CANCELLED);
        cancelledOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(cancelledOrder);

        // When
        orderService.cancelOrder(1L);

        // Then
        verify(orderRepository, times(2)).findByIdForUpdate(1L);
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void testDeleteOrder_WithPendingOrder_ShouldDelete() {
        // Given
        testOrder.setStatus(OrderStatus.PENDING);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        doNothing().when(orderRepository).deleteById(1L);

        // When
        orderService.deleteOrder(1L);

        // Then
        verify(orderRepository).findByIdForUpdate(1L);
        verify(orderRepository).deleteById(1L);
    }

    @Test
    void testDeleteOrder_WithCancelledOrder_ShouldDelete() {
        // Given
        testOrder.setStatus(OrderStatus.CANCELLED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        doNothing().when(orderRepository).deleteById(1L);

        // When
        orderService.deleteOrder(1L);

        // Then
        verify(orderRepository).findByIdForUpdate(1L);
        verify(orderRepository).deleteById(1L);
    }

    @Test
    void testDeleteOrder_WithConfirmedOrder_ShouldThrowException() {
        // Given
        testOrder.setStatus(OrderStatus.CONFIRMED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When & Then
        assertThatThrownBy(() -> orderService.deleteOrder(1L))
                .isInstanceOf(IllegalStateException.class);
        
        verify(orderRepository, never()).deleteById(any());
    }

    @Test
    void testDeleteOrder_WithNonExistentOrder_ShouldThrowException() {
        // Given
        when(orderRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> orderService.deleteOrder(999L))
                .isInstanceOf(ResourceNotFoundException.class);
        
        verify(orderRepository, never()).deleteById(any());
    }

    @Test
    void testCreateOrder_ShouldDeductStockQuantity() {
        // Given
        CreateOrderRequest request = new CreateOrderRequest();
        request.setUserId(1L);
        request.setShippingAddress("123 Test St");
        
        CreateOrderItemRequest itemRequest = new CreateOrderItemRequest();
        itemRequest.setTitle("Clean Code");
        itemRequest.setAuthor("Robert C. Martin");
        itemRequest.setQuantity(3);
        request.setOrderItems(Arrays.asList(itemRequest));

        int initialStock = testBook1.getStockQuantity();
        
        Order savedOrder = new Order();
        savedOrder.setId(1L);
        savedOrder.setUser(testUser);
        savedOrder.setStatus(OrderStatus.PENDING);
        savedOrder.setOrderItems(new ArrayList<>());

        when(userRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testUser));
        when(orderRepository.findByUserIdAndStatus(1L, OrderStatus.PENDING))
                .thenReturn(new ArrayList<>());
        when(bookRepository.findByTitleAndAuthorForUpdate("Clean Code", "Robert C. Martin"))
                .thenReturn(Optional.of(testBook1));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        when(orderRepository.save(any(Order.class))).thenReturn(savedOrder);

        // When
        orderService.createOrder(request);

        // Then
        ArgumentCaptor<Book> bookCaptor = ArgumentCaptor.forClass(Book.class);
        verify(bookRepository).save(bookCaptor.capture());
        Book savedBook = bookCaptor.getValue();
        assertThat(savedBook.getStockQuantity()).isEqualTo(initialStock - 3);
    }

    @Test
    void testRefundOrder_ShouldProcessStripeRefund() throws StripeException {
        // Given
        testOrder.setStatus(OrderStatus.DELIVERED);
        testOrder.setPaymentIntentId("pi_test_12345");
        
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        

        
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        
        Refund mockRefund = mock(Refund.class);
        when(paymentService.refundPayment("pi_test_12345")).thenReturn(mockRefund);
        
        Order refundedOrder = new Order();
        refundedOrder.setId(1L);
        refundedOrder.setUser(testUser);
        refundedOrder.setStatus(OrderStatus.REFUNDED);
        refundedOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(refundedOrder);
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);

        // When
        OrderDTO result = orderService.refundOrder(1L);

        // Then
        assertThat(result).isNotNull();
        verify(paymentService).refundPayment("pi_test_12345");
        verify(bookRepository).save(any(Book.class)); // Stock should be restored
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void testRefundOrder_PaidOrderCanBeRefundedBeforeDelivery() throws StripeException {
        testOrder.setStatus(OrderStatus.PAID);
        testOrder.setPaymentIntentId("pi_test_12345");
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(paymentService.refundPayment("pi_test_12345")).thenReturn(mock(Refund.class));
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        OrderDTO result = orderService.refundOrder(1L);

        assertThat(result.getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(testBook1.getStockQuantity()).isEqualTo(12);
        verify(paymentService).refundPayment("pi_test_12345");
    }

    @Test
    void testRefundOrder_NotDelivered_ShouldThrowException() throws StripeException {
        // Given
        testOrder.setStatus(OrderStatus.CONFIRMED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When & Then
        assertThatThrownBy(() -> orderService.refundOrder(1L))
                .isInstanceOf(InvalidOrderStatusException.class);
        
        verify(paymentService, never()).refundPayment(any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testRefundOrder_NoPaymentIntent_ShouldThrowException() throws StripeException {
        // Given
        testOrder.setStatus(OrderStatus.DELIVERED);
        testOrder.setPaymentIntentId(null); // No payment intent
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // When & Then
        assertThatThrownBy(() -> orderService.refundOrder(1L))
                .isInstanceOf(IllegalStateException.class);
        
        verify(paymentService, never()).refundPayment(any());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void testRefundOrder_StripeRefundFails_ShouldThrowException() throws StripeException {
        // Given
        testOrder.setStatus(OrderStatus.DELIVERED);
        testOrder.setPaymentIntentId("pi_test_12345");
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        
        when(paymentService.refundPayment("pi_test_12345"))
                .thenThrow(new StripeException("Refund failed", "request_id", "code", 400) {});

        // When & Then
        assertThatThrownBy(() -> orderService.refundOrder(1L))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(StripeException.class);
        
        verify(paymentService).refundPayment("pi_test_12345");
        verify(orderRepository, never()).save(any()); // Status should not be updated if refund fails
    }

    @Test
    void testRefundOrder_ShouldRestoreStock() throws StripeException {
        // Given
        testOrder.setStatus(OrderStatus.DELIVERED);
        testOrder.setPaymentIntentId("pi_test_12345");
        
        OrderItem orderItem = new OrderItem();
        orderItem.setBook(testBook1);
        orderItem.setQuantity(3);
        orderItem.setPrice(testBook1.getPrice());
        testOrder.getOrderItems().add(orderItem);
        
        int initialStock = testBook1.getStockQuantity();
        
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        Refund mockRefund = mock(Refund.class);
        when(paymentService.refundPayment("pi_test_12345")).thenReturn(mockRefund);
        
        Order refundedOrder = new Order();
        refundedOrder.setId(1L);
        refundedOrder.setUser(testUser); // Add user to avoid NullPointerException
        refundedOrder.setStatus(OrderStatus.REFUNDED);
        refundedOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(refundedOrder);
        when(bookRepository.save(any(Book.class))).thenReturn(testBook1);

        // When
        orderService.refundOrder(1L);

        // Then
        ArgumentCaptor<Book> bookCaptor = ArgumentCaptor.forClass(Book.class);
        verify(bookRepository).save(bookCaptor.capture());
        Book restoredBook = bookCaptor.getValue();
        assertThat(restoredBook.getStockQuantity()).isEqualTo(initialStock + 3);
    }

    @Test
    void testDeliverOrder_ShouldUpdateStatusToDelivered() {
        // Given
        testOrder.setStatus(OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(testOrder));
        
        Order deliveredOrder = new Order();
        deliveredOrder.setId(1L);
        deliveredOrder.setUser(testUser);
        deliveredOrder.setStatus(OrderStatus.DELIVERED);
        deliveredOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(deliveredOrder);

        // When
        OrderDTO result = orderService.deliverOrder(1L);

        // Then
        assertThat(result).isNotNull();
        assertThat(testOrder.getDeliveryEmailSent()).isTrue();
        verify(emailService).sendDeliveryEmail(testOrder);
        verify(orderRepository).findByIdForUpdate(1L);
        verify(orderRepository).findById(1L);
        verify(orderRepository, times(2)).save(any(Order.class));
    }

    @Test
    void testDeliverOrder_ShouldLeaveDeliveryEmailUnsentWhenSendingFails() {
        testOrder.setStatus(OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(testOrder));
        doThrow(new IllegalStateException("Mail server unavailable"))
                .when(emailService).sendDeliveryEmail(testOrder);

        Order deliveredOrder = new Order();
        deliveredOrder.setId(1L);
        deliveredOrder.setUser(testUser);
        deliveredOrder.setStatus(OrderStatus.DELIVERED);
        deliveredOrder.setOrderItems(new ArrayList<>());
        when(orderRepository.save(any(Order.class))).thenReturn(deliveredOrder);

        OrderDTO result = orderService.deliverOrder(1L);

        assertThat(result).isNotNull();
        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(testOrder.getDeliveryEmailSent()).isFalse();
        verify(emailService).sendDeliveryEmail(testOrder);
    }
}
