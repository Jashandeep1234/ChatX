package com.chat.Backend.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record CreateGroupRequest(
        @NotBlank(message = "name is required") @Size(min = 3, max = 255, message = "name must be 3-255 chars") String name,
        @Size(max = 500, message = "too many members") List<UUID> memberIds) {
}
