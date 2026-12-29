package com.chat.Backend.service;

import com.chat.Backend.dto.response.ConversationResponse;
import com.chat.Backend.dto.response.MemberResponse;
import com.chat.Backend.dto.response.MessageResponse;
import com.chat.Backend.entity.Conversation;
import com.chat.Backend.entity.ConversationMember;
import com.chat.Backend.entity.ConversationType;
import com.chat.Backend.entity.MemberRole;
import com.chat.Backend.entity.Message;
import com.chat.Backend.entity.MessageStatus;
import com.chat.Backend.entity.MessageType;
import com.chat.Backend.entity.User;
import com.chat.Backend.exception.ForbiddenException;
import com.chat.Backend.mapper.ChatMapper;
import com.chat.Backend.repository.ConversationMemberRepository;
import com.chat.Backend.repository.ConversationRepository;
import com.chat.Backend.repository.MessageAttachmentRepository;
import com.chat.Backend.repository.MessageRepository;
import com.chat.Backend.repository.UserRepository;
import com.chat.Backend.dto.request.CreateDirectRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConversationServiceTest {

    @Mock
    ConversationRepository conversations;
    @Mock
    ConversationMemberRepository members;
    @Mock
    UserRepository users;
    @Mock
    MessageRepository messages;
    @Mock
    MessageAttachmentRepository attachments;
    @Mock
    ChatMapper chatMapper;
    @Mock
    PresenceService presence;
    @Mock
    ChatCache cache;

    @InjectMocks
    ConversationService service;

    private User user(String name) {
        return User.builder().id(UUID.randomUUID()).googleId("g-" + name)
                .email(name + "@x.y").name(name).build();
    }

    @Test
    void nonMemberIsForbidden() {
        UUID conv = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        when(members.findByConversationIdAndUserId(conv, user)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requireMember(conv, user)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void directKeyIsOrderIndependent() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThat(Conversation.directKeyFor(a, b)).isEqualTo(Conversation.directKeyFor(b, a));
    }

    @Test
    void directChatIsReusedNeverDuplicated() {
        User caller = user("caller");
        User other = user("other");
        Conversation existing = Conversation.builder()
                .id(UUID.randomUUID()).type(ConversationType.ONE_TO_ONE)
                .directKey(Conversation.directKeyFor(caller.getId(), other.getId()))
                .createdBy(caller).build();

        when(users.findById(caller.getId())).thenReturn(Optional.of(caller));
        when(users.findById(other.getId())).thenReturn(Optional.of(other));
        when(conversations.findByDirectKey(any())).thenReturn(Optional.of(existing));
        when(cache.conversationMeta(existing.getId())).thenReturn(new ChatCache.ConversationMeta(
                existing.getId(), existing.getType(), existing.getName(), existing.getAvatarUrl(), existing.getUpdatedAt()));

        ConversationMember m1 = ConversationMember.builder()
                .conversation(existing).user(caller).role(MemberRole.MEMBER).build();
        ConversationMember m2 = ConversationMember.builder()
                .conversation(existing).user(other).role(MemberRole.MEMBER).build();
        when(members.findByConversationId(existing.getId())).thenReturn(List.of(m1, m2));
        when(messages.findFirstByConversationIdOrderByCreatedAtDescIdDesc(existing.getId()))
                .thenReturn(Optional.empty());
        when(chatMapper.toMemberResponse(any())).thenAnswer(inv -> {
            ConversationMember m = inv.getArgument(0);
            return new MemberResponse(m.getUser().getId(), m.getUser().getName(),
                    m.getUser().getEmail(), m.getUser().getEmail(), null, m.getRole(), false);
        });

        ConversationResponse r = service.createDirect(caller.getId(), new CreateDirectRequest(other.getId()));
        assertThat(r.id()).isEqualTo(existing.getId());
        verify(conversations, never()).save(any());
    }

    @Test
    void listMineBatchesQueriesAndPreservesUnreadAndOrdering() {
        User me = user("me");
        Instant t1 = Instant.parse("2026-01-01T00:00:00Z");
        Instant t2 = Instant.parse("2026-01-02T00:00:00Z");
        Conversation c1 = Conversation.builder().id(UUID.randomUUID()).type(ConversationType.GROUP).name("Older").build();
        c1.setUpdatedAt(t1);
        Conversation c2 = Conversation.builder().id(UUID.randomUUID()).type(ConversationType.ONE_TO_ONE).build();
        c2.setUpdatedAt(t2);
        ConversationMember my1 = ConversationMember.builder().conversation(c1).user(me).role(MemberRole.ADMIN).build();
        ConversationMember my2 = ConversationMember.builder().conversation(c2).user(me).role(MemberRole.MEMBER).build();
        Message last1 = Message.builder().id(UUID.randomUUID()).conversation(c1).sender(me)
                .content("one").messageType(MessageType.TEXT).status(MessageStatus.SENT).build();
        last1.setCreatedAt(t1.plusSeconds(300));

        when(members.findByUserId(me.getId())).thenReturn(List.of(my1, my2));
        when(members.findByConversationIdIn(List.of(c1.getId(), c2.getId()))).thenReturn(List.of(my1, my2));
        when(messages.findLatestByConversationIds(List.of(c1.getId(), c2.getId()))).thenReturn(List.of(last1));
        when(attachments.findByMessageIdIn(List.of(last1.getId()))).thenReturn(List.of());
        when(messages.countUnreadForConversations(List.of(c1.getId(), c2.getId()), me.getId()))
                .thenReturn(Collections.singletonList(new Object[]{c1.getId(), 3L}));
        when(chatMapper.toMemberResponse(any())).thenAnswer(inv -> {
            ConversationMember m = inv.getArgument(0);
            return new MemberResponse(m.getUser().getId(), m.getUser().getName(), m.getUser().getEmail(),
                    m.getUser().getEmail(), null, m.getRole(), false);
        });
        when(chatMapper.toMessageResponse(any())).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            return new MessageResponse(m.getId(), m.getConversation().getId(), m.getSender().getId(),
                    m.getSender().getName(), m.getContent(), m.getMessageType(), m.getStatus(), null,
                    List.of(), false, null, m.getCreatedAt());
        });

        List<ConversationResponse> result = service.listMine(me.getId());

        assertThat(result).extracting(ConversationResponse::id).containsExactly(c2.getId(), c1.getId());
        assertThat(result.get(0).unreadCount()).isZero();
        assertThat(result.get(1).unreadCount()).isEqualTo(3L);
        assertThat(result.get(1).lastMessage().content()).isEqualTo("one");
        assertThat(result.get(1).members()).hasSize(1);
        verify(members, never()).findByConversationId(any());
        verify(conversations, never()).findById(any());
        verify(messages, never()).findFirstByConversationIdOrderByCreatedAtDescIdDesc(any());
        verify(messages, never()).countUnreadNoCursor(any(), any());
    }

    @Test
    void listMineSkipsBatchQueriesWhenEmpty() {
        UUID me = UUID.randomUUID();
        when(members.findByUserId(me)).thenReturn(List.of());

        assertThat(service.listMine(me)).isEmpty();

        verifyNoInteractions(messages, attachments, chatMapper, cache);
    }
}
