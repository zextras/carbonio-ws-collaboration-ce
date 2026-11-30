// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP.BasicProperties;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.chats.core.infrastructure.event.impl.EventDispatcherRabbitMq;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.web.socket.EventListener;
import com.zextras.carbonio.chats.core.web.socket.EventWebSocketSessions;
import com.zextras.carbonio.chats.core.web.socket.SessionPingManager;
import com.zextras.carbonio.chats.core.web.socket.versioning.WebsocketVersionMigrator;
import com.zextras.carbonio.chats.it.extensions.RabbitMqExtension;
import com.zextras.carbonio.chats.it.tools.RabbitMqBroker;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(RabbitMqExtension.class)
class EventListenerRecoveryIT {

  private static final String USER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final DomainEvent EVENT = DomainEvent.create().type(EventType.PONG);

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final VideoServerMonitor videoServerMonitor = mock(VideoServerMonitor.class);
  private final RabbitMqBroker broker;
  private final ConnectionFactory factory;
  private String json;
  private RemoteEndpoint.Async remote;
  private EventListener listener;
  private EventDispatcherRabbitMq dispatcher;

  EventListenerRecoveryIT(RabbitMqBroker broker) {
    this.broker = broker;
    this.factory = broker.connectionFactory();
  }

  private static RemoteEndpoint.Async connect(EventWebSocketSessions sessions, String userId) {
    Session session = mock(Session.class);
    HttpSession httpSession = mock(HttpSession.class);
    Map<String, Object> userProps = new HashMap<>();
    userProps.put(HttpSession.class.getName(), httpSession);
    when(httpSession.getAttribute("userId")).thenReturn(userId);
    when(session.getUserProperties()).thenReturn(userProps);
    when(session.getId()).thenReturn("a1");
    when(session.isOpen()).thenReturn(true);
    when(session.getNegotiatedSubprotocol()).thenReturn("1.6.2");
    RemoteEndpoint.Async async = mock(RemoteEndpoint.Async.class);
    when(session.getAsyncRemote()).thenReturn(async);
    sessions.add(session);
    return async;
  }

  private List<String> consumedUserEventQueues() throws Exception {
    return broker
        .rabbitmqctl("list_queues", "--quiet", "--no-table-headers", "name", "consumers")
        .lines()
        .map(line -> line.strip().split("\\s+"))
        .filter(queue -> queue[0].startsWith("amq.gen-") && !"0".equals(queue[1]))
        .map(queue -> queue[0])
        .toList();
  }

  @BeforeEach
  void setUp() throws Exception {
    json = objectMapper.writeValueAsString(EVENT);
    EventWebSocketSessions sessions = new EventWebSocketSessions(mock(SessionPingManager.class));
    remote = connect(sessions, USER_A);
    listener =
        new EventListener(
            factory.newConnection(),
            sessions,
            new WebsocketVersionMigrator(objectMapper),
            videoServerMonitor);
    listener.start();
    dispatcher = new EventDispatcherRabbitMq(factory.newConnection(), objectMapper);
  }

  @AfterEach
  void tearDown() {
    dispatcher.stop();
    listener.stop();
  }

  private void reconnectEverything() throws Exception {
    String beforeTheDrop = consumedUserEventQueues().getFirst();
    broker.rabbitmqctl("close_all_connections", "test");
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> verify(videoServerMonitor).onBrokerLost());
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> verify(videoServerMonitor).onBrokerRecovered());
    await()
        .atMost(Duration.ofSeconds(10))
        .until(
            this::consumedUserEventQueues,
            queues -> queues.size() == 1 && !queues.contains(beforeTheDrop));
    await().atMost(Duration.ofSeconds(10)).until(dispatcher::isAlive);
  }

  @Test
  void afterTheBrokerDropsEveryConnection_eventsFlowAgain() throws Exception {
    dispatcher.sendToUserExchange(USER_A, EVENT);
    verify(remote, timeout(5000)).sendText(json);

    reconnectEverything();

    dispatcher.sendToUserExchange(USER_A, EVENT);
    verify(remote, timeout(5000).times(2)).sendText(json);
  }

  @Test
  void anEventWithUnreadableRecipients_doesNotStopLaterEvents() throws Exception {
    try (Connection connection = factory.newConnection();
        Channel channel = connection.createChannel()) {
      channel.basicPublish(
          "wsc.events",
          "",
          new BasicProperties.Builder()
              .headers(Map.of("users", Arrays.asList((Object) null)))
              .build(),
          new byte[0]);
    }

    dispatcher.sendToUserExchange(USER_A, EVENT);

    verify(remote, timeout(5000)).sendText(json);
  }

  @Test
  void afterTheBrokerDeletesTheQueue_eachEventFlowsOnceAgain_evenAfterAReconnect()
      throws Exception {
    String deleted = consumedUserEventQueues().getFirst();

    broker.rabbitmqctl("delete_queue", deleted);

    await()
        .atMost(Duration.ofSeconds(10))
        .until(
            this::consumedUserEventQueues,
            queues -> queues.size() == 1 && !queues.contains(deleted));
    dispatcher.sendToUserExchange(USER_A, EVENT);
    verify(remote, timeout(5000)).sendText(json);

    reconnectEverything();

    dispatcher.sendToUserExchange(USER_A, EVENT);
    verify(remote, after(2000).times(2)).sendText(json);
  }
}
