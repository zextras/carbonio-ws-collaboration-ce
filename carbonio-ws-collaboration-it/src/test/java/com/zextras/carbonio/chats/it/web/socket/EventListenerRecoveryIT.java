// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP.BasicProperties;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.Recoverable;
import com.rabbitmq.client.RecoveryListener;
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
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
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
  private Connection dispatcherConnection;
  private final Semaphore delivered = new Semaphore(0);

  EventListenerRecoveryIT(RabbitMqBroker broker) {
    this.broker = broker;
    this.factory = broker.connectionFactory();
  }

  private static RemoteEndpoint.Async connect(EventWebSocketSessions sessions, String userId) {
    Session session = mock(Session.class);
    Map<String, Object> userProps = new HashMap<>();
    userProps.put(EventWebSocketSessions.USER_ID_PROPERTY, userId);
    when(session.getUserProperties()).thenReturn(userProps);
    when(session.getId()).thenReturn("a1");
    when(session.isOpen()).thenReturn(true);
    when(session.getNegotiatedSubprotocol()).thenReturn("1.6.2");
    RemoteEndpoint.Async async = mock(RemoteEndpoint.Async.class);
    when(session.getAsyncRemote()).thenReturn(async);
    sessions.add(session);
    return async;
  }

  @BeforeEach
  void setUp() throws Exception {
    json = objectMapper.writeValueAsString(EVENT);
    EventWebSocketSessions sessions = new EventWebSocketSessions(mock(SessionPingManager.class));
    remote = connect(sessions, USER_A);
    doAnswer(
            invocation -> {
              delivered.release();
              return null;
            })
        .when(remote)
        .sendText(json);
    listener =
        new EventListener(
            factory.newConnection(),
            sessions,
            new WebsocketVersionMigrator(objectMapper),
            videoServerMonitor);
    listener.start();
    dispatcherConnection = factory.newConnection();
    dispatcher = new EventDispatcherRabbitMq(dispatcherConnection, objectMapper);
  }

  @AfterEach
  void tearDown() {
    dispatcher.stop();
    listener.stop();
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

  private void awaitResubscribed(String deleted) throws Exception {
    assertTimeoutPreemptively(
        Duration.ofSeconds(30),
        () -> {
          List<String> queues = consumedUserEventQueues();
          while (queues.size() != 1 || queues.contains(deleted)) {
            queues = consumedUserEventQueues();
          }
        });
  }

  private void awaitDelivered(int count) throws InterruptedException {
    assertTrue(delivered.tryAcquire(count, 30, TimeUnit.SECONDS));
  }

  private void reconnectEverything() throws Exception {
    CountDownLatch listenerRecovered = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              listenerRecovered.countDown();
              return null;
            })
        .when(videoServerMonitor)
        .onBrokerRecovered();
    CountDownLatch dispatcherRecovered = new CountDownLatch(1);
    ((Recoverable) dispatcherConnection)
        .addRecoveryListener(
            new RecoveryListener() {
              @Override
              public void handleRecovery(Recoverable recoverable) {
                dispatcherRecovered.countDown();
              }

              @Override
              public void handleRecoveryStarted(Recoverable recoverable) {}
            });
    broker.rabbitmqctl("close_all_connections", "test");
    assertTrue(listenerRecovered.await(30, TimeUnit.SECONDS));
    assertTrue(dispatcherRecovered.await(30, TimeUnit.SECONDS));
    verify(videoServerMonitor).onBrokerLost();
    assertTrue(dispatcher.isAlive());
  }

  @Test
  void afterTheBrokerDropsEveryConnection_eventsFlowAgain() throws Exception {
    dispatcher.sendToUserExchange(USER_A, EVENT);
    awaitDelivered(1);

    reconnectEverything();

    dispatcher.sendToUserExchange(USER_A, EVENT);
    awaitDelivered(1);
    verify(remote, times(2)).sendText(json);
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

    awaitDelivered(1);
    verify(remote).sendText(json);
  }

  @Test
  void afterTheBrokerDeletesTheQueue_eachEventFlowsOnceAgain_evenAfterAReconnect()
      throws Exception {
    String deleted = consumedUserEventQueues().getFirst();

    broker.rabbitmqctl("delete_queue", deleted);

    awaitResubscribed(deleted);
    dispatcher.sendToUserExchange(USER_A, EVENT);
    awaitDelivered(1);
    verify(remote).sendText(json);

    reconnectEverything();

    dispatcher.sendToUserExchange(USER_A, EVENT);
    awaitDelivered(1);
    verify(remote, times(2)).sendText(json);
  }
}
