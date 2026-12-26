package com.bookstore.service;

import com.bookstore.model.GiftCard;
import com.bookstore.model.GiftCardStatus;
import com.bookstore.model.Order;
import com.bookstore.repository.GiftCardRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GiftCardServiceTest {

    @Mock
    private GiftCardRepository giftCardRepository;

    @Mock
    private GiftCardCodeService codeService;

    @Mock
    private EmailService emailService;

    @InjectMocks
    private GiftCardService giftCardService;

    @Test
    void reserveForOrderShouldApplyOnlyTheAvailableBalanceAndKeepStripeMinimum() {
        GiftCard card = activeGiftCard(new BigDecimal("39.75"));
        Order order = orderDue(new BigDecimal("40.00"));
        when(codeService.hash("BOOK-CODE")).thenReturn("code-hash");
        when(giftCardRepository.findByCodeHashForUpdate("code-hash")).thenReturn(Optional.of(card));

        giftCardService.reserveForOrder(order, "BOOK-CODE");

        assertThat(order.getGiftCard()).isSameAs(card);
        assertThat(order.getGiftCardAmount()).isEqualByComparingTo("39.50");
        assertThat(card.getBalance()).isEqualByComparingTo("0.25");
        verify(giftCardRepository).save(card);
    }

    @Test
    void releaseOrderReservationShouldReturnReservedBalance() {
        GiftCard card = activeGiftCard(new BigDecimal("60.50"));
        Order order = orderDue(new BigDecimal("40.00"));
        order.setGiftCard(card);
        order.setGiftCardAmount(new BigDecimal("39.50"));
        when(giftCardRepository.findByIdForUpdate(17L)).thenReturn(Optional.of(card));

        giftCardService.releaseOrderReservation(order);

        assertThat(card.getBalance()).isEqualByComparingTo("100.00");
        assertThat(order.getGiftCard()).isNull();
        assertThat(order.getGiftCardAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        verify(giftCardRepository).save(card);
    }

    @Test
    void reserveForOrderShouldRejectAnOrderBelowStripeMinimum() {
        GiftCard card = activeGiftCard(new BigDecimal("0.25"));
        Order order = orderDue(new BigDecimal("0.50"));
        when(codeService.hash("BOOK-CODE")).thenReturn("code-hash");
        when(giftCardRepository.findByCodeHashForUpdate("code-hash")).thenReturn(Optional.of(card));

        assertThatThrownBy(() -> giftCardService.reserveForOrder(order, "BOOK-CODE"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cover the full order");
        assertThat(card.getBalance()).isEqualByComparingTo("0.25");
    }

    @Test
    void reserveForOrderShouldAllowGiftCardToCoverTheFullOrder() {
        GiftCard card = activeGiftCard(new BigDecimal("40.00"));
        Order order = orderDue(new BigDecimal("40.00"));
        when(codeService.hash("BOOK-CODE")).thenReturn("code-hash");
        when(giftCardRepository.findByCodeHashForUpdate("code-hash")).thenReturn(Optional.of(card));

        giftCardService.reserveForOrder(order, "BOOK-CODE");

        assertThat(order.getGiftCardAmount()).isEqualByComparingTo("40.00");
        assertThat(card.getBalance()).isEqualByComparingTo("0.00");
        assertThat(card.getStatus()).isEqualTo(GiftCardStatus.USED);
    }

    @Test
    void releaseOrderReservationShouldReactivateADepletedGiftCard() {
        GiftCard card = activeGiftCard(BigDecimal.ZERO);
        card.setStatus(GiftCardStatus.USED);
        Order order = orderDue(new BigDecimal("40.00"));
        order.setGiftCard(card);
        order.setGiftCardAmount(new BigDecimal("40.00"));
        when(giftCardRepository.findByIdForUpdate(17L)).thenReturn(Optional.of(card));

        giftCardService.releaseOrderReservation(order);

        assertThat(card.getBalance()).isEqualByComparingTo("40.00");
        assertThat(card.getStatus()).isEqualTo(GiftCardStatus.ACTIVE);
    }

    @Test
    void refundOrderCreditShouldReactivateADepletedGiftCard() {
        GiftCard card = activeGiftCard(BigDecimal.ZERO);
        card.setStatus(GiftCardStatus.USED);
        Order order = orderDue(new BigDecimal("40.00"));
        order.setGiftCard(card);
        order.setGiftCardAmount(new BigDecimal("40.00"));
        when(giftCardRepository.findByIdForUpdate(17L)).thenReturn(Optional.of(card));

        giftCardService.refundOrderCredit(order);

        assertThat(card.getBalance()).isEqualByComparingTo("40.00");
        assertThat(card.getStatus()).isEqualTo(GiftCardStatus.ACTIVE);
    }

    private GiftCard activeGiftCard(BigDecimal balance) {
        GiftCard card = new GiftCard();
        card.setId(17L);
        card.setStatus(GiftCardStatus.ACTIVE);
        card.setBalance(balance);
        return card;
    }

    private Order orderDue(BigDecimal amount) {
        Order order = new Order();
        order.setTotalAmount(amount);
        return order;
    }
}
