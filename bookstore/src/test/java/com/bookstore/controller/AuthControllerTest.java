package com.bookstore.controller;

import com.bookstore.dto.ForgotPasswordRequest;
import com.bookstore.dto.RegisterRequest;
import com.bookstore.model.User;
import com.bookstore.security.JwtUtil;
import com.bookstore.security.RefreshTokenCookieService;
import com.bookstore.service.EmailService;
import com.bookstore.service.LoginAttemptService;
import com.bookstore.service.PasswordResetService;
import com.bookstore.service.TurnstileCaptchaService;
import com.bookstore.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authentication.AuthenticationManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailSendException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class AuthControllerTest {

    private UserService userService;
    private JwtUtil jwtUtil;
    private RefreshTokenCookieService refreshTokenCookieService;
    private AuthenticationManager authenticationManager;
    private EmailService emailService;
    private MessageSource messageSource;
    private LoginAttemptService loginAttemptService;
    private PasswordResetService passwordResetService;
    private TurnstileCaptchaService captchaService;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        jwtUtil = mock(JwtUtil.class);
        refreshTokenCookieService = mock(RefreshTokenCookieService.class);
        authenticationManager = mock(AuthenticationManager.class);
        emailService = mock(EmailService.class);
        messageSource = mock(MessageSource.class);
        loginAttemptService = mock(LoginAttemptService.class);
        passwordResetService = mock(PasswordResetService.class);
        captchaService = mock(TurnstileCaptchaService.class);
        controller = new AuthController(
                userService, jwtUtil, refreshTokenCookieService, authenticationManager, emailService, messageSource,
                loginAttemptService, passwordResetService, captchaService);
        ReflectionTestUtils.setField(controller, "frontendUrl", "https://bookstore.example");
        LocaleContextHolder.setLocale(java.util.Locale.ENGLISH);
    }

    @AfterEach
    void clearLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void forgotPasswordReturnsNotFoundForUnknownUsername() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setUsername("  missing-user  ");
        when(userService.findByUsername("missing-user")).thenReturn(Optional.empty());
        when(messageSource.getMessage(
                "auth.password.reset.username.notfound", null, LocaleContextHolder.getLocale()))
                .thenReturn("This username does not exist");

        var response = controller.forgotPassword(request);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("This username does not exist", response.getBody());
        verifyNoInteractions(passwordResetService, emailService);
    }

    @Test
    void rejectsRegistrationWhenCaptchaVerificationFails() {
        RegisterRequest request = new RegisterRequest();
        request.setCaptchaToken("invalid-token");
        doThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "CAPTCHA verification failed"))
                .when(captchaService).verify("invalid-token");

        assertThrows(ResponseStatusException.class, () -> controller.register(request));

        verifyNoInteractions(userService, emailService, jwtUtil);
    }

    @Test
    void refreshRejectsSessionPastItsAbsoluteExpiration() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(refreshTokenCookieService.getRefreshToken(request)).thenReturn(Optional.of("legacy-refresh-token"));
        when(jwtUtil.isRefreshToken("legacy-refresh-token")).thenReturn(true);
        when(jwtUtil.extractSessionExpiration("legacy-refresh-token"))
                .thenReturn(new Date(System.currentTimeMillis() - 1_000));
        when(refreshTokenCookieService.createClearRefreshTokenCookieHeader()).thenReturn("refreshToken=; Max-Age=0");

        var response = controller.refresh(request);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        verify(jwtUtil).revokeTokenOrThrow("legacy-refresh-token");
        verifyNoInteractions(userService);
    }

    @Test
    void forgotPasswordEmailsOneTimeResetLinkForExistingUsernameWithoutReturningToken() {
        User user = new User();
        user.setUsername("known-user");
        user.setEmail("known@example.com");
        user.setFirstName("Known");
        user.setLastName("User");
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setUsername("known-user");
        when(userService.findByUsername("known-user")).thenReturn(Optional.of(user));
        when(passwordResetService.createToken(user)).thenReturn("one-time-token");
        when(messageSource.getMessage(
                "auth.password.reset.success", null, LocaleContextHolder.getLocale()))
                .thenReturn("A one-time password reset link has been sent.");

        var response = controller.forgotPassword(request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("A one-time password reset link has been sent.", response.getBody());
        verify(emailService).sendPasswordResetEmail(
                "known-user",
                "https://bookstore.example/auth/reset-password?token=one-time-token",
                "known@example.com", "Known", "User");
        assertFalse(response.getBody().contains("one-time-token"));
    }

    @Test
    void forgotPasswordReportsDeliveryFailureInsteadOfClaimingSuccess() {
        User user = new User();
        user.setUsername("known-user");
        user.setEmail("known@example.com");
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setUsername("known-user");
        when(userService.findByUsername("known-user")).thenReturn(Optional.of(user));
        when(passwordResetService.createToken(user)).thenReturn("one-time-token");
        doThrow(new MailSendException("mail unavailable"))
                .when(emailService)
                .sendPasswordResetEmail(
                        anyString(), anyString(), anyString(),
                        nullable(String.class), nullable(String.class));
        when(messageSource.getMessage(
                "auth.password.reset.failed", null, LocaleContextHolder.getLocale()))
                .thenReturn("Password reset email could not be sent. Try again later.");

        var response = controller.forgotPassword(request);

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("Password reset email could not be sent. Try again later.", response.getBody());
    }
}
