package com.bookstore.controller;

import com.bookstore.dto.GiftCardBalanceResponse;
import com.bookstore.dto.GiftCardCheckoutResponse;
import com.bookstore.dto.GiftCardCodeRequest;
import com.bookstore.dto.GiftCardPaymentStatusResponse;
import com.bookstore.dto.GiftCardPurchaseRequest;
import com.bookstore.exception.AccessDeniedException;
import com.bookstore.exception.ResourceNotFoundException;
import com.bookstore.security.AuthenticationHelper;
import com.bookstore.service.GiftCardService;
import com.bookstore.service.UserService;
import com.stripe.exception.StripeException;
import com.stripe.model.StripeObject;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.stripe.exception.SignatureVerificationException;

@RestController
@RequestMapping("/api/gift-cards")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Gift cards", description = "Gift card purchases, delivery, and checkout balance validation")
public class GiftCardController {

    private final GiftCardService giftCardService;
    private final AuthenticationHelper authenticationHelper;
    private final UserService userService;

    @PostMapping("/purchases")
    @Operation(summary = "Create a Stripe checkout for a digital gift card")
    public ResponseEntity<GiftCardCheckoutResponse> createPurchase(
            @Valid @RequestBody GiftCardPurchaseRequest request,
            HttpServletRequest httpRequest) throws StripeException {
        Long userId = authenticationHelper.getUserIdFromRequest(httpRequest);
        if (userId == null) {
            throw new AccessDeniedException("Authentication required");
        }
        var purchaser = userService.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Current user not found"));
        return ResponseEntity.ok(giftCardService.createPurchase(purchaser, request));
    }

    @GetMapping("/purchases/{purchaseId}/success")
    @Operation(summary = "Verify Stripe payment and deliver a purchased gift card")
    public ResponseEntity<GiftCardPaymentStatusResponse> completePurchase(
            @PathVariable Long purchaseId,
            @RequestParam("session_id") String sessionId) throws StripeException {
        return ResponseEntity.ok(giftCardService.completePurchase(purchaseId, sessionId));
    }

    @PostMapping("/validate")
    @Operation(summary = "Validate a gift card code and retrieve its remaining balance")
    public ResponseEntity<GiftCardBalanceResponse> validateCode(@Valid @RequestBody GiftCardCodeRequest request) {
        return ResponseEntity.ok(giftCardService.validateCode(request.code()));
    }

    @PostMapping("/webhook")
    @Operation(summary = "Receive Stripe gift card payment events")
    public ResponseEntity<Void> handleStripeWebhook(
            @RequestBody String payload,
            @RequestHeader("Stripe-Signature") String signature) throws StripeException {
        String webhookSecret = giftCardService.getStripeWebhookSecret();
        if (webhookSecret == null || webhookSecret.isBlank()) {
            return ResponseEntity.status(503).build();
        }

        com.stripe.model.Event event;
        try {
            event = Webhook.constructEvent(payload, signature, webhookSecret);
        } catch (SignatureVerificationException e) {
            log.warn("Rejected gift card webhook with an invalid Stripe signature");
            return ResponseEntity.badRequest().build();
        }

        if ("checkout.session.completed".equals(event.getType())
                || "checkout.session.async_payment_succeeded".equals(event.getType())) {
            StripeObject eventObject = event.getDataObjectDeserializer().getObject()
                    .orElseThrow(() -> new IllegalArgumentException("Stripe webhook session payload is invalid."));
            if (eventObject instanceof Session session && session.getMetadata() != null) {
                String purchaseId = session.getMetadata().get("giftCardPurchaseId");
                if (purchaseId != null) {
                    giftCardService.completePurchase(Long.parseLong(purchaseId), session.getId());
                }
            }
        }
        return ResponseEntity.ok().build();
    }
}
