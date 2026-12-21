package com.bookstore.security;

import com.bookstore.service.TokenRevocationService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class JwtUtilSessionTest {

    private static final String SECRET = "session-test-signing-key-at-least-32-bytes-long";
    private static final long SESSION_DURATION_MILLIS = 15 * 60 * 1000L;

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil(mock(TokenRevocationService.class));
        ReflectionTestUtils.setField(jwtUtil, "secret", SECRET);
        ReflectionTestUtils.setField(jwtUtil, "expiration", SESSION_DURATION_MILLIS);
        ReflectionTestUtils.setField(jwtUtil, "refreshExpiration", 7 * 24 * 60 * 60 * 1000L);
        ReflectionTestUtils.setField(jwtUtil, "issuer", "session-test");
    }

    @Test
    void accessAndRefreshTokensShareTheSameSessionDeadline() {
        Date sessionExpiresAt = new Date((System.currentTimeMillis() + 60_000) / 1000 * 1000);

        String refreshToken = jwtUtil.generateRefreshToken(42L, sessionExpiresAt);
        String accessToken = jwtUtil.generateToken("test-user", 42L, sessionExpiresAt);

        assertEquals(sessionExpiresAt, jwtUtil.extractExpiration(refreshToken));
        assertEquals(sessionExpiresAt, jwtUtil.extractExpiration(accessToken));
    }

    @Test
    void rotatingRefreshTokenPreservesItsOriginalExpiration() {
        Date sessionExpiresAt = new Date((System.currentTimeMillis() + 60_000) / 1000 * 1000);
        String originalToken = jwtUtil.generateRefreshToken(42L, sessionExpiresAt);
        Date originalDeadline = jwtUtil.extractSessionExpiration(originalToken);

        String rotatedToken = jwtUtil.generateRefreshToken(42L, originalDeadline);

        assertEquals(originalDeadline, jwtUtil.extractExpiration(rotatedToken));
        assertEquals(originalDeadline, jwtUtil.extractSessionExpiration(rotatedToken));
    }

    @Test
    void legacySevenDayRefreshTokenWithoutSessionDeadlineIsRejected() {
        Date issuedAt = new Date((System.currentTimeMillis() - 60_000) / 1000 * 1000);
        Date legacyExpiration = new Date(issuedAt.getTime() + 7 * 24 * 60 * 60 * 1000L);
        SecretKey signingKey = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        String legacyToken = Jwts.builder()
                .subject("42")
                .claim("token_type", "refresh")
                .issuer("session-test")
                .issuedAt(issuedAt)
                .expiration(legacyExpiration)
                .signWith(signingKey)
                .compact();

        assertNull(jwtUtil.extractSessionExpiration(legacyToken));
        assertFalse(jwtUtil.isRefreshToken(legacyToken));
    }

    @Test
    void legacyAccessTokenWithoutSessionDeadlineIsRejected() {
        Date issuedAt = new Date();
        SecretKey signingKey = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        String legacyToken = Jwts.builder()
                .subject("42")
                .claim("token_type", "access")
                .issuer("session-test")
                .issuedAt(issuedAt)
                .expiration(new Date(issuedAt.getTime() + SESSION_DURATION_MILLIS))
                .signWith(signingKey)
                .compact();

        assertFalse(jwtUtil.isAccessToken(legacyToken));
    }
}
