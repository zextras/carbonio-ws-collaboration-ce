// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.async.model.MeetingReactionType;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.presence.WsPresenceManager;
import com.zextras.carbonio.chats.core.web.socket.action.WsActionRouter;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;

@UnitTest
class EventsWebSocketManagerImplTest {

  private EventsWebSocketManagerImpl manager;
  private ParticipantService participantService;
  private Session session;
  private ObjectMapper objectMapper;
  private EventWebSocketSessions sessions;
  private CacheVideoServerSession cacheVideoServerSession;
  private VideoServerMonitor videoServerMonitor;
  private RemoteEndpoint.Async remote;
  private UUID sessionId;

  private static final UUID SENDER_USER_ID =
      UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
  private static final UUID MEETING_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
  private static final UUID OTHER_USER_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

  @BeforeEach
  void setUp() {
    objectMapper = new ObjectMapper();
    WebsocketVersionMigrator migrator = mock(WebsocketVersionMigrator.class);
    cacheVideoServerSession = mock(CacheVideoServerSession.class);
    participantService = mock(ParticipantService.class);
    sessions = mock(EventWebSocketSessions.class);
    videoServerMonitor = mock(VideoServerMonitor.class);

    manager =
        new EventsWebSocketManagerImpl(
            objectMapper,
            migrator,
            cacheVideoServerSession,
            participantService,
            mock(WsActionRouter.class),
            mock(WsPresenceManager.class),
            sessions,
            videoServerMonitor);

    session = mock(Session.class);
    Map<String, Object> userProps = new HashMap<>();
    userProps.put(EventWebSocketSessions.USER_ID_PROPERTY, SENDER_USER_ID.toString());
    when(session.getUserProperties()).thenReturn(userProps);
    when(session.isOpen()).thenReturn(true);
    sessionId = UUID.randomUUID();
    when(session.getId()).thenReturn(sessionId.toString());
    remote = mock(RemoteEndpoint.Async.class);
    when(session.getAsyncRemote()).thenReturn(remote);
    when(session.getNegotiatedSubprotocol()).thenReturn("");
  }

  @Test
  void onOpen_registersTheSessionBeforeAnnouncingIt() throws Exception {
    manager.onOpen(session);

    InOrder order = inOrder(sessions, remote);
    order.verify(sessions).add(session);
    order.verify(remote).sendObject(any());
  }

  @Test
  void onOpen_afterAnnouncingTheSession_tellsItIfMeetingMediaIsUnavailable() throws Exception {
    manager.onOpen(session);

    InOrder order = inOrder(remote, videoServerMonitor);
    order.verify(remote).sendObject(any());
    order.verify(videoServerMonitor).notifyIfUnavailable(session);
  }

  @Test
  void onClose_unregistersTheSessionAndRemembersItForTheVideoServer() {
    when(sessions.remove(sessionId.toString())).thenReturn(true);

    manager.onClose(session);

    verify(sessions).remove(sessionId.toString());
    verify(cacheVideoServerSession).add(SENDER_USER_ID, sessionId);
  }

  @Test
  @DisplayName(
      "UplinkStatusUpdate broadcast: delegates to participantService with no target, all optionals"
          + " null")
  void uplinkStatusUpdate_broadcast_delegatesWithoutTarget() {
    long changedAt = 1700000000000L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate with networkScore present: networkScore is relayed")
  void uplinkStatusUpdate_networkScorePresent_relayed() {
    long changedAt = 1700000000000L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("networkScore", 7.5)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            eq(java.math.BigDecimal.valueOf(7.5)),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate with networkScore absent: relays null networkScore")
  void uplinkStatusUpdate_networkScoreAbsent_relaysNull() {
    long changedAt = 1700000000002L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate with valid maxUplinkTier in payload: maxUplinkTier is relayed")
  void uplinkStatusUpdate_maxUplinkTierPresent_relayed() {
    long changedAt = 1700000000000L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("networkScore", 7.5)
            .put("maxUplinkTier", 2)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            eq(java.math.BigDecimal.valueOf(7.5)),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            eq(2),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate with maxUplinkTier absent: relays null maxUplinkTier")
  void uplinkStatusUpdate_maxUplinkTierAbsent_relaysNull() {
    long changedAt = 1700000000002L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName(
      "UplinkStatusUpdate with out-of-range maxUplinkTier: relays null, message still delivered")
  void uplinkStatusUpdate_maxUplinkTierOutOfRange_relaysNull() {
    long changedAt = 1700000000004L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("maxUplinkTier", 5)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName(
      "UplinkStatusUpdate with valid maxHardwareTier in payload: maxHardwareTier is relayed")
  void uplinkStatusUpdate_maxHardwareTierPresent_relayed() {
    long changedAt = 1700000000005L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("networkScore", 5.0)
            .put("maxUplinkTier", 1)
            .put("maxHardwareTier", 2)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            eq(java.math.BigDecimal.valueOf(5.0)),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            eq(1),
            eq(2));
  }

  @Test
  @DisplayName("UplinkStatusUpdate with maxHardwareTier absent: relays null maxHardwareTier")
  void uplinkStatusUpdate_maxHardwareTierAbsent_relaysNull() {
    long changedAt = 1700000000006L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName(
      "UplinkStatusUpdate with out-of-range maxHardwareTier: relays null, message still delivered")
  void uplinkStatusUpdate_maxHardwareTierOutOfRange_relaysNull() {
    long changedAt = 1700000000007L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("maxHardwareTier", 99)
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            isNull(),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate unicast: delegates with the 'to' target user")
  void uplinkStatusUpdate_unicast_delegatesWithTarget() {
    long changedAt = 1700000000001L;
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .put("changedAt", changedAt)
            .put("to", OTHER_USER_ID.toString())
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayUplinkStatus(
            eq(MEETING_ID.toString()),
            isNull(),
            eq(changedAt),
            eq(OTHER_USER_ID.toString()),
            eq(SENDER_USER_ID.toString()),
            isNull(),
            isNull());
  }

  @Test
  @DisplayName("UplinkStatusUpdate: missing meetingId is silently dropped, no delegation")
  void uplinkStatusUpdate_missingMeetingId_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("changedAt", 1700000000003L)
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("UplinkStatusUpdate: missing changedAt is silently dropped, no delegation")
  void uplinkStatusUpdate_missingChangedAt_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "UplinkStatusUpdate")
            .put("meetingId", MEETING_ID.toString())
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @ParameterizedTest
  @EnumSource(MeetingReactionType.class)
  @DisplayName("MeetingReaction: valid frame relays the enum and the session user")
  void meetingReaction_valid_relayed(MeetingReactionType reaction) {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", reaction.name())
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayMeetingReaction(
            eq(MEETING_ID.toString()), eq(reaction), eq(SENDER_USER_ID.toString()));
  }

  @Test
  @DisplayName("MeetingReaction: sender in the payload is ignored, the session user is used")
  void meetingReaction_payloadUserIgnored() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", "HEART")
            .put("userId", UUID.randomUUID().toString())
            .toString();

    manager.onMessage(session, json);

    verify(participantService)
        .relayMeetingReaction(
            eq(MEETING_ID.toString()),
            eq(MeetingReactionType.HEART),
            eq(SENDER_USER_ID.toString()));
  }

  @Test
  @DisplayName("MeetingReaction: unknown reaction is dropped")
  void meetingReaction_unknownReaction_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", "\uD83D\uDC4D")
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: lowercase reaction is dropped")
  void meetingReaction_wrongCase_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", "heart")
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: missing reaction is dropped")
  void meetingReaction_missingReaction_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: non-textual reaction is dropped")
  void meetingReaction_nonTextualReaction_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", 1)
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: missing meetingId is dropped")
  void meetingReaction_missingMeetingId_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("reaction", "HEART")
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: meetingId that is not a UUID is dropped")
  void meetingReaction_invalidMeetingId_dropped() {
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", "not-a-uuid")
            .put("reaction", "HEART")
            .toString();

    manager.onMessage(session, json);

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: numeric meetingId is dropped")
  void meetingReaction_numericMeetingId_dropped() {
    manager.onMessage(
        session, "{\"type\":\"MeetingReaction\",\"meetingId\":123,\"reaction\":\"HEART\"}");

    verifyNoInteractions(participantService);
  }

  @Test
  @DisplayName("MeetingReaction: a failing service does not propagate out of onMessage")
  void meetingReaction_serviceThrows_doesNotPropagate() {
    doThrow(new RuntimeException("boom"))
        .when(participantService)
        .relayMeetingReaction(any(), any(), any());
    String json =
        objectMapper
            .createObjectNode()
            .put("type", "MeetingReaction")
            .put("meetingId", MEETING_ID.toString())
            .put("reaction", "HEART")
            .toString();

    assertDoesNotThrow(() -> manager.onMessage(session, json));

    verify(participantService).relayMeetingReaction(any(), any(), any());
  }
}
