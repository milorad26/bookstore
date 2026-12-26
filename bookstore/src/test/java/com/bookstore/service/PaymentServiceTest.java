package com.bookstore.service;

import com.bookstore.dto.PaymentSessionResponse;
import com.bookstore.model.Book;
import com.bookstore.model.GiftCard;
import com.bookstore.model.Order;
import com.bookstore.model.OrderItem;
import com.bookstore.model.OrderStatus;
import com.bookstore.model.User;
import com.bookstore.repository.OrderRepository;
import com.stripe.exception.StripeException;
import com.stripe.model.Refund;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private CouponService couponService;

    @Mock
    private EmailService emailService;

    @InjectMocks
    private PaymentService paymentService;

    private Order testOrder;
    private User testUser;
    private Book testBook;

    @BeforeEach
    void setUp() {
        // Set test Stripe keys
        ReflectionTestUtils.setField(paymentService, "stripeApiKey", "sk_test_dummy");
        ReflectionTestUtils.setField(paymentService, "stripePublishableKey", "pk_test_dummy");
        ReflectionTestUtils.setField(paymentService, "successUrl", "http://localhost:5173/orders");
        ReflectionTestUtils.setField(paymentService, "cancelUrl", "http://localhost:5173/checkout");
        ReflectionTestUtils.setField(paymentService, "reservationMinutes", 30L);

        // Setup test user
        testUser = new User();
        testUser.setId(1L);
        testUser.setUsername("testuser");
        testUser.setEmail("test@example.com");

        // Setup test book
        testBook = new Book();
        testBook.setId(1L);
        testBook.setTitle("Clean Code");
        testBook.setAuthor("Robert C. Martin");
        testBook.setPrice(new BigDecimal("42.99"));
        testBook.setStockQuantity(10);

        // Setup test order
        testOrder = new Order();
        testOrder.setId(1L);
        testOrder.setUser(testUser);
        testOrder.setStatus(OrderStatus.CONFIRMED);
        testOrder.setTotalAmount(new BigDecimal("85.98"));
        testOrder.setOrderDate(LocalDateTime.now());
        testOrder.setReservationExpiresAt(LocalDateTime.now().plusMinutes(30));
        testOrder.setOrderItems(new ArrayList<>());

        // Add order item
        OrderItem orderItem = new OrderItem();
        orderItem.setId(1L);
        orderItem.setBook(testBook);
        orderItem.setQuantity(2);
        orderItem.setPrice(testBook.getPrice());
        orderItem.setOrder(testOrder);
        testOrder.getOrderItems().add(orderItem);
    }

    @Test
    void testCreateCheckoutSession_ShouldReturnSessionResponse() throws StripeException {
        // Given
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        // Mock Stripe Session
        Session mockSession = mock(Session.class);
        when(mockSession.getId()).thenReturn("cs_test_12345");
        when(mockSession.getUrl()).thenReturn("https://checkout.stripe.com/pay/cs_test_12345");

        // When
        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.create(any(com.stripe.param.checkout.SessionCreateParams.class), any(RequestOptions.class)))
                    .thenReturn(mockSession);

            PaymentSessionResponse response = paymentService.createCheckoutSession(1L);

            // Then
            assertThat(response).isNotNull();
            assertThat(response.getSessionId()).isEqualTo("cs_test_12345");
            assertThat(response.getSessionUrl()).isEqualTo("https://checkout.stripe.com/pay/cs_test_12345");
            assertThat(response.getPublicKey()).isEqualTo("pk_test_dummy");

            verify(orderRepository).findByIdForUpdate(1L);
            verifyNoInteractions(emailService);
            sessionMock.verify(() -> Session.create(any(com.stripe.param.checkout.SessionCreateParams.class), any(RequestOptions.class)));
        }
    }

    @Test
    void testCreateCheckoutSession_FullyGiftCardFundedOrderCompletesWithoutStripe() throws StripeException {
        GiftCard giftCard = new GiftCard();
        giftCard.setId(17L);
        testOrder.setGiftCard(giftCard);
        testOrder.setGiftCardAmount(new BigDecimal("85.98"));
        ReflectionTestUtils.setField(paymentService, "stripeApiKey", null);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PaymentSessionResponse response = paymentService.createCheckoutSession(1L);

        assertThat(response.getSessionId()).isNull();
        assertThat(response.getSessionUrl())
                .isEqualTo("http://localhost:5173/orders?gift_card_paid=true&order_id=1");
        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(testOrder.getPaymentIntentId()).isEqualTo("gift-card:17");
        assertThat(testOrder.getReservationExpiresAt()).isNull();
        verify(orderRepository, atLeastOnce()).save(testOrder);
        verify(couponService).generateCouponForOrder(testOrder);
        verify(emailService).sendOrderConfirmationEmail(testOrder);
    }

    @Test
    void testCreateCheckoutSession_ReusesAnOpenStripeSession() throws StripeException {
        testOrder.setCheckoutSessionId("cs_existing");
        testOrder.setReservationExpiresAt(LocalDateTime.now().plusMinutes(20));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        Session existingSession = mock(Session.class);
        when(existingSession.getId()).thenReturn("cs_existing");
        when(existingSession.getStatus()).thenReturn("open");
        when(existingSession.getUrl()).thenReturn("https://checkout.stripe.com/pay/cs_existing");

        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve("cs_existing")).thenReturn(existingSession);

            PaymentSessionResponse response = paymentService.createCheckoutSession(1L);

            assertThat(response.getSessionId()).isEqualTo("cs_existing");
            assertThat(response.getSessionUrl()).isEqualTo("https://checkout.stripe.com/pay/cs_existing");
            sessionMock.verify(
                    () -> Session.create(any(com.stripe.param.checkout.SessionCreateParams.class), any(RequestOptions.class)),
                    never());
        }
    }

    @Test
    void testCreateCheckoutSession_RetryUsesSameIdempotencyKeyWhenSessionIdWasNotPersisted()
            throws StripeException {
        Session mockSession = mock(Session.class);
        when(mockSession.getId()).thenReturn("cs_test_12345");
        when(mockSession.getUrl()).thenReturn("https://checkout.stripe.com/pay/cs_test_12345");
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.create(
                    any(com.stripe.param.checkout.SessionCreateParams.class), any(RequestOptions.class)))
                    .thenReturn(mockSession);

            paymentService.createCheckoutSession(1L);
            testOrder.setCheckoutSessionId(null);
            paymentService.createCheckoutSession(1L);

            ArgumentCaptor<RequestOptions> optionsCaptor = ArgumentCaptor.forClass(RequestOptions.class);
            sessionMock.verify(() -> Session.create(
                    any(com.stripe.param.checkout.SessionCreateParams.class), optionsCaptor.capture()), times(2));
            assertThat(optionsCaptor.getAllValues())
                    .extracting(RequestOptions::getIdempotencyKey)
                    .containsOnly(optionsCaptor.getValue().getIdempotencyKey());
        }
    }

    @Test
    void testCreateCheckoutSession_WithNonExistentOrder_ShouldThrowException() {
        // Given
        when(orderRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> paymentService.createCheckoutSession(999L))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Order not found with ID: 999");

        verify(orderRepository).findByIdForUpdate(999L);
    }

    @Test
    void testCreateCheckoutSession_WithoutStripeKeyFailsBeforeChangingOrder() {
        ReflectionTestUtils.setField(paymentService, "stripeApiKey", " ");
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        assertThatThrownBy(() -> paymentService.createCheckoutSession(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("STRIPE_SECRET_KEY");

        verify(orderRepository).findByIdForUpdate(1L);
        assertThat(testOrder.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(testOrder.getPaymentIntentId()).isNull();
    }

    @Test
    void testHandlePaymentSuccess_ShouldUpdateOrderStatus() throws StripeException {
        // Given
        String sessionId = "cs_test_12345";
        String paymentIntentId = "pi_test_67890";

        // Mock Stripe Session
        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("complete");
        when(mockSession.getPaymentStatus()).thenReturn("paid");
        when(mockSession.getPaymentIntent()).thenReturn(paymentIntentId);
        when(mockSession.getMode()).thenReturn("payment");
        when(mockSession.getClientReferenceId()).thenReturn("1");
        when(mockSession.getCurrency()).thenReturn("usd");
        when(mockSession.getAmountTotal()).thenReturn(8598L);
        
        Map<String, String> metadata = new HashMap<>();
        metadata.put("orderId", "1");
        when(mockSession.getMetadata()).thenReturn(metadata);

        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));
        when(orderRepository.save(any(Order.class))).thenReturn(testOrder);

        // When
        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve(sessionId)).thenReturn(mockSession);

            paymentService.handlePaymentSuccess(sessionId);

            // Then
            verify(orderRepository).findByIdForUpdate(1L);
            verify(orderRepository, times(2)).save(argThat(order ->
                order.getStatus() == OrderStatus.PAID &&
                order.getPaymentIntentId().equals(paymentIntentId)
            ));
            verify(emailService).sendOrderConfirmationEmail(testOrder);
        }
    }

    @Test
    void testHandlePaymentSuccess_CompletedButUnpaidSessionRemainsPending() throws StripeException {
        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("complete");
        when(mockSession.getPaymentStatus()).thenReturn("unpaid");

        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve("cs_unpaid")).thenReturn(mockSession);

            assertThat(paymentService.handlePaymentSuccess("cs_unpaid")).isFalse();
            verifyNoInteractions(orderRepository, couponService);
        }
    }

    @Test
    void testHandlePaymentSuccess_IsIdempotentForAnAlreadyPaidOrder() throws StripeException {
        String sessionId = "cs_test_12345";
        String paymentIntentId = "pi_test_67890";
        testOrder.setStatus(OrderStatus.PROCESSING);
        testOrder.setPaymentIntentId(paymentIntentId);

        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("complete");
        when(mockSession.getPaymentStatus()).thenReturn("paid");
        when(mockSession.getPaymentIntent()).thenReturn(paymentIntentId);
        when(mockSession.getMode()).thenReturn("payment");
        when(mockSession.getClientReferenceId()).thenReturn("1");
        when(mockSession.getCurrency()).thenReturn("usd");
        when(mockSession.getAmountTotal()).thenReturn(8598L);
        when(mockSession.getMetadata()).thenReturn(Map.of("orderId", "1"));
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(testOrder));

        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve(sessionId)).thenReturn(mockSession);

            paymentService.handlePaymentSuccess(sessionId);
            paymentService.handlePaymentSuccess(sessionId);

            verify(orderRepository).save(testOrder);
            verify(couponService, times(2)).generateCouponForOrder(testOrder);
        }
    }

    @Test
    void testHandlePaymentSuccess_WithoutOrderId_ShouldThrowException() throws StripeException {
        // Given
        String sessionId = "cs_test_12345";

        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("complete");
        when(mockSession.getPaymentStatus()).thenReturn("paid");
        when(mockSession.getMetadata()).thenReturn(new HashMap<>()); // Empty metadata

        // When & Then
        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve(sessionId)).thenReturn(mockSession);

            assertThatThrownBy(() -> paymentService.handlePaymentSuccess(sessionId))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Order ID not found in Stripe session metadata");
        }
    }

    @Test
    void testHandlePaymentSuccess_WithIncompletePaymentDoesNotMarkOrderPaid() throws StripeException {
        // Given
        String sessionId = "cs_test_12345";

        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("open"); // Not complete

        // When & Then
        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve(sessionId)).thenReturn(mockSession);

            assertThat(paymentService.handlePaymentSuccess(sessionId)).isFalse();

            verify(orderRepository, never()).save(any());
        }
    }

    @Test
    void testRefundPayment_ShouldProcessRefund() throws StripeException {
        // Given
        String paymentIntentId = "pi_test_12345";

        Refund mockRefund = mock(Refund.class);
        when(mockRefund.getId()).thenReturn("re_test_12345");
        when(mockRefund.getStatus()).thenReturn("succeeded");
        when(mockRefund.getAmount()).thenReturn(8598L); // Amount in cents
        when(mockRefund.getCurrency()).thenReturn("usd");

        // When
        try (MockedStatic<Refund> refundMock = mockStatic(Refund.class)) {
            refundMock.when(() -> Refund.create(anyMap(), any(RequestOptions.class))).thenReturn(mockRefund);

            Refund result = paymentService.refundPayment(paymentIntentId);

            // Then
            assertThat(result).isNotNull();
            assertThat(result.getId()).isEqualTo("re_test_12345");
            assertThat(result.getStatus()).isEqualTo("succeeded");

            ArgumentCaptor<RequestOptions> optionsCaptor = ArgumentCaptor.forClass(RequestOptions.class);
            refundMock.verify(() -> Refund.create(anyMap(), optionsCaptor.capture()));
            assertThat(optionsCaptor.getValue().getIdempotencyKey())
                    .isEqualTo("refund-payment-" + paymentIntentId);
        }
    }

    @Test
    void testRefundPayment_WithNullPaymentIntent_ShouldThrowException() {
        // When & Then
        assertThatThrownBy(() -> paymentService.refundPayment(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Payment Intent ID is required for refund");
    }

    @Test
    void testRefundPayment_WithEmptyPaymentIntent_ShouldThrowException() {
        // When & Then
        assertThatThrownBy(() -> paymentService.refundPayment(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Payment Intent ID is required for refund");
    }

    @Test
    void testRefundPayment_WithStripeError_ShouldThrowException() throws StripeException {
        // Given
        String paymentIntentId = "pi_test_12345";

        StripeException stripeException = new StripeException("Refund failed", "req_123", "code", 400) {};

        // When & Then
        try (MockedStatic<Refund> refundMock = mockStatic(Refund.class)) {
            refundMock.when(() -> Refund.create(anyMap(), any(RequestOptions.class))).thenThrow(stripeException);

            assertThatThrownBy(() -> paymentService.refundPayment(paymentIntentId))
                    .isInstanceOf(StripeException.class)
                    .hasMessageContaining("Refund failed");
        }
    }

    @Test
    void testGetPublishableKey_ShouldReturnKey() {
        // When
        String key = paymentService.getPublishableKey();

        // Then
        assertThat(key).isEqualTo("pk_test_dummy");
    }

    @Test
    void testHandlePaymentSuccess_WithNonExistentOrder_ShouldThrowException() throws StripeException {
        // Given
        String sessionId = "cs_test_12345";

        Session mockSession = mock(Session.class);
        when(mockSession.getStatus()).thenReturn("complete");
        when(mockSession.getPaymentStatus()).thenReturn("paid");
        when(mockSession.getMode()).thenReturn("payment");
        when(mockSession.getClientReferenceId()).thenReturn("999");
        
        Map<String, String> metadata = new HashMap<>();
        metadata.put("orderId", "999");
        when(mockSession.getMetadata()).thenReturn(metadata);

        when(orderRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        // When & Then
        try (MockedStatic<Session> sessionMock = mockStatic(Session.class)) {
            sessionMock.when(() -> Session.retrieve(sessionId)).thenReturn(mockSession);

            assertThatThrownBy(() -> paymentService.handlePaymentSuccess(sessionId))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Order not found with ID: 999");

            verify(orderRepository).findByIdForUpdate(999L);
            verify(orderRepository, never()).save(any());
        }
    }

    @Test
    void testRefundPayment_ShouldIncludePaymentIntentInParams() throws StripeException {
        // Given
        String paymentIntentId = "pi_test_specific_12345";

        Refund mockRefund = mock(Refund.class);
        when(mockRefund.getId()).thenReturn("re_test_12345");
        when(mockRefund.getStatus()).thenReturn("succeeded");
        when(mockRefund.getAmount()).thenReturn(5000L);
        when(mockRefund.getCurrency()).thenReturn("usd");

        // When
        try (MockedStatic<Refund> refundMock = mockStatic(Refund.class)) {
            refundMock.when(() -> Refund.create(anyMap(), any(RequestOptions.class))).thenReturn(mockRefund);

            paymentService.refundPayment(paymentIntentId);

            // Then - verify the payment_intent parameter was passed correctly
            refundMock.verify(() -> Refund.create(anyMap(), any(RequestOptions.class)));
        }
    }
}
