// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.async.model.MessageBrokerDisconnected;
import com.zextras.carbonio.async.model.MessageBrokerRestored;
import com.zextras.carbonio.chats.core.exception.VideoServerException;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.web.socket.EventWebSocketSessions;
import jakarta.websocket.Session;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Singleton
public class VideoServerMonitor {

  private static final Duration HEARTBEAT_TIMEOUT = Duration.ofSeconds(60);
  private static final Duration CHECK_INTERVAL = Duration.ofSeconds(5);

  private final EventWebSocketSessions sessions;
  private final ObjectMapper objectMapper;
  private final Clock clock;
  private final Map<String, VideoServer> videoServers = new HashMap<>();
  private boolean brokerConnected = true;
  private boolean available;

  private enum State {
    UP,
    SILENT
  }

  private record VideoServer(State state, Instant seenAt) {
    VideoServer silenced() {
      return new VideoServer(State.SILENT, seenAt);
    }
  }

  @Inject
  public VideoServerMonitor(
      EventWebSocketSessions sessions, ObjectMapper objectMapper, Clock clock) {
    this(
        sessions,
        objectMapper,
        clock,
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("Video server heartbeat check").daemon().factory()));
  }

  VideoServerMonitor(
      EventWebSocketSessions sessions,
      ObjectMapper objectMapper,
      Clock clock,
      ScheduledExecutorService scheduler) {
    this.sessions = sessions;
    this.objectMapper = objectMapper;
    this.clock = clock;
    scheduler.scheduleWithFixedDelay(
        this::expireStaleHeartbeat,
        CHECK_INTERVAL.toMillis(),
        CHECK_INTERVAL.toMillis(),
        TimeUnit.MILLISECONDS);
  }

  // a heartbeat is a health probe the video server answered
  public synchronized void onHeartbeat(String emitter) {
    // meeting events travel through the broker, so media stays refused while it is lost
    if (!brokerConnected) return;
    VideoServer last = videoServers.get(emitter);
    if (last != null && last.state() != State.UP) log(emitter, State.UP);
    videoServers.put(emitter, new VideoServer(State.UP, clock.instant()));
    update();
  }

  // the first heartbeat after the broker is back marks the server up
  public synchronized void onBrokerLost() {
    brokerConnected = false;
    videoServers.replaceAll((emitter, server) -> server.silenced());
    update();
  }

  public synchronized void onBrokerRecovered() {
    brokerConnected = true;
  }

  public synchronized void checkAvailability() {
    if (!available) {
      throw new VideoServerException("No video server is reachable from this instance");
    }
  }

  // a server that was never probed is covered by the others
  public synchronized boolean isAvailable(String serverId) {
    VideoServer server = videoServers.get(serverId);
    return available && (server == null || server.state() == State.UP);
  }

  public synchronized void notifyIfUnavailable(Session session) {
    if (!available) send(availabilityEvent(), session.getAsyncRemote()::sendText);
  }

  private synchronized void expireStaleHeartbeat() {
    Instant staleBefore = clock.instant().minus(HEARTBEAT_TIMEOUT);
    videoServers.replaceAll(
        (emitter, server) -> {
          if (server.state() != State.UP || !server.seenAt().isBefore(staleBefore)) return server;
          log(emitter, State.SILENT);
          return server.silenced();
        });
    update();
  }

  private void update() {
    boolean nowAvailable =
        videoServers.values().stream().anyMatch(server -> server.state() == State.UP);
    if (available == nowAvailable) return;
    available = nowAvailable;
    send(availabilityEvent(), sessions::broadcast);
  }

  private static void log(String emitter, State state) {
    String videoServer = "Video server '" + emitter + "' ";
    switch (state) {
      case UP -> ChatsLogger.info(videoServer + "is up");
      case SILENT ->
          ChatsLogger.warn(
              videoServer
                  + "answered no health probe for "
                  + HEARTBEAT_TIMEOUT.toSeconds()
                  + " seconds");
    }
  }

  private DomainEvent availabilityEvent() {
    OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    return available
        ? MessageBrokerRestored.create().type(EventType.MESSAGE_BROKER_RESTORED).sentDate(now)
        : MessageBrokerDisconnected.create()
            .type(EventType.MESSAGE_BROKER_DISCONNECTED)
            .sentDate(now);
  }

  private void send(DomainEvent event, Consumer<String> recipients) {
    try {
      recipients.accept(objectMapper.writeValueAsString(event));
    } catch (JsonProcessingException e) {
      ChatsLogger.error("Failed to serialize broker health event", e);
    }
  }
}
