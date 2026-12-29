package com.chat.Backend.repository;

import com.chat.Backend.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RefreshToken r WHERE r.tokenHash = :hash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("hash") String hash);

    List<RefreshToken> findAllByUserId(UUID userId);

    void deleteAllByUserId(UUID userId);

    @Query("SELECT r.id FROM RefreshToken r WHERE r.expiresAt < :cutoff ORDER BY r.id")
    List<UUID> findExpiredIds(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Query("SELECT r.id FROM RefreshToken r WHERE r.revoked = true AND r.revokedAt IS NOT NULL " +
           "AND r.revokedAt < :cutoff ORDER BY r.id")
    List<UUID> findRevokedIds(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM RefreshToken r WHERE r.id IN :ids")
    int deleteByIdIn(@Param("ids") Collection<UUID> ids);
}
