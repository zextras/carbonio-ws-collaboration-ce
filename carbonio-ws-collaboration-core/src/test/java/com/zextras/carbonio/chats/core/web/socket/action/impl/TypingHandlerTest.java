// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket.action.impl;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.async.model.Typing;
import com.zextras.carbonio.async.model.WsEvent;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.infrastructure.event.EventDispatcher;
import com.zextras.carbonio.chats.core.service.RoomAccess;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@UnitTest
class TypingHandlerTest {

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final EventDispatcher dispatcher = mock(EventDispatcher.class);
  private final RoomAccess roomAccess = mock(RoomAccess.class);
  private final Clock clock = mock(Clock.class);
  private final TypingHandler handler =
      new TypingHandler(dispatcher, roomAccess, objectMapper, clock);
  private Session session;

  @BeforeEach
  void setUp() {
    session = mock(Session.class);
    Map<String, Object> properties = new HashMap<>();
    when(session.getUserProperties()).thenReturn(properties);
    when(session.isOpen()).thenReturn(true);
    when(session.getAsyncRemote()).thenReturn(mock(RemoteEndpoint.Async.class));
    when(roomAccess.getMemberIdsIfMember(anyString(), anyString()))
        .thenAnswer(inv -> List.of("u1", "u2"));
    when(clock.millis()).thenReturn(10_000L);
  }

  private JsonNode typing(String roomId, String status) {
    return objectMapper.valueToTree(Map.of("action", "Typing", "roomId", roomId, "status", status));
  }

  private void verifyRelayed(String roomId, Typing.StatusEnum status, int times) {
    verify(dispatcher, times(times))
        .sendWsEvent(
            anyList(),
            argThat(
                (WsEvent event) ->
                    event instanceof Typing typing
                        && roomId.equals(typing.getRoomId())
                        && status == typing.getStatus()));
  }

  @Test
  @DisplayName("A repeated status for the same room within a second is dropped before the DB")
  void repeatWithinASecondIsDropped() {
    handler.handle("u1", typing("r1", "started"), session);
    when(clock.millis()).thenReturn(10_500L);
    handler.handle("u1", typing("r1", "started"), session);

    verifyRelayed("r1", Typing.StatusEnum.STARTED, 1);
    verify(roomAccess, times(1)).getMemberIdsIfMember("r1", "u1");
  }

  @Test
  @DisplayName("Started and stopped for the same room are both relayed")
  void startedAndStoppedAreBothRelayed() {
    handler.handle("u1", typing("r1", "started"), session);
    handler.handle("u1", typing("r1", "stopped"), session);

    verifyRelayed("r1", Typing.StatusEnum.STARTED, 1);
    verifyRelayed("r1", Typing.StatusEnum.STOPPED, 1);
  }

  @Test
  @DisplayName("The same status is relayed again after a second")
  void sameStatusAfterASecondIsRelayed() {
    handler.handle("u1", typing("r1", "started"), session);
    when(clock.millis()).thenReturn(11_000L);
    handler.handle("u1", typing("r1", "started"), session);

    verifyRelayed("r1", Typing.StatusEnum.STARTED, 2);
  }

  @Test
  @DisplayName("At most five frames per second are processed for one socket")
  void framesBeyondTheBudgetAreDropped() {
    for (int i = 0; i < 8; i++) {
      handler.handle("u1", typing("room-" + i, "started"), session);
    }

    verify(roomAccess, times(TypingHandler.MAX_FRAMES_PER_SECOND))
        .getMemberIdsIfMember(anyString(), anyString());
    verify(dispatcher, times(TypingHandler.MAX_FRAMES_PER_SECOND))
        .sendWsEvent(anyList(), any(WsEvent.class));

    when(clock.millis()).thenReturn(11_000L);
    handler.handle("u1", typing("room-7", "started"), session);
    verifyRelayed("room-7", Typing.StatusEnum.STARTED, 1);
  }

  @Test
  @DisplayName("Each socket has its own budget")
  void socketsAreIndependent() {
    Session other = mock(Session.class);
    when(other.getUserProperties()).thenReturn(new HashMap<>());
    handler.handle("u1", typing("r1", "started"), session);
    handler.handle("u1", typing("r1", "started"), other);

    verifyRelayed("r1", Typing.StatusEnum.STARTED, 2);
  }

  @Test
  @DisplayName("A non-member still gets ERR_FORBIDDEN and nothing is relayed")
  void nonMemberIsRejected() {
    when(roomAccess.getMemberIdsIfMember("r9", "u1")).thenReturn(List.of());
    handler.handle("u1", typing("r9", "started"), session);

    verify(dispatcher, never()).sendWsEvent(anyList(), any(WsEvent.class));
    verify(session.getAsyncRemote())
        .sendObject(argThat(json -> json.toString().contains("ERR_FORBIDDEN")));
  }
}
