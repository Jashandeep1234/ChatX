package com.chat.Backend.service;

import com.chat.Backend.entity.RefreshToken;
import com.chat.Backend.entity.User;
import com.chat.Backend.exception.BadRequestException;
import com.chat.Backend.mapper.UserMapper;
import com.chat.Backend.repository.RefreshTokenRepository;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    GoogleTokenVerifier googleVerifier;
    @Mock
    UserRepository users;
    @Mock
    RefreshTokenRepository refreshTokens;
    @Mock
    JwtService jwtService;
    @Mock
    UserMapper userMapper;
    @Mock
    ChatCache cache;

    @InjectMocks
    AuthService auth;

    private User user;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(auth, "refreshExpiryMs", 604800000L);
        ReflectionTestUtils.setField(auth, "cookieSecure", false);
        user = User.builder().id(UUID.randomUUID()).email("a@b.c").name("A").build();
    }

    private RefreshToken token(String raw, boolean revoked, Instant revokedAt) {
        return RefreshToken.builder()
                .user(user)
                .tokenHash(AuthService.sha256(raw))
                .expiresAt(Instant.now().plusSeconds(600))
                .revoked(revoked)
                .revokedAt(revokedAt)
                .build();
    }

    private void stubIssue() {
        when(jwtService.generateAccessToken(user.getId(), user.getEmail())).thenReturn("access");
        when(userMapper.toResponse(user)).thenReturn(null);
    }

    @Test
    void refreshRotatesActiveTokenAndTimestampsRevocation() {
        String raw = "raw-active";
        RefreshToken rt = token(raw, false, null);
        when(refreshTokens.findByTokenHashForUpdate(AuthService.sha256(raw))).thenReturn(Optional.of(rt));
        stubIssue();

        AuthService.AuthWithRaw result = auth.refresh(raw);

        assertThat(rt.isRevoked()).isTrue();
        assertThat(rt.getRevokedAt()).isNotNull();
        assertThat(result.rawRefresh()).isNotBlank().isNotEqualTo(raw);
        assertThat(result.auth().accessToken()).isEqualTo("access");
        verify(refreshTokens, times(2)).save(any());
    }

    @Test
    void recentlyRevokedTokenWithinGraceIssuesFreshPair() {
        String raw = "raw-raced";
        RefreshToken rt = token(raw, true, Instant.now().minusSeconds(2));
        when(refreshTokens.findByTokenHashForUpdate(AuthService.sha256(raw))).thenReturn(Optional.of(rt));
        stubIssue();

        AuthService.AuthWithRaw result = auth.refresh(raw);

        assertThat(result.rawRefresh()).isNotBlank().isNotEqualTo(raw);
        assertThat(result.auth().accessToken()).isEqualTo("access");
        verify(refreshTokens, times(1)).save(any());
    }

    @Test
    void revokedTokenOutsideGraceIsRejected() {
        String raw = "raw-old";
        RefreshToken rt = token(raw, true, Instant.now().minusSeconds(30));
        when(refreshTokens.findByTokenHashForUpdate(AuthService.sha256(raw))).thenReturn(Optional.of(rt));

        assertThatThrownBy(() -> auth.refresh(raw)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(jwtService);
    }

    @Test
    void loggedOutTokenIsNeverAcceptedDuringGrace() {
        String raw = "raw-logout";
        RefreshToken rt = token(raw, true, null);
        when(refreshTokens.findByTokenHashForUpdate(AuthService.sha256(raw))).thenReturn(Optional.of(rt));

        assertThatThrownBy(() -> auth.refresh(raw)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(jwtService);
    }

    @Test
    void cleanupDeletesExpiredAndOldRevokedTokensInBatches() {
        UUID expiredId = UUID.randomUUID();
        UUID revokedId = UUID.randomUUID();
        when(refreshTokens.findExpiredIds(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(expiredId));
        when(refreshTokens.findRevokedIds(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(revokedId));
        when(refreshTokens.deleteByIdIn(any())).thenReturn(1);

        auth.cleanupRefreshTokens();

        verify(refreshTokens).findExpiredIds(any(Instant.class), any(Pageable.class));
        verify(refreshTokens).findRevokedIds(any(Instant.class), any(Pageable.class));
        verify(refreshTokens).deleteByIdIn(List.of(expiredId));
        verify(refreshTokens).deleteByIdIn(List.of(revokedId));
    }
}
