package com.chat.Backend.service;

import com.chat.Backend.repository.MessageAttachmentRepository;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.service.storage.StorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FileServiceTest {

    @Mock
    StorageService storage;
    @Mock
    MessageAttachmentRepository attachments;
    @Mock
    RateLimitService rateLimits;
    @Mock
    UserRepository users;

    @InjectMocks
    FileService service;

    @Test
    void cleanupDeletesOrphanedMetadataInBatches() {
        UUID orphan = UUID.randomUUID();
        when(attachments.findOrphanIds(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(orphan));
        when(attachments.deleteByIdIn(any())).thenReturn(1);

        service.cleanupOrphanAttachments();

        verify(attachments).findOrphanIds(any(Instant.class), any(Pageable.class));
        verify(attachments).deleteByIdIn(List.of(orphan));
    }

    @Test
    void cleanupSkipsDeleteWhenNoOrphans() {
        when(attachments.findOrphanIds(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of());

        service.cleanupOrphanAttachments();

        verify(attachments, never()).deleteByIdIn(any());
    }
}
