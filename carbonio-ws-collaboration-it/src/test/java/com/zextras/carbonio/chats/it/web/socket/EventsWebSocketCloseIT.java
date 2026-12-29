// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.infrastructure.authentication.AuthenticationService;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.websocket.jakarta.server.config.JakartaWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@ApiIntegrationTest
class EventsWebSocketCloseIT {

  private static final String EVENTS_URL = "ws://localhost:8082/events";
  private static final String USER_ID = "332a9527-3388-4207-be77-6d7e2978a723";
  private static final String AUTH_TOKEN = "6g2R31FDn9epUpbyLhZSltqACqd33K9qa0b3lsJL";

  private final AuthenticationService authenticationService;
  private final VideoServerMonitor videoServerMonitor;
  private final ObjectMapper objectMapper;
  private final WebsocketVersionMigrator websocketVersionMigrator;
  private final ParticipantService participantService;
  private final CacheVideoServerSession cacheVideoServerSession;
  private final WsActionRouter wsActionRouter;
  private final WsPresenceManager wsPresenceManager;
  private final Semaphore connected = new Semaphore(0);
  private final Semaphore disconnected = new Semaphore(0);
  private final WsPresenceRepository wsPresenceRepository;
  private final EventWebSocketSessions sessions =
      new EventWebSocketSessions(new SessionPingManager());

  private Server jettyServer;

  public EventsWebSocketCloseIT(
      AuthenticationService authenticationService,
      VideoServerMonitor videoServerMonitor,
      ObjectMapper objectMapper,
      WebsocketVersionMigrator websocketVersionMigrator,
      ParticipantService participantService,
      CacheVideoServerSession cacheVideoServerSession,
      WsActionRouter wsActionRouter,
      WsPresenceManager wsPresenceManager,
      WsPresenceRepository wsPresenceRepository) {
    this.authenticationService = authenticationService;
    this.videoServerMonitor = videoServerMonitor;
    this.objectMapper = objectMapper;
    this.websocketVersionMigrator = websocketVersionMigrator;
    this.participantService = participantService;
    this.cacheVideoServerSession = cacheVideoServerSession;
    this.wsActionRouter = wsActionRouter;
    this.wsPresenceManager = spy(wsPresenceManager);
    this.wsPresenceRepository = wsPresenceRepository;
  }

  @BeforeAll
  static void setUpConsul(ConsulMockServer consulMockServer) {
    consulMockServer.mockServiceIdResponse(UUID.randomUUID());
  }

  @BeforeEach
  void observePresence() {
    doAnswer(
            invocation -> {
              try {
                return invocation.callRealMethod();
              } finally {
                connected.release();
              }
            })
        .when(wsPresenceManager)
        .onConnect(any(), any());
    doAnswer(
            invocation -> {
              try {
                return invocation.callRealMethod();
              } finally {
                disconnected.release();
              }
            })
        .when(wsPresenceManager)
        .onDisconnect(any(), any());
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
            videoServerMonitor));
    WebSocketClient client = new WebSocketClient();
    Session session = connect(client);
    String queueId = awaitQueueId(client);
    awaitConnected(1);
    assertEquals(1, wsPresenceRepository.countOnlineByUserId(USER_ID));

    session.close();

    awaitDisconnected(1);
    assertTrue(sessions.get(queueId).isEmpty());
    assertEquals(0, wsPresenceRepository.countOnlineByUserId(USER_ID));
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
            videoServerMonitor));
    WebSocketClient client = new WebSocketClient();
    Session session = connect(client);
    String queueId = awaitQueueId(client);
    awaitConnected(1);
    assertEquals(1, wsPresenceRepository.countOnlineByUserId(USER_ID));
    assertTrue(sessions.get(queueId).isPresent());

    session.getBasicRemote().sendText("x".repeat(200_000));

    awaitDisconnected(1);
    assertTrue(sessions.get(queueId).isEmpty());
    assertEquals(0, wsPresenceRepository.countOnlineByUserId(USER_ID));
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
            videoServerMonitor));
    WebSocketClient firstClient = new WebSocketClient();
    WebSocketClient secondClient = new WebSocketClient();
    Session first = connect(firstClient);
    Session second = connect(secondClient);
    String firstQueueId = awaitQueueId(firstClient);
    String secondQueueId = awaitQueueId(secondClient);
    awaitConnected(2);
    assertEquals(2, wsPresenceRepository.countOnlineByUserId(USER_ID));
    assertEquals(2, sessions.sessionsOf(USER_ID).size());

    first.close();

    awaitDisconnected(1);
    assertTrue(sessions.get(firstQueueId).isEmpty());
    assertEquals(1, wsPresenceRepository.countOnlineByUserId(USER_ID));
    assertEquals(1, sessions.sessionsOf(USER_ID).size());
    assertTrue(sessions.get(secondQueueId).isPresent());
    assertTrue(second.isOpen());
  }

  private void awaitConnected(int count) throws InterruptedException {
    assertTrue(connected.tryAcquire(count, 30, TimeUnit.SECONDS));
  }

  private void awaitDisconnected(int count) throws InterruptedException {
    assertTrue(disconnected.tryAcquire(count, 30, TimeUnit.SECONDS));
  }

  private String awaitQueueId(WebSocketClient client) throws Exception {
    client.awaitMessages(1);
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
        VideoServerMonitor videoServerMonitor) {
      super(
          objectMapper,
          migrator,
          cacheVideoServerSession,
          participantService,
          wsActionRouter,
          wsPresenceManager,
          sessions,
          videoServerMonitor);
    }

    @Override
    protected void onSessionDisconnected(UUID queueId) {
      throw new RuntimeException("DB down");
    }
  }
}
