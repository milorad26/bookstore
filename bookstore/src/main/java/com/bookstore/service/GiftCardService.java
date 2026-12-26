package com.bookstore.service;

import com.bookstore.dto.GiftCardBalanceResponse;
import com.bookstore.dto.GiftCardCheckoutResponse;
import com.bookstore.dto.GiftCardPaymentStatusResponse;
import com.bookstore.dto.GiftCardPurchaseRequest;
import com.bookstore.model.GiftCard;
import com.bookstore.model.GiftCardStatus;
import com.bookstore.model.Order;
import com.bookstore.model.User;
import com.bookstore.repository.GiftCardRepository;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class GiftCardService {

    private static final Set<BigDecimal> PRESET_AMOUNTS = Set.of(
            new BigDecimal("10.00"),
            new BigDecimal("25.00"),
            new BigDecimal("50.00"),
            new BigDecimal("100.00"));
    private static final BigDecimal STRIPE_MINIMUM_CHARGE = new BigDecimal("0.50");

    private final GiftCardRepository giftCardRepository;
    private final GiftCardCodeService codeService;
    private final EmailService emailService;

    @Value("${stripe.api-key}")
    private String stripeApiKey;

    @Value("${stripe.webhook-secret:}")
    private String stripeWebhookSecret;

    @Value("${app.frontend.url}")
    private String frontendUrl;

    @Transactional(rollbackFor = StripeException.class)
    public GiftCardCheckoutResponse createPurchase(User purchaser, GiftCardPurchaseRequest request)
            throws StripeException {
        if (stripeApiKey == null || stripeApiKey.isBlank()) {
            throw new IllegalStateException("Stripe is not configured. Set STRIPE_SECRET_KEY and restart the application.");
        }
        if (request.amount() == null
                || PRESET_AMOUNTS.stream().noneMatch(amount -> amount.compareTo(request.amount()) == 0)) {
            throw new IllegalArgumentException("Select one of the available gift card amounts: $10, $25, $50, or $100.");
        }

        String code = codeService.generateCode();
        GiftCard giftCard = new GiftCard();
        giftCard.setPurchaser(purchaser);
        giftCard.setRecipientEmail(request.recipientEmail().trim());
        giftCard.setRecipientName(request.recipientName() == null ? null : request.recipientName().trim());
        giftCard.setMessage(request.message() == null ? null : request.message().trim());
        giftCard.setAmount(request.amount().setScale(2, RoundingMode.HALF_UP));
        giftCard.setBalance(giftCard.getAmount());
        giftCard.setCodeHash(codeService.hash(code));
        giftCard.setEncryptedCode(codeService.encrypt(code));
        GiftCard savedCard = giftCardRepository.save(giftCard);

        SessionCreateParams params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setClientReferenceId(savedCard.getId().toString())
                .setSuccessUrl(frontendUrl + "/gift-cards?purchase_id=" + savedCard.getId()
                        + "&session_id={CHECKOUT_SESSION_ID}")
                .setCancelUrl(frontendUrl + "/gift-cards?cancelled=true")
                .addLineItem(SessionCreateParams.LineItem.builder()
                        .setQuantity(1L)
                        .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                                .setCurrency("usd")
                                .setUnitAmount(savedCard.getAmount().movePointRight(2).longValueExact())
                                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                        .setName("Virtual Bookstore Gift Card")
                                        .setDescription("Digital gift card delivered by email")
                                        .build())
                                .build())
                        .build())
                .putMetadata("giftCardPurchaseId", savedCard.getId().toString())
                .build();

        Session session = Session.create(params, RequestOptions.builder()
                .setApiKey(stripeApiKey)
                .setIdempotencyKey("gift-card-purchase-" + savedCard.getId())
                .build());
        savedCard.setStripeSessionId(session.getId());
        giftCardRepository.save(savedCard);
        return new GiftCardCheckoutResponse(savedCard.getId(), session.getUrl());
    }

    @Transactional
    public GiftCardPaymentStatusResponse completePurchase(Long purchaseId, String sessionId)
            throws StripeException {
        if (stripeApiKey == null || stripeApiKey.isBlank()) {
            throw new IllegalStateException("Stripe is not configured.");
        }
        Session session = Session.retrieve(sessionId, RequestOptions.builder().setApiKey(stripeApiKey).build());
        GiftCard giftCard = giftCardRepository.findByIdForUpdate(purchaseId)
                .orElseThrow(() -> new IllegalArgumentException("Gift card purchase was not found."));
        validatePaidSession(session, giftCard, purchaseId);

        if (giftCard.getStatus() == GiftCardStatus.PENDING_PAYMENT) {
            giftCard.setStatus(GiftCardStatus.ACTIVE);
        }
        if (!giftCard.isDeliveryEmailSent()) {
            try {
                deliverGiftCard(giftCard);
            } catch (RuntimeException e) {
                log.warn("Gift card {} is paid, but its delivery email will be retried: {}",
                        giftCard.getId(), e.getMessage());
            }
        }
        return new GiftCardPaymentStatusResponse(
                giftCard.isDeliveryEmailSent() ? "success" : "delivery_pending");
    }

    @Transactional(readOnly = true)
    public GiftCardBalanceResponse validateCode(String code) {
        GiftCard giftCard = giftCardRepository.findByCodeHash(codeService.hash(code))
                .orElseThrow(() -> new IllegalArgumentException("Gift card code is invalid."));
        if (giftCard.getStatus() != GiftCardStatus.ACTIVE || giftCard.getBalance().signum() <= 0) {
            throw new IllegalArgumentException("This gift card is not active or has no remaining balance.");
        }
        return new GiftCardBalanceResponse(giftCard.getBalance());
    }

    @Transactional
    public void reserveForOrder(Order order, String code) {
        if (code == null || code.isBlank()) {
            order.setGiftCard(null);
            order.setGiftCardAmount(BigDecimal.ZERO);
            return;
        }
        GiftCard giftCard = giftCardRepository.findByCodeHashForUpdate(codeService.hash(code))
                .orElseThrow(() -> new IllegalArgumentException("Gift card code is invalid."));
        if (giftCard.getStatus() != GiftCardStatus.ACTIVE || giftCard.getBalance().signum() <= 0) {
            throw new IllegalArgumentException("This gift card is not active or has no remaining balance.");
        }
        BigDecimal orderDue = order.getTotalAmount();
        if (orderDue.signum() <= 0) {
            throw new IllegalArgumentException("There is no remaining order balance to pay with a gift card.");
        }
        BigDecimal maximumCredit;
        if (giftCard.getBalance().compareTo(orderDue) >= 0) {
            maximumCredit = orderDue;
        } else {
            maximumCredit = orderDue.subtract(STRIPE_MINIMUM_CHARGE);
            if (maximumCredit.signum() <= 0) {
                throw new IllegalArgumentException(
                        "The gift card must cover the full order when the remaining balance is below $0.50.");
            }
        }
        BigDecimal credit = giftCard.getBalance().min(maximumCredit).setScale(2, RoundingMode.DOWN);
        giftCard.setBalance(giftCard.getBalance().subtract(credit));
        updateBalanceStatus(giftCard);
        giftCardRepository.save(giftCard);
        order.setGiftCard(giftCard);
        order.setGiftCardAmount(credit);
    }

    @Transactional
    public void releaseOrderReservation(Order order) {
        if (order.getGiftCard() == null || order.getGiftCardAmount() == null
                || order.getGiftCardAmount().signum() <= 0) {
            return;
        }
        GiftCard giftCard = giftCardRepository.findByIdForUpdate(order.getGiftCard().getId())
                .orElseThrow(() -> new IllegalStateException("Gift card for order " + order.getId() + " no longer exists."));
        giftCard.setBalance(giftCard.getBalance().add(order.getGiftCardAmount()));
        updateBalanceStatus(giftCard);
        giftCardRepository.save(giftCard);
        order.setGiftCard(null);
        order.setGiftCardAmount(BigDecimal.ZERO);
    }

    @Transactional
    public void refundOrderCredit(Order order) {
        if (order.getGiftCard() == null || order.getGiftCardAmount() == null
                || order.getGiftCardAmount().signum() <= 0) {
            return;
        }
        GiftCard giftCard = giftCardRepository.findByIdForUpdate(order.getGiftCard().getId())
                .orElseThrow(() -> new IllegalStateException("Gift card for order " + order.getId() + " no longer exists."));
        giftCard.setBalance(giftCard.getBalance().add(order.getGiftCardAmount()));
        updateBalanceStatus(giftCard);
        giftCardRepository.save(giftCard);
    }

    @Transactional(readOnly = true)
    public boolean matchesCode(Order order, String code) {
        return (order.getGiftCard() == null && (code == null || code.isBlank()))
                || (order.getGiftCard() != null && code != null
                && order.getGiftCard().getCodeHash().equals(codeService.hash(code)));
    }

    @Transactional
    public int retryPendingDeliveryEmails() {
        List<GiftCard> cards = giftCardRepository.findByStatusInAndDeliveryEmailSentFalse(
                List.of(GiftCardStatus.ACTIVE, GiftCardStatus.USED), PageRequest.of(0, 50));
        int sentCount = 0;
        for (GiftCard card : cards) {
            try {
                GiftCard lockedCard = giftCardRepository.findByIdForUpdate(card.getId())
                        .orElseThrow(() -> new IllegalStateException("Gift card no longer exists."));
                if ((lockedCard.getStatus() == GiftCardStatus.ACTIVE
                        || lockedCard.getStatus() == GiftCardStatus.USED)
                        && !lockedCard.isDeliveryEmailSent()) {
                    deliverGiftCard(lockedCard);
                    sentCount++;
                }
            } catch (RuntimeException e) {
                log.warn("Gift card {} is active but its delivery email could not be sent: {}",
                        card.getId(), e.getMessage());
            }
        }
        return sentCount;
    }

    public String getStripeWebhookSecret() {
        return stripeWebhookSecret;
    }

    private void validatePaidSession(Session session, GiftCard giftCard, Long purchaseId) {
        if (session == null || !"complete".equals(session.getStatus())
                || !"paid".equals(session.getPaymentStatus())) {
            throw new IllegalStateException("Stripe has not confirmed payment for this gift card.");
        }
        String metadataId = session.getMetadata() == null ? null : session.getMetadata().get("giftCardPurchaseId");
        if (!"payment".equals(session.getMode())
                || !purchaseId.toString().equals(metadataId)
                || !purchaseId.toString().equals(session.getClientReferenceId())
                || !session.getId().equals(giftCard.getStripeSessionId())
                || !"usd".equalsIgnoreCase(session.getCurrency())
                || session.getAmountTotal() == null
                || session.getAmountTotal() != giftCard.getAmount().movePointRight(2).longValueExact()) {
            throw new IllegalArgumentException("Stripe checkout session does not match this gift card purchase.");
        }
    }

    private void deliverGiftCard(GiftCard giftCard) {
        emailService.sendGiftCardEmail(
                giftCard.getRecipientEmail(),
                giftCard.getRecipientName(),
                giftCard.getMessage(),
                giftCard.getAmount(),
                codeService.decrypt(giftCard.getEncryptedCode()));
        giftCard.setDeliveryEmailSent(true);
        giftCardRepository.save(giftCard);
    }

    private void updateBalanceStatus(GiftCard giftCard) {
        if (giftCard.getBalance().signum() <= 0) {
            giftCard.setBalance(BigDecimal.ZERO);
            giftCard.setStatus(GiftCardStatus.USED);
        } else if (giftCard.getStatus() == GiftCardStatus.USED) {
            giftCard.setStatus(GiftCardStatus.ACTIVE);
        }
    }
}
