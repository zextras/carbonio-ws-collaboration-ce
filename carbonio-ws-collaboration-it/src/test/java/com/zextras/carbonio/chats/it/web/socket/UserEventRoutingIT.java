// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.ConnectionFactory;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.chats.core.infrastructure.event.impl.EventDispatcherRabbitMq;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.infrastructure.websocket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.infrastructure.websocket.SessionPingManager;
import com.zextras.carbonio.chats.core.web.socket.EventListener;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import com.zextras.carbonio.chats.it.extensions.RabbitMqExtension;
import com.zextras.carbonio.chats.it.tools.RabbitMqBroker;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(RabbitMqExtension.class)
class UserEventRoutingIT {

  private static final String USER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final String USER_B = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb";
  private static final String USER_C = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  private static final DomainEvent EVENT = DomainEvent.create().type(EventType.PONG);
  private static final DomainEvent FENCE = DomainEvent.create().type(EventType.PING);
  private static final long SAFETY_NET_SECONDS = 30;

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final ConnectionFactory broker;
  private Instance first;
  private Instance second;
  private EventDispatcherRabbitMq dispatcher;
  private String json;
  private String fence;

  private record Instance(
      EventWebSocketSessions sessions,
      EventListener listener,
      BlockingQueue<String> videoServerCalls) {}

  private record Client(RemoteEndpoint.Async remote, BlockingQueue<String> texts) {
    String next() throws InterruptedException {
      String text = texts.poll(SAFETY_NET_SECONDS, TimeUnit.SECONDS);
      if (text == null) throw new AssertionError("no event received");
      return text;
    }
  }

  private static String nextCall(Instance instance) throws InterruptedException {
    String call = instance.videoServerCalls().poll(SAFETY_NET_SECONDS, TimeUnit.SECONDS);
    if (call == null) throw new AssertionError("no video server call received");
    return call;
  }

  UserEventRoutingIT(RabbitMqBroker broker) {
    this.broker = broker.connectionFactory();
  }

  @BeforeEach
  void setUp() throws Exception {
    first = startInstance();
    second = startInstance();
    dispatcher = new EventDispatcherRabbitMq(broker.newConnection(), objectMapper);
    json = objectMapper.writeValueAsString(EVENT);
    fence = objectMapper.writeValueAsString(FENCE);
  }

  @AfterEach
  void tearDown() {
    dispatcher.stop();
    first.listener().stop();
    second.listener().stop();
  }

  private Instance startInstance() throws Exception {
    EventWebSocketSessions sessions = new EventWebSocketSessions(mock(SessionPingManager.class));
    VideoServerMonitor videoServerMonitor = mock(VideoServerMonitor.class);
    BlockingQueue<String> videoServerCalls = new LinkedBlockingQueue<>();
    doAnswer(
            invocation -> {
              videoServerCalls.add("heartbeat:" + invocation.getArgument(0));
              return null;
            })
        .when(videoServerMonitor)
        .onHeartbeat(anyString());
    doAnswer(
            invocation -> {
              videoServerCalls.add("shutdown:" + invocation.getArgument(0));
              return null;
            })
        .when(videoServerMonitor)
        .onShutdown(anyString());
    doAnswer(
            invocation -> {
              videoServerCalls.add("started:" + invocation.getArgument(0));
              return null;
            })
        .when(videoServerMonitor)
        .onStarted(anyString());
    EventListener listener =
        new EventListener(
            broker.newConnection(),
            sessions,
            new WebsocketVersionMigrator(objectMapper),
            videoServerMonitor);
    listener.start();
    return new Instance(sessions, listener, videoServerCalls);
  }

  private static Client connect(Instance instance, String sessionId, String userId) {
    Session session = mock(Session.class);
    Map<String, Object> userProps = new HashMap<>();
    userProps.put(EventWebSocketSessions.USER_ID_PROPERTY, userId);
    when(session.getUserProperties()).thenReturn(userProps);
    when(session.getId()).thenReturn(sessionId);
    when(session.isOpen()).thenReturn(true);
    when(session.getNegotiatedSubprotocol()).thenReturn("1.6.2");
    RemoteEndpoint.Async remote = mock(RemoteEndpoint.Async.class);
    BlockingQueue<String> texts = new LinkedBlockingQueue<>();
    doAnswer(
            invocation -> {
              texts.add(invocation.getArgument(0));
              return null;
            })
        .when(remote)
        .sendText(anyString());
    when(session.getAsyncRemote()).thenReturn(remote);
    instance.sessions().add(session);
    return new Client(remote, texts);
  }

  private void assertReceivedNothingBeforeTheFence(Client client, String userId) throws Exception {
    dispatcher.sendToUserExchange(userId, FENCE);
    assertEquals(fence, client.next());
  }

  @Test
  void anEventForAUser_reachesTheirSessionsOnEveryInstanceOnly() throws Exception {
    Client userAOnFirst = connect(first, "a1", USER_A);
    Client userAOnSecond = connect(second, "a2", USER_A);
    Client userBOnFirst = connect(first, "b1", USER_B);

    dispatcher.sendToUserExchange(USER_A, EVENT);

    assertEquals(json, userAOnFirst.next());
    assertEquals(json, userAOnSecond.next());
    assertReceivedNothingBeforeTheFence(userBOnFirst, USER_B);
  }

  @Test
  void aVideoServerHeartbeat_reachesTheHealthMonitorOfEveryInstance() throws Exception {
    dispatcher.sendVideoServerHeartbeat("vs-1");

    assertEquals("heartbeat:vs-1", nextCall(first));
    assertEquals("heartbeat:vs-1", nextCall(second));
  }

  @Test
  void aVideoServerShutdown_reachesTheHealthMonitorOfEveryInstance() throws Exception {
    dispatcher.sendVideoServerShutdown("vs-1");

    assertEquals("shutdown:vs-1", nextCall(first));
    assertEquals("shutdown:vs-1", nextCall(second));
  }

  @Test
  void aVideoServerStartup_reachesTheHealthMonitorOfEveryInstance() throws Exception {
    dispatcher.sendVideoServerStarted("vs-1");

    assertEquals("started:vs-1", nextCall(first));
    assertEquals("started:vs-1", nextCall(second));
  }

  @Test
  void anEventForSeveralUsers_reachesEachOfThemOnEveryInstanceOnce() throws Exception {
    Client userAOnFirst = connect(first, "a1", USER_A);
    Client userBOnSecond = connect(second, "b2", USER_B);
    Client userCOnFirst = connect(first, "c1", USER_C);

    dispatcher.sendToUserExchange(List.of(USER_A, USER_B), EVENT);

    assertEquals(json, userAOnFirst.next());
    assertEquals(json, userBOnSecond.next());
    assertReceivedNothingBeforeTheFence(userCOnFirst, USER_C);
    assertReceivedNothingBeforeTheFence(userAOnFirst, USER_A);
  }

  @Test
  void aSessionTargetedEvent_reachesOnlyThatSessionWhicheverInstanceHoldsIt() throws Exception {
    Client userAOnFirst = connect(first, "a1", USER_A);
    Client userAOnSecond = connect(second, "a2", USER_A);

    dispatcher.sendToUserQueue(USER_A, "a2", EVENT);

    assertEquals(json, userAOnSecond.next());
    dispatcher.sendToUserExchange(USER_A, FENCE);
    assertEquals(fence, userAOnFirst.next());
  }

  @Test
  void anEventForThousandsOfUsers_reachesTheFirstAndTheLast_inMessagesTheBrokerAccepts()
      throws Exception {
    Client userAOnFirst = connect(first, "a1", USER_A);
    Client userBOnSecond = connect(second, "b2", USER_B);
    List<String> users = new ArrayList<>(List.of(USER_A));
    Stream.generate(() -> UUID.randomUUID().toString()).limit(9_998).forEach(users::add);
    users.add(USER_B);

    dispatcher.sendToUserExchange(users, EVENT);

    assertEquals(json, userAOnFirst.next());
    assertEquals(json, userBOnSecond.next());
  }
}
