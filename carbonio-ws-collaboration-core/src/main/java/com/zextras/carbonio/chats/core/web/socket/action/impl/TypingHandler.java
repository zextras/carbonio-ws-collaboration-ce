// SPDX-FileCopyrightText: 2024 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket.action.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.async.model.Typing;
import com.zextras.carbonio.async.model.WsError;
import com.zextras.carbonio.async.model.WsEvent;
import com.zextras.carbonio.chats.core.infrastructure.event.EventDispatcher;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.service.RoomAccess;
import com.zextras.carbonio.chats.core.web.socket.action.WsActionHandler;
import jakarta.websocket.Session;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Typing uses a stateless relay model: the backend forwards typing:started and typing:stopped
 * events idempotently without maintaining any server-side state. Unlike presence (which guarantees
 * transition delivery and handles crash recovery), typing events are best-effort. Clients MUST
 * implement a local timeout (7000ms recommended) to hide the typing indicator if no new
 * typing:started event is received — the typing:stopped event improves responsiveness but cannot be
 * relied upon as the sole stop signal, since the sending instance may crash or the WebSocket may
 * drop before it is sent. This trade-off (no server-side state, no DB, no cross-instance
 * coordination) is deliberate: typing events are frequent but ephemeral, and the reduced backend
 * complexity outweighs the occasional 7s timeout-based stop.
 */
@Singleton
public class TypingHandler implements WsActionHandler {

  static final int MAX_FRAMES_PER_SECOND = 5;
  static final long MIN_REPEAT_INTERVAL_MS = 1000;
  private static final String RELAY_STATE_PROPERTY = TypingHandler.class.getName() + ".relay";

  private final EventDispatcher eventDispatcher;
  private final RoomAccess roomAccess;
  private final ObjectMapper objectMapper;
  private final Clock clock;

  @Inject
  public TypingHandler(
      EventDispatcher eventDispatcher,
      RoomAccess roomAccess,
      ObjectMapper objectMapper,
      Clock clock) {
    this.eventDispatcher = eventDispatcher;
    this.roomAccess = roomAccess;
    this.objectMapper = objectMapper;
    this.clock = clock;
  }

  @Override
  public void handle(String userId, JsonNode payload, Session session) {
    try {
      String roomId = getRequiredText(payload, "roomId");

      String status = getOptionalText(payload, "status");
      // Normalise: anything other than "stopped" is treated as "started"
      Typing.StatusEnum normalizedStatus =
          "stopped".equalsIgnoreCase(status)
              ? Typing.StatusEnum.STOPPED
              : Typing.StatusEnum.STARTED;

      if (!relayState(session).accept(roomId + ":" + normalizedStatus, clock.millis())) {
        return;
      }

      List<String> memberIds = roomAccess.getMemberIdsIfMember(roomId, userId);
      if (memberIds.isEmpty()) {
        sendError(session, getOptionalText(payload, "requestId"), "ERR_FORBIDDEN", "Not a member");
        return;
      }

      WsEvent event = Typing.create().roomId(roomId).userId(userId).status(normalizedStatus);

      // Relay to all room members except the sender — stateless, best-effort
      List<String> recipients =
          memberIds.stream().filter(memberId -> !memberId.equals(userId)).toList();
      try {
        eventDispatcher.sendWsEvent(recipients, event);
      } catch (Exception e) {
        ChatsLogger.warn(
            String.format(
                "TypingHandler: failed to relay typing:%s to room '%s': %s",
                normalizedStatus, roomId, e.getMessage()));
      }
    } catch (IllegalArgumentException e) {
      ChatsLogger.warn(
          String.format("Bad request in TypingHandler for user '%s': %s", userId, e.getMessage()));
      sendError(
          session, getOptionalText(payload, "requestId"), "ERR_BAD_REQUEST", "Invalid request");
    } catch (Exception e) {
      ChatsLogger.error(
          String.format("Unexpected error in TypingHandler for user '%s'", userId), e);
      sendError(
          session, getOptionalText(payload, "requestId"), "ERR_INTERNAL", "Internal server error");
    }
  }

  private RelayState relayState(Session session) {
    Map<String, Object> properties = session == null ? null : session.getUserProperties();
    if (properties == null) {
      return new RelayState();
    }
    return (RelayState) properties.computeIfAbsent(RELAY_STATE_PROPERTY, k -> new RelayState());
  }

  static final class RelayState {
    private long windowStart;
    private int framesInWindow;
    private final Map<String, Long> lastRelay = new HashMap<>();

    synchronized boolean accept(String key, long now) {
      if (framesInWindow == 0 || now - windowStart >= 1000) {
        windowStart = now;
        framesInWindow = 0;
      }
      if (++framesInWindow > MAX_FRAMES_PER_SECOND) {
        return false;
      }
      lastRelay.values().removeIf(last -> now - last >= MIN_REPEAT_INTERVAL_MS);
      if (lastRelay.containsKey(key)) {
        return false;
      }
      lastRelay.put(key, now);
      return true;
    }
  }

  private void sendError(Session session, String requestId, String errorCode, String errorMessage) {
    if (session == null || !session.isOpen()) return;
    try {
      WsError error = WsError.create();
      error.setCode(errorCode);
      error.setMessage(errorMessage);
      if (requestId != null) {
        error.setRequestId(requestId);
      }
      session.getAsyncRemote().sendObject(objectMapper.writeValueAsString(error));
    } catch (Exception e) {
      ChatsLogger.warn("Error sending error to session: " + e.getMessage());
    }
  }

  private String getRequiredText(JsonNode payload, String field) {
    JsonNode node = payload.get(field);
    if (node == null || node.isNull() || node.asText().isBlank()) {
      throw new IllegalArgumentException("Missing required field: " + field);
    }
    return node.asText();
  }

  private String getOptionalText(JsonNode payload, String field) {
    JsonNode node = payload.get(field);
    return (node != null && !node.isNull()) ? node.asText() : null;
  }
}
