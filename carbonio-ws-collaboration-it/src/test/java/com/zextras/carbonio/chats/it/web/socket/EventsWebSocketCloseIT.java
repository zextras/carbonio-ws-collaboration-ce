// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.infrastructure.authentication.AuthenticationService;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.MessageBrokerVideoserverHealthMonitor;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.infrastructure.websocket.SessionPingManager;
import com.zextras.carbonio.chats.core.repository.WsPresenceRepository;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.presence.WsPresenceManager;
import com.zextras.carbonio.chats.core.web.security.EventsWebSocketAuthenticationFilter;
import com.zextras.carbonio.chats.core.web.socket.EventsWebSocketEndpointConfigurator;
import com.zextras.carbonio.chats.core.web.socket.EventsWebSocketManager;
import com.zextras.carbonio.chats.core.web.socket.action.WsActionRouter;
import com.zextras.carbonio.chats.core.web.socket.impl.EventsWebSocketManagerImpl;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import com.zextras.carbonio.chats.it.annotations.ApiIntegrationTest;
import com.zextras.carbonio.chats.it.tools.ConsulMockServer;
import jakarta.servlet.DispatcherType;
import jakarta.websocket.ClientEndpointConfig;
import jakarta.websocket.ContainerProvider;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import java.net.URI;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.websocket.jakarta.server.config.JakartaWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@ApiIntegrationTest
class EventsWebSocketCloseIT {

  private static final String EVENTS_URL = "ws://localhost:8082/events";
  private static final String USER_ID = "332a9527-3388-4207-be77-6d7e2978a723";
  private static final String AUTH_TOKEN = "6g2R31FDn9epUpbyLhZSltqACqd33K9qa0b3lsJL";

  private final AuthenticationService authenticationService;
  private final MessageBrokerVideoserverHealthMonitor healthMonitor;
  private final ObjectMapper objectMapper;
  private final WebsocketVersionMigrator websocketVersionMigrator;
  private final ParticipantService participantService;
  private final CacheVideoServerSession cacheVideoServerSession;
  private final WsActionRouter wsActionRouter;
  private final WsPresenceManager wsPresenceManager;
  private final WsPresenceRepository wsPresenceRepository;
  private final EventWebSocketSessions sessions =
      new EventWebSocketSessions(new SessionPingManager());

  private Server jettyServer;

  public EventsWebSocketCloseIT(
      AuthenticationService authenticationService,
      MessageBrokerVideoserverHealthMonitor healthMonitor,
      ObjectMapper objectMapper,
      WebsocketVersionMigrator websocketVersionMigrator,
      ParticipantService participantService,
      CacheVideoServerSession cacheVideoServerSession,
      WsActionRouter wsActionRouter,
      WsPresenceManager wsPresenceManager,
      WsPresenceRepository wsPresenceRepository) {
    this.authenticationService = authenticationService;
    this.healthMonitor = healthMonitor;
    this.objectMapper = objectMapper;
    this.websocketVersionMigrator = websocketVersionMigrator;
    this.participantService = participantService;
    this.cacheVideoServerSession = cacheVideoServerSession;
    this.wsActionRouter = wsActionRouter;
    this.wsPresenceManager = wsPresenceManager;
    this.wsPresenceRepository = wsPresenceRepository;
  }

  @BeforeAll
  static void setUpConsul(ConsulMockServer consulMockServer) {
    consulMockServer.mockServiceIdResponse(UUID.randomUUID());
  }

  @AfterEach
  void stopServer() throws Exception {
    if (jettyServer != null) {
      jettyServer.stop();
    }
  }

  @Test
  @DisplayName("Presence is released even if the session-disconnected hook fails")
  void close_disconnectHookFails_stillReleasesThePresence() throws Exception {
    startServer(
        new FailingDisconnectHookManager(
            objectMapper,
            websocketVersionMigrator,
            cacheVideoServerSession,
            participantService,
            wsActionRouter,
            wsPresenceManager,
            sessions,
            healthMonitor));
    WebSocketClient client = new WebSocketClient();
    Session session = connect(client);
    String queueId = awaitQueueId(client);
    await().atMost(2, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 1);

    session.close();

    await().atMost(5, SECONDS).until(() -> sessions.get(queueId).isEmpty());
    await().atMost(5, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 0);
  }

  @Test
  @DisplayName("A WebSocket error unregisters the session and cleans up the presence row")
  void error_cleansUpSessionAndPresence() throws Exception {
    startServer(
        new EventsWebSocketManagerImpl(
            objectMapper,
            websocketVersionMigrator,
            cacheVideoServerSession,
            participantService,
            wsActionRouter,
            wsPresenceManager,
            sessions,
            healthMonitor));
    WebSocketClient client = new WebSocketClient();
    Session session = connect(client);
    String queueId = awaitQueueId(client);
    await().atMost(2, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 1);
    await().atMost(2, SECONDS).until(() -> sessions.get(queueId).isPresent());

    session.getBasicRemote().sendText("x".repeat(200_000));

    await().atMost(5, SECONDS).until(() -> sessions.get(queueId).isEmpty());
    await().atMost(5, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 0);
  }

  @Test
  @DisplayName("Two connections of the same user are both registered; closing one keeps the other")
  void twoConnectionsOfTheSameUser_closingOneKeepsTheOther() throws Exception {
    startServer(
        new EventsWebSocketManagerImpl(
            objectMapper,
            websocketVersionMigrator,
            cacheVideoServerSession,
            participantService,
            wsActionRouter,
            wsPresenceManager,
            sessions,
            healthMonitor));
    WebSocketClient firstClient = new WebSocketClient();
    WebSocketClient secondClient = new WebSocketClient();
    Session first = connect(firstClient);
    Session second = connect(secondClient);
    String firstQueueId = awaitQueueId(firstClient);
    String secondQueueId = awaitQueueId(secondClient);
    await().atMost(2, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 2);
    await().atMost(2, SECONDS).until(() -> sessions.sessionsOf(USER_ID).size() == 2);

    first.close();

    await().atMost(5, SECONDS).until(() -> sessions.get(firstQueueId).isEmpty());
    await().atMost(5, SECONDS).until(() -> wsPresenceRepository.countOnlineByUserId(USER_ID) == 1);
    await().atMost(2, SECONDS).until(() -> sessions.sessionsOf(USER_ID).size() == 1);
    Assertions.assertTrue(sessions.get(secondQueueId).isPresent());
    Assertions.assertTrue(second.isOpen());
  }

  private String awaitQueueId(WebSocketClient client) throws Exception {
    await().atMost(2, SECONDS).until(() -> !client.getMessages().isEmpty());
    return objectMapper.readTree(client.getMessages().get(0)).get("queueId").asText();
  }

  private Session connect(WebSocketClient client) throws Exception {
    ClientEndpointConfig config =
        ClientEndpointConfig.Builder.create()
            .configurator(
                new ClientEndpointConfig.Configurator() {
                  @Override
                  public void beforeRequest(Map<String, List<String>> headers) {
                    headers.put("Cookie", List.of("ZM_AUTH_TOKEN=%s;".formatted(AUTH_TOKEN)));
                  }
                })
            .build();
    return ContainerProvider.getWebSocketContainer()
        .connectToServer(client, config, URI.create(EVENTS_URL));
  }

  private void startServer(EventsWebSocketManager manager) throws Exception {
    jettyServer = new Server(8082);
    ServletContextHandler context = new ServletContextHandler(ServletContextHandler.SESSIONS);
    context.setContextPath("/");
    jettyServer.setHandler(context);
    JakartaWebSocketServletContainerInitializer.configure(
        context,
        (servletContext, wsContainer) -> {
          wsContainer.addEndpoint(
              jakarta.websocket.server.ServerEndpointConfig.Builder.create(
                      manager.getClass(), "/events")
                  .configurator(new EventsWebSocketEndpointConfigurator(manager))
                  .build());
          servletContext
              .addFilter(
                  "eventsWebSocketAuthenticationFilter",
                  EventsWebSocketAuthenticationFilter.create(authenticationService))
              .addMappingForUrlPatterns(EnumSet.of(DispatcherType.REQUEST), false, "/events");
        });
    jettyServer.start();
  }

  @ServerEndpoint(value = "/events")
  public static class FailingDisconnectHookManager extends EventsWebSocketManagerImpl {

    public FailingDisconnectHookManager(
        ObjectMapper objectMapper,
        WebsocketVersionMigrator migrator,
        CacheVideoServerSession cacheVideoServerSession,
        ParticipantService participantService,
        WsActionRouter wsActionRouter,
        WsPresenceManager wsPresenceManager,
        EventWebSocketSessions sessions,
        MessageBrokerVideoserverHealthMonitor healthMonitor) {
      super(
          objectMapper,
          migrator,
          cacheVideoServerSession,
          participantService,
          wsActionRouter,
          wsPresenceManager,
          sessions,
          healthMonitor);
    }

    @Override
    protected void onSessionDisconnected(UUID queueId) {
      throw new RuntimeException("DB down");
    }
  }
}
