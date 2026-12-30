// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.socket.impl;

import static com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions.userIdOf;
import static com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions.versionOf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.async.model.MeetingReactionType;
import com.zextras.carbonio.async.model.WebsocketConnected;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.presence.WsPresenceManager;
import com.zextras.carbonio.chats.core.web.socket.EventsWebSocketManager;
import com.zextras.carbonio.chats.core.web.socket.action.WsActionRouter;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

@Singleton
@ServerEndpoint(value = "/events")
public class EventsWebSocketManagerImpl implements EventsWebSocketManager {

  private final EventWebSocketSessions sessions;
  private final ObjectMapper objectMapper;
  private final WebsocketVersionMigrator migrator;
  private final CacheVideoServerSession cacheVideoServerSession;
  private final ParticipantService participantService;
  private final WsActionRouter wsActionRouter;
  private final WsPresenceManager wsPresenceManager;
  private final VideoServerMonitor videoServerMonitor;

  @Inject
  public EventsWebSocketManagerImpl(
      ObjectMapper objectMapper,
      WebsocketVersionMigrator migrator,
      CacheVideoServerSession cacheVideoServerSession,
      ParticipantService participantService,
      WsActionRouter wsActionRouter,
      WsPresenceManager wsPresenceManager,
      EventWebSocketSessions sessions,
      VideoServerMonitor videoServerMonitor) {
    this.objectMapper = objectMapper;
    this.migrator = migrator;
    this.cacheVideoServerSession = cacheVideoServerSession;
    this.participantService = participantService;
    this.wsActionRouter = wsActionRouter;
    this.wsPresenceManager = wsPresenceManager;
    this.sessions = sessions;
    this.videoServerMonitor = videoServerMonitor;
  }

  @Override
  @OnOpen
  public void onOpen(Session session) throws IOException {
    sessions.add(session);
    DomainEvent wsConnected =
        WebsocketConnected.create()
            .queueId(UUID.fromString(session.getId()))
            .type(EventType.WEBSOCKET_CONNECTED);
    session
        .getAsyncRemote()
        .sendObject(migrator.downgradeIfNeeded(wsConnected, versionOf(session)));
    videoServerMonitor.notifyIfUnavailable(session);
    wsPresenceManager.onConnect(userIdOf(session), session);
  }

  @Override
  @OnMessage
  public void onMessage(Session session, String message) {
    if (message == null || message.isBlank()) return;

    try {
      ObjectNode node = objectMapper.readValue(message, ObjectNode.class);

      Optional<JsonNode> optActionKey = getKey(node, "action");
      if (optActionKey.isPresent()) {
        wsActionRouter.route(userIdOf(session), message, session);
        return;
      }

      Optional<JsonNode> optTypeKey = getKey(node, "type");
      if (optTypeKey.isEmpty() || !session.isOpen()) return;
      String type = optTypeKey.get().asText();
      switch (type) {
        case "ping", "PING", "Ping" -> sendPong(session);
        case "IceRestart" -> onIceRestart(session, node);
        case "UplinkStatusUpdate" -> onUplinkStatusUpdate(session, node);
        case "MeetingReaction" -> onMeetingReaction(session, node);
        default ->
            ChatsLogger.warn(
                String.format("Unknown event type '%s' when parsing websocket message", type));
      }
    } catch (Exception e) {
      UUID userId = UUID.fromString(userIdOf(session));
      UUID queueId = UUID.fromString(session.getId());
      String userQueue = userId + "/" + queueId;
      ChatsLogger.warn(
          String.format("Error parsing websocket message for user/queue '%s'", userQueue));
    }
  }

  private void sendPong(Session session) throws JsonProcessingException {
    var pong = DomainEvent.create().type(EventType.PONG);
    session.getAsyncRemote().sendObject(migrator.downgradeIfNeeded(pong, versionOf(session)));
  }

  private void onIceRestart(Session session, ObjectNode node) {
    Optional<JsonNode> optMeetingIdKey = getKey(node, "meetingId");
    if (optMeetingIdKey.isEmpty()) return;
    String meetingId = optMeetingIdKey.get().asText();
    UUID userId = UUID.fromString(userIdOf(session));
    cacheVideoServerSession.remove(userId, meetingId);
    participantService.updateParticipantQueueId(
        userId, UUID.fromString(meetingId), UUID.fromString(session.getId()));
  }

  private void onUplinkStatusUpdate(Session session, ObjectNode node) {
    try {
      Optional<JsonNode> optMeetingIdNode = getKey(node, "meetingId");
      Optional<JsonNode> optChangedAtNode = getKey(node, "changedAt");
      if (optMeetingIdNode.isEmpty() || optChangedAtNode.isEmpty()) return;

      participantService.relayUplinkStatus(
          optMeetingIdNode.get().asText(),
          parseNetworkScore(node),
          optChangedAtNode.get().asLong(),
          parseToUserId(node),
          userIdOf(session),
          parseTier(node, "maxUplinkTier"),
          parseTier(node, "maxHardwareTier"));
    } catch (Exception e) {
      ChatsLogger.debug("Dropped malformed UplinkStatusUpdate message: " + e.getMessage(), e);
    }
  }

  private void onMeetingReaction(Session session, ObjectNode node) {
    try {
      JsonNode meetingIdNode = node.get("meetingId");
      JsonNode reactionNode = node.get("reaction");
      if (meetingIdNode == null
          || !meetingIdNode.isTextual()
          || reactionNode == null
          || !reactionNode.isTextual()) {
        ChatsLogger.debug("Dropped MeetingReaction: meetingId or reaction missing or not text");
        return;
      }

      String meetingId = UUID.fromString(meetingIdNode.asText()).toString();
      MeetingReactionType reaction = MeetingReactionType.valueOf(reactionNode.asText());
      participantService.relayMeetingReaction(meetingId, reaction, userIdOf(session));
    } catch (Exception e) {
      ChatsLogger.debug("Dropped malformed MeetingReaction message: " + e.getMessage(), e);
    }
  }

  private String parseToUserId(ObjectNode node) {
    return getKey(node, "to")
        .filter(to -> !to.isNull() && !to.asText().isEmpty())
        .map(JsonNode::asText)
        .orElse(null);
  }

  private BigDecimal parseNetworkScore(ObjectNode node) {
    JsonNode networkScoreNode = node.get("networkScore");
    return networkScoreNode != null && networkScoreNode.isNumber()
        ? networkScoreNode.decimalValue()
        : null;
  }

  private Integer parseTier(ObjectNode node, String field) {
    JsonNode tierNode = node.get(field);
    if (tierNode == null || !tierNode.isInt()) return null;
    int tier = tierNode.intValue();
    return tier >= 0 && tier <= 2 ? tier : null;
  }

  @Override
  @OnClose
  public void onClose(Session session) {
    handleSessionClose(session);
  }

  @Override
  @OnError
  public void onError(Session session, Throwable throwable) {
    handleSessionClose(session);
    try {
      session.close();
    } catch (Exception e) {
      ChatsLogger.warn(
          String.format(
              "Error closing websocket session for user/queue '%s/%s'",
              userIdOf(session), session.getId()));
    }
  }

  private void handleSessionClose(Session session) {
    if (!sessions.remove(session.getId())) return;
    String userId = userIdOf(session);
    UUID queueId = UUID.fromString(session.getId());
    try {
      cacheVideoServerSession.add(UUID.fromString(userId), queueId);
      onSessionDisconnected(queueId);
    } finally {
      wsPresenceManager.onDisconnect(userId, session);
    }
  }

  private Optional<JsonNode> getKey(ObjectNode node, String key) {
    try {
      return Optional.of(node.get(key));
    } catch (NullPointerException e) {
      return Optional.empty();
    }
  }

  protected void onSessionDisconnected(UUID queueId) {}
}
