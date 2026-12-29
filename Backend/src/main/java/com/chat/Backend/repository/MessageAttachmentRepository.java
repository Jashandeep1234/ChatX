package com.chat.Backend.repository;

import com.chat.Backend.entity.MessageAttachment;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface MessageAttachmentRepository extends JpaRepository<MessageAttachment, UUID> {
    List<MessageAttachment> findByMessageId(UUID messageId);
    List<MessageAttachment> findByMessageIdIn(Collection<UUID> messageIds);
    List<MessageAttachment> findByIdIn(List<UUID> ids);

    @Query("SELECT a.id FROM MessageAttachment a WHERE a.message IS NULL " +
           "AND a.createdAt < :cutoff ORDER BY a.id")
    List<UUID> findOrphanIds(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM MessageAttachment a WHERE a.id IN :ids")
    int deleteByIdIn(@Param("ids") Collection<UUID> ids);
}
