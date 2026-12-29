package com.chat.Backend.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record AddMembersRequest(
        @NotEmpty(message = "memberIds must not be empty")
        @Size(max = 500, message = "too many members") List<UUID> memberIds) {
}
