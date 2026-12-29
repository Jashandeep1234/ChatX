package com.chat.Backend.service;

import com.chat.Backend.dto.request.AddMembersRequest;
import com.chat.Backend.dto.request.CreateDirectRequest;
import com.chat.Backend.dto.request.CreateGroupRequest;
import com.chat.Backend.dto.request.UpdateGroupRequest;
import com.chat.Backend.dto.request.UpdateRoleRequest;
import com.chat.Backend.dto.response.AttachmentResponse;
import com.chat.Backend.dto.response.ConversationResponse;
import com.chat.Backend.dto.response.MemberResponse;
import com.chat.Backend.dto.response.MessageResponse;
import com.chat.Backend.entity.Conversation;
import com.chat.Backend.entity.ConversationMember;
import com.chat.Backend.entity.ConversationType;
import com.chat.Backend.entity.MemberRole;
import com.chat.Backend.entity.Message;
import com.chat.Backend.entity.MessageAttachment;
import com.chat.Backend.entity.MessageStatus;
import com.chat.Backend.entity.MessageType;
import com.chat.Backend.entity.User;
import com.chat.Backend.exception.BadRequestException;
import com.chat.Backend.exception.ForbiddenException;
import com.chat.Backend.exception.ResourceNotFoundException;
import com.chat.Backend.mapper.ChatMapper;
import com.chat.Backend.repository.ConversationMemberRepository;
import com.chat.Backend.repository.ConversationRepository;
import com.chat.Backend.repository.MessageAttachmentRepository;
import com.chat.Backend.repository.MessageRepository;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.websocket.WsEvent;
import com.chat.Backend.websocket.WsEventType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ConversationService {

    private static final int MAX_GROUP_MEMBERS = 500;

    private final ConversationRepository conversations;
    private final ConversationMemberRepository members;
    private final UserRepository users;
    private final MessageRepository messages;
    private final MessageAttachmentRepository attachments;
    private final ChatMapper chatMapper;
    private final PresenceService presence;
    private final ChatCache cache;

    // ---------- queries ----------

    @Transactional(readOnly = true)
    public List<ConversationResponse> listMine(UUID userId) {
        List<ConversationMember> mine = members.findByUserId(userId);
        if (mine.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = mine.stream().map(m -> m.getConversation().getId()).distinct().toList();
        Map<UUID, List<ConversationMember>> byConversation = members.findByConversationIdIn(ids).stream()
                .collect(Collectors.groupingBy(m -> m.getConversation().getId()));
        Map<UUID, Message> latest = new HashMap<>();
        for (Message m : messages.findLatestByConversationIds(ids)) {
            latest.merge(m.getConversation().getId(), m, ConversationService::newerMessage);
        }
        List<UUID> lastIds = latest.values().stream().map(Message::getId).toList();
        Map<UUID, List<MessageAttachment>> attachmentsByMessage = lastIds.isEmpty() ? Map.of()
                : attachments.findByMessageIdIn(lastIds).stream()
                        .collect(Collectors.groupingBy(a -> a.getMessage().getId()));
        Map<UUID, Long> unreadByConversation = new HashMap<>();
        for (Object[] row : messages.countUnreadForConversations(ids, userId)) {
            unreadByConversation.put((UUID) row[0], ((Number) row[1]).longValue());
        }

        List<ConversationResponse> out = new ArrayList<>(mine.size());
        Set<UUID> seen = new HashSet<>();
        for (ConversationMember mineMember : mine) {
            Conversation conv = mineMember.getConversation();
            if (!seen.add(conv.getId())) {
                continue;
            }
            Message last = latest.get(conv.getId());
            MessageResponse lastDto = last == null ? null
                    : toMessageDto(last, attachmentsByMessage.getOrDefault(last.getId(), List.of()));
            List<MemberResponse> memberDtos = byConversation.getOrDefault(conv.getId(), List.of()).stream()
                    .map(chatMapper::toMemberResponse).toList();
            out.add(new ConversationResponse(conv.getId(), conv.getType(), conv.getName(), conv.getAvatarUrl(),
                    memberDtos, lastDto, unreadByConversation.getOrDefault(conv.getId(), 0L), conv.getUpdatedAt()));
        }
        out.sort(Comparator.comparing(ConversationResponse::updatedAt,
                Comparator.nullsLast(Comparator.naturalOrder())).reversed());
        return out;
    }

    private static Message newerMessage(Message a, Message b) {
        int cmp = Comparator.comparing(Message::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Message::getId, Comparator.nullsFirst(Comparator.naturalOrder()))
                .compare(a, b);
        return cmp >= 0 ? a : b;
    }

    @Transactional(readOnly = true)
    public ConversationResponse get(UUID userId, UUID conversationId) {
        requireMember(conversationId, userId);
        return toResponse(conversationId, userId);
    }

    // ---------- 1:1 ----------

    @Transactional
    public ConversationResponse createDirect(UUID callerId, CreateDirectRequest req) {
        if (callerId.equals(req.userId())) {
            throw new BadRequestException("Cannot create a direct chat with yourself");
        }
        User caller = getUser(callerId);
        User other = getUser(req.userId());

        String key = Conversation.directKeyFor(callerId, other.getId());
        Conversation existing = conversations.findByDirectKey(key).orElse(null);
        if (existing != null) {
            return toResponse(existing.getId(), callerId);
        }

        Conversation conv = conversations.save(Conversation.builder()
                .type(ConversationType.ONE_TO_ONE)
                .directKey(key)
                .createdBy(caller)
                .build());
        members.save(ConversationMember.builder().conversation(conv).user(caller).role(MemberRole.MEMBER).build());
        members.save(ConversationMember.builder().conversation(conv).user(other).role(MemberRole.MEMBER).build());
        cache.evictMembership(conv.getId());
        presence.sendToUser(other.getId(), memberEvent(WsEventType.MEMBER_ADDED, conv.getId(), callerId));
        return toResponse(conv.getId(), callerId);
    }

    // ---------- group ----------

    @Transactional
    public ConversationResponse createGroup(UUID callerId, CreateGroupRequest req) {
        String name = req.name() == null ? "" : req.name().trim();
        if (name.length() < 3) {
            throw new BadRequestException("Group name must be at least 3 characters");
        }
        User caller = getUser(callerId);
        Set<UUID> ids = new LinkedHashSet<>(req.memberIds() == null ? List.of() : req.memberIds());
        ids.remove(null);
        ids.remove(callerId);
        if (ids.size() + 1 > MAX_GROUP_MEMBERS) {
            throw new BadRequestException("Group can have at most " + MAX_GROUP_MEMBERS + " members");
        }
        Map<UUID, User> invited = loadUsers(ids);

        Conversation conv = conversations.save(Conversation.builder()
                .type(ConversationType.GROUP)
                .name(name)
                .createdBy(caller)
                .build());
        members.save(ConversationMember.builder().conversation(conv).user(caller).role(MemberRole.ADMIN).build());
        for (UUID id : ids) {
            members.save(ConversationMember.builder().conversation(conv).user(invited.get(id)).role(MemberRole.MEMBER).build());
        }
        cache.evictMembership(conv.getId());
        systemMessage(conv, caller, caller.getName() + " created the group");
        for (UUID id : ids) {
            presence.sendToUser(id, memberEvent(WsEventType.MEMBER_ADDED, conv.getId(), callerId));
        }
        return toResponse(conv.getId(), callerId);
    }

    @Transactional
    public ConversationResponse updateGroup(UUID callerId, UUID conversationId, UpdateGroupRequest req) {
        Conversation conv = getConversation(conversationId);
        requireType(conv, ConversationType.GROUP);
        ConversationMember self = requireMember(conversationId, callerId);
        requireAdmin(self);

        boolean renamed = false;
        if (req.name() != null && !req.name().isBlank() && !req.name().trim().equals(conv.getName())) {
            conv.setName(req.name().trim());
            renamed = true;
        }
        if (req.avatarUrl() != null) {
            conv.setAvatarUrl(req.avatarUrl().isBlank() ? null : req.avatarUrl().trim());
        }
        conversations.save(conv);
        cache.evictConversation(conversationId);
        if (renamed) {
            systemMessage(conv, getUser(callerId),
                    self.getUser().getName() + " renamed the group to \"" + conv.getName() + "\"");
        }
        presence.sendToConversation(conversationId,
                memberEvent(WsEventType.GROUP_UPDATED, conversationId, callerId));
        return toResponse(conversationId, callerId);
    }

    @Transactional
    public ConversationResponse addMembers(UUID callerId, UUID conversationId, AddMembersRequest req) {
        Conversation conv = getConversation(conversationId);
        requireType(conv, ConversationType.GROUP);
        ConversationMember self = requireMember(conversationId, callerId);
        requireAdmin(self);

        List<String> addedNames = new ArrayList<>();
        List<UUID> addedIds = new ArrayList<>();
        Set<UUID> existingIds = new LinkedHashSet<>(members.findUserIdsByConversationId(conversationId));
        Set<UUID> ids = new LinkedHashSet<>(req.memberIds());
        ids.remove(null);
        ids.removeAll(existingIds);
        if (existingIds.size() + ids.size() > MAX_GROUP_MEMBERS) {
            throw new BadRequestException("Group can have at most " + MAX_GROUP_MEMBERS + " members");
        }
        Map<UUID, User> toAdd = loadUsers(ids);
        for (UUID id : ids) {
            User u = toAdd.get(id);
            members.save(ConversationMember.builder().conversation(conv).user(u).role(MemberRole.MEMBER).build());
            addedNames.add(u.getName());
            addedIds.add(id);
        }
        if (!addedNames.isEmpty()) {
            cache.evictMembership(conversationId);
            systemMessage(conv, getUser(callerId),
                    self.getUser().getName() + " added " + String.join(", ", addedNames));
            for (UUID id : addedIds) {
                presence.sendToUser(id, memberEvent(WsEventType.MEMBER_ADDED, conversationId, callerId));
            }
            presence.sendToConversation(conversationId,
                    memberEvent(WsEventType.MEMBER_ADDED, conversationId, callerId));
        }
        return toResponse(conversationId, callerId);
    }

    @Transactional
    public void removeMember(UUID callerId, UUID conversationId, UUID targetUserId) {
        Conversation conv = getConversation(conversationId);
        ConversationMember self = requireMember(conversationId, callerId);
        ConversationMember target = members.findByConversationIdAndUserId(conversationId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found"));

        boolean selfLeave = callerId.equals(targetUserId);
        if (conv.getType() == ConversationType.ONE_TO_ONE && !selfLeave) {
            throw new BadRequestException("Cannot remove the other user from a direct chat");
        }
        if (!selfLeave) {
            // Removing someone else requires admin (groups only)
            requireType(conv, ConversationType.GROUP);
            requireAdmin(self);
            systemMessage(conv, getUser(callerId),
                    self.getUser().getName() + " removed " + target.getUser().getName());
        } else {
            if (conv.getType() == ConversationType.GROUP) {
                systemMessage(conv, target.getUser(), target.getUser().getName() + " left");
            }
        }

        boolean targetWasAdmin = target.getRole() == MemberRole.ADMIN;
        members.delete(target);
        cache.evictMembership(conversationId);

        if (conv.getType() == ConversationType.GROUP) {
            long remaining = members.countByConversationId(conversationId);
            if (remaining == 0) {
                conversations.delete(conv);
                presence.sendToUser(targetUserId,
                        memberEvent(WsEventType.MEMBER_REMOVED, conversationId, callerId));
                presence.sendToConversation(conversationId,
                        memberEvent(WsEventType.MEMBER_REMOVED, conversationId, callerId));
                return;
            }
            // Last admin left: promote oldest remaining member
            if (targetWasAdmin && members.countByConversationIdAndRole(conversationId, MemberRole.ADMIN) == 0) {
                members.findFirstByConversationIdOrderByJoinedAtAsc(conversationId).ifPresent(oldest -> {
                    oldest.setRole(MemberRole.ADMIN);
                    members.save(oldest);
                });
            }
        } else {
            // 1:1 leave: delete conversation once someone leaves (keeps model simple)
            if (members.countByConversationId(conversationId) < 2) {
                conversations.delete(conv);
            }
        }
        presence.sendToUser(targetUserId,
                memberEvent(WsEventType.MEMBER_REMOVED, conversationId, callerId));
        presence.sendToConversation(conversationId,
                memberEvent(WsEventType.MEMBER_REMOVED, conversationId, callerId));
    }

    @Transactional
    public ConversationResponse updateRole(UUID callerId, UUID conversationId, UUID targetUserId, UpdateRoleRequest req) {
        Conversation conv = getConversation(conversationId);
        requireType(conv, ConversationType.GROUP);
        ConversationMember self = requireMember(conversationId, callerId);
        requireAdmin(self);
        ConversationMember target = members.findByConversationIdAndUserId(conversationId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Member not found"));

        if (target.getRole() != req.role()) {
            if (target.getRole() == MemberRole.ADMIN && req.role() == MemberRole.MEMBER
                    && members.countByConversationIdAndRole(conversationId, MemberRole.ADMIN) <= 1) {
                throw new BadRequestException("Cannot demote the last admin");
            }
            target.setRole(req.role());
            members.save(target);
            systemMessage(conv, getUser(callerId), self.getUser().getName()
                    + (req.role() == MemberRole.ADMIN ? " promoted " : " demoted ")
                    + target.getUser().getName());
            presence.sendToConversation(conversationId,
                    memberEvent(WsEventType.GROUP_UPDATED, conversationId, callerId));
        }
        return toResponse(conversationId, callerId);
    }

    // ---------- guards (reused by message/file/websocket layers) ----------

    @Transactional(readOnly = true)
    public ConversationMember requireMember(UUID conversationId, UUID userId) {
        return members.findByConversationIdAndUserId(conversationId, userId)
                .orElseThrow(() -> new ForbiddenException("Not a member of this conversation"));
    }

    public void requireAdmin(ConversationMember member) {
        if (member.getRole() != MemberRole.ADMIN) {
            throw new ForbiddenException("Admin role required");
        }
    }

    // ---------- assembly ----------

    @Transactional(readOnly = true)
    public ConversationResponse toResponse(UUID conversationId, UUID viewerId) {
        ChatCache.ConversationMeta conv = cache.conversationMeta(conversationId);
        if (conv == null) {
            throw new ResourceNotFoundException("Conversation not found");
        }
        List<ConversationMember> all = members.findByConversationId(conversationId);
        List<MemberResponse> memberDtos = all.stream().map(chatMapper::toMemberResponse).toList();

        Message last = messages.findFirstByConversationIdOrderByCreatedAtDescIdDesc(conversationId).orElse(null);
        MessageResponse lastDto = last == null ? null : toMessageDto(last);
        long unread = countUnread(conversationId, viewerId);

        return new ConversationResponse(conv.id(), conv.type(), conv.name(), conv.avatarUrl(),
                memberDtos, lastDto, unread, conv.updatedAt());
    }

    public long countUnread(UUID conversationId, UUID viewerId) {
        return cache.unreadCount(conversationId, viewerId, () -> computeUnread(conversationId, viewerId));
    }

    public void evictConversation(UUID conversationId) {
        cache.evictConversation(conversationId);
    }

    private long computeUnread(UUID conversationId, UUID viewerId) {
        ConversationMember self = members.findByConversationIdAndUserId(conversationId, viewerId).orElse(null);
        if (self == null) {
            return 0;
        }
        if (self.getLastReadMessageId() == null) {
            return messages.countUnreadNoCursor(conversationId, viewerId);
        }
        Message lastRead = messages.findById(self.getLastReadMessageId()).orElse(null);
        if (lastRead == null) {
            return messages.countUnreadNoCursor(conversationId, viewerId);
        }
        return messages.countUnread(conversationId, lastRead.getCreatedAt(), viewerId);
    }

    public MessageResponse toMessageDto(Message m) {
        return toMessageDto(m, attachments.findByMessageId(m.getId()));
    }

    /** Batch-loads attachments for a page of messages in a single query. */
    @Transactional(readOnly = true)
    public List<MessageResponse> toMessageDtos(List<Message> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = list.stream().map(Message::getId).toList();
        Map<UUID, List<MessageAttachment>> byMessage = attachments.findByMessageIdIn(ids).stream()
                .collect(Collectors.groupingBy(a -> a.getMessage().getId()));
        return list.stream()
                .map(m -> toMessageDto(m, byMessage.getOrDefault(m.getId(), List.of())))
                .toList();
    }

    private MessageResponse toMessageDto(Message m, List<MessageAttachment> rawAttachments) {
        MessageResponse base = chatMapper.toMessageResponse(m);
        List<AttachmentResponse> atts = rawAttachments.stream()
                .map(chatMapper::toAttachmentResponse).toList();
        String content = m.isDeleted() ? null : base.content();
        return new MessageResponse(base.id(), base.conversationId(), base.senderId(), base.senderName(),
                content, base.messageType(), base.status(), base.replyToId(), atts,
                base.deleted(), base.editedAt(), base.createdAt());
    }

    // ---------- helpers ----------

    private void requireType(Conversation conv, ConversationType type) {
        if (conv.getType() != type) {
            throw new BadRequestException("Operation allowed only on " + type + " conversations");
        }
    }

    private Conversation getConversation(UUID id) {
        return conversations.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation not found"));
    }

    private User getUser(UUID id) {
        return users.findById(id).orElseThrow(() -> new ResourceNotFoundException("User not found: " + id));
    }

    private Map<UUID, User> loadUsers(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<User> found = users.findAllById(ids);
        Map<UUID, User> byId = new HashMap<>();
        for (User u : found) {
            byId.put(u.getId(), u);
        }
        for (UUID id : ids) {
            if (!byId.containsKey(id)) {
                throw new ResourceNotFoundException("User not found: " + id);
            }
        }
        return byId;
    }

    private WsEvent memberEvent(String type, UUID conversationId, UUID actorId) {
        return WsEvent.of(type, conversationId, actorId, Map.of("conversationId", conversationId));
    }

    private void systemMessage(Conversation conv, User actor, String text) {
        messages.save(Message.builder()
                .conversation(conv)
                .sender(actor)
                .content(text)
                .messageType(MessageType.SYSTEM)
                .status(MessageStatus.SENT)
                .build());
        // Touch conversation so list ordering reflects activity
        conv.setUpdatedAt(Instant.now());
        conversations.save(conv);
        cache.evictConversation(conv.getId());
    }

    /** Display names for 1:1 chats fall back to the other member's name. */
    public String displayName(ConversationResponse r, UUID viewerId) {
        if (r.type() == ConversationType.GROUP || r.name() != null) {
            return r.name();
        }
        return r.members().stream().filter(m -> !m.userId().equals(viewerId))
                .map(MemberResponse::name).findFirst().orElse("Direct chat");
    }

    public String memberNames(List<UUID> ids) {
        return ids.stream().map(this::getUser).map(User::getName).collect(Collectors.joining(", "));
    }
}
