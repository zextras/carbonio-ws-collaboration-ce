// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.MessageBrokerVideoserverHealthMonitor;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.presence.WsPresenceManager;
import com.zextras.carbonio.chats.core.web.socket.action.WsActionRouter;
import com.zextras.carbonio.chats.core.web.socket.impl.EventsWebSocketManagerImpl;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpointConfig;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

@UnitTest
class EventsWebSocketEndpointConfiguratorTest {

  @Test
  void acceptsAManagerAnnotatedAsServerEndpoint() {
    EventsWebSocketManager manager =
        new EventsWebSocketManagerImpl(
            mock(ObjectMapper.class),
            mock(WebsocketVersionMigrator.class),
            mock(CacheVideoServerSession.class),
            mock(ParticipantService.class),
            mock(WsActionRouter.class),
            mock(WsPresenceManager.class),
            mock(EventWebSocketSessions.class),
            mock(MessageBrokerVideoserverHealthMonitor.class));

    assertDoesNotThrow(() -> new EventsWebSocketEndpointConfigurator(manager));
  }

  @Test
  void rejectsAManagerWithoutServerEndpointAtStartup() {
    EventsWebSocketManager notAnnotated = mock(EventsWebSocketManager.class);

    assertThrows(
        IllegalStateException.class, () -> new EventsWebSocketEndpointConfigurator(notAnnotated));
  }

  private EventsWebSocketEndpointConfigurator configurator() {
    return new EventsWebSocketEndpointConfigurator(
        new EventsWebSocketManagerImpl(
            mock(ObjectMapper.class),
            mock(WebsocketVersionMigrator.class),
            mock(CacheVideoServerSession.class),
            mock(ParticipantService.class),
            mock(WsActionRouter.class),
            mock(WsPresenceManager.class),
            mock(EventWebSocketSessions.class),
            mock(MessageBrokerVideoserverHealthMonitor.class)));
  }

  private Map<String, Object> handshake(Object httpSession) {
    ServerEndpointConfig config = mock(ServerEndpointConfig.class);
    Map<String, Object> userProperties = new HashMap<>();
    when(config.getUserProperties()).thenReturn(userProperties);
    HandshakeRequest request = mock(HandshakeRequest.class);
    when(request.getHttpSession()).thenReturn(httpSession);
    configurator().modifyHandshake(config, request, null);
    return userProperties;
  }

  @Test
  void handshake_copiesTheUserIdAndLetsTheHttpSessionExpire() {
    HttpSession httpSession = mock(HttpSession.class);
    when(httpSession.getAttribute("userId")).thenReturn("user-1");

    Map<String, Object> userProperties = handshake(httpSession);

    assertEquals("user-1", userProperties.get(EventWebSocketSessions.USER_ID_PROPERTY));
    assertFalse(userProperties.containsValue(httpSession));
    assertFalse(userProperties.containsKey(HttpSession.class.getName()));
    verify(httpSession).setMaxInactiveInterval(60);
    verify(httpSession, never()).invalidate();
  }

  @Test
  void handshake_withoutUserIdAttribute_storesNothingButStillExpiresTheSession() {
    HttpSession httpSession = mock(HttpSession.class);

    Map<String, Object> userProperties = handshake(httpSession);

    assertNull(userProperties.get(EventWebSocketSessions.USER_ID_PROPERTY));
    verify(httpSession).setMaxInactiveInterval(60);
  }

  @Test
  void handshake_withoutHttpSession_storesNothing() {
    assertEquals(Map.of(), handshake(null));
  }
}
