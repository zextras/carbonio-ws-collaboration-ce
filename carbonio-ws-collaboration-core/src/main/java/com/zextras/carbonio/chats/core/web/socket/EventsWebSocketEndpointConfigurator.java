// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket;

import com.vdurmont.semver4j.Semver;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.server.ServerEndpointConfig;
import java.util.AbstractMap;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class EventsWebSocketEndpointConfigurator extends ServerEndpointConfig.Configurator {

  private static final int HANDSHAKE_SESSION_TTL_SECONDS = 60;

  private final EventsWebSocketManager eventsWebSocketManager;

  public EventsWebSocketEndpointConfigurator(EventsWebSocketManager eventsWebSocketManager) {
    if (!eventsWebSocketManager.getClass().isAnnotationPresent(ServerEndpoint.class)) {
      throw new IllegalStateException(
          eventsWebSocketManager.getClass().getName()
              + " lacks @ServerEndpoint, so /events would not upgrade; is it AOP-intercepted?");
    }
    this.eventsWebSocketManager = eventsWebSocketManager;
  }

  @Override
  public String getNegotiatedSubprotocol(List<String> supported, List<String> requested) {
    /**
     * OLD_CLIENT_FALLBACK if the version is not present, it's set to empty string for old client
     * compatibility
     *
     * <p>Due to websocket spec, we cannot have a direct fallback to oldest version because there is
     * no match with requested from client so we return empty string. Then ws manager we will handle
     * it as the oldest supported version, so it will perform migrations.
     */
    if (requested == null || requested.isEmpty()) {
      return "";
    }
    return selectSubprotocol(supported, requested).orElse("NO_MATCH");
  }

  /** Returns the newest semantic version among the requested ones that is also supported. */
  public static Optional<String> selectSubprotocol(List<String> supported, List<String> requested) {
    return requested.stream()
        .filter(supported::contains)
        .map(version -> new AbstractMap.SimpleEntry<>(version, parseSemanticVersion(version)))
        .filter(entry -> entry.getValue().isPresent())
        .max(Comparator.comparing(e -> e.getValue().get()))
        .map(Map.Entry::getKey);
  }

  private static Optional<Semver> parseSemanticVersion(String subprotocol) {
    try {
      return Optional.of(new Semver(subprotocol));
    } catch (Exception e) {
      return Optional.empty();
    }
  }

  @Override
  @SuppressWarnings("unchecked")
  public <T> T getEndpointInstance(Class<T> clazz) {
    return (T) eventsWebSocketManager;
  }

  @Override
  public void modifyHandshake(
      ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response) {
    if (request.getHttpSession() instanceof HttpSession httpSession) {
      if (httpSession.getAttribute("userId") instanceof String userId) {
        config.getUserProperties().put(EventWebSocketSessions.USER_ID_PROPERTY, userId);
      }
      httpSession.setMaxInactiveInterval(HANDSHAKE_SESSION_TTL_SECONDS);
    }
  }
}
