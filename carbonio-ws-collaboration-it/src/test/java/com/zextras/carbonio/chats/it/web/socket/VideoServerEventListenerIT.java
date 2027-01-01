// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.web.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.Recoverable;
import com.rabbitmq.client.RecoveryListener;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.async.model.MeetingVideoWatchedChanged;
import com.zextras.carbonio.chats.core.infrastructure.event.EventDispatcher;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerEventListener;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerService;
import com.zextras.carbonio.chats.it.extensions.RabbitMqExtension;
import com.zextras.carbonio.chats.it.tools.RabbitMqBroker;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

@ExtendWith(RabbitMqExtension.class)
class VideoServerEventListenerIT {

  private static final byte[] HEARTBEAT =
      "{\"type\":256,\"emitter\":\"vs-1\"}".getBytes(StandardCharsets.UTF_8);

  private static final long SAFETY_NET_SECONDS = 30;

  private final EventDispatcher eventDispatcher = mock(EventDispatcher.class);
  private final Semaphore heartbeats = new Semaphore(0);
  private final RabbitMqBroker rabbit;
  private final ConnectionFactory broker;
  private Connection connection;
  private VideoServerEventListener listener;

  VideoServerEventListenerIT(RabbitMqBroker broker) {
    this.rabbit = broker;
    this.broker = broker.connectionFactory();
  }

  private void awaitHeartbeat() throws InterruptedException {
    assertTrue(heartbeats.tryAcquire(SAFETY_NET_SECONDS, TimeUnit.SECONDS));
  }

  private long consumers() throws Exception {
    return rabbit
        .rabbitmqctl("-q", "list_consumers", "--no-table-headers", "queue_name")
        .lines()
        .filter(line -> line.strip().startsWith("wsc.videoserver-events"))
        .count();
  }

  private void publishHeartbeat(String exchange, String routingKey) throws Exception {
    try (Connection janus = broker.newConnection();
        Channel channel = janus.createChannel()) {
      channel.basicPublish(exchange, routingKey, null, HEARTBEAT);
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    doAnswer(
            invocation -> {
              heartbeats.release();
              return null;
            })
        .when(eventDispatcher)
        .sendVideoServerHeartbeat("vs-1");
    connection = broker.newConnection();
    listener =
        new VideoServerEventListener(
            connection.createChannel(),
            eventDispatcher,
            new ObjectMapper(),
            mock(VideoServerService.class));
    listener.start();
  }

  @AfterEach
  void tearDown() {
    listener.stop();
  }

  @Test
  void anEventOnTheLegacyJanusExchange_reachesTheListener_onABrokerRefusingTransientSharedQueues()
      throws Exception {
    publishHeartbeat("janus-exchange", "janus-events");

    awaitHeartbeat();
  }

  @Test
  void anEventOnTheExchangeJanusDeclares_reachesTheListener() throws Exception {
    try (Connection janus = broker.newConnection();
        Channel channel = janus.createChannel()) {
      channel.exchangeDeclare("videoserver.events", "fanout", false, false, false, null);
      channel.basicPublish("videoserver.events", "janus-events", null, HEARTBEAT);
    }

    awaitHeartbeat();
  }

  @Test
  void afterTheBrokerDropsEveryConnection_theListenerConsumesAgain_once() throws Exception {
    CountDownLatch recovered = new CountDownLatch(1);
    ((Recoverable) connection)
        .addRecoveryListener(
            new RecoveryListener() {
              @Override
              public void handleRecovery(Recoverable recoverable) {
                recovered.countDown();
              }

              @Override
              public void handleRecoveryStarted(Recoverable recoverable) {}
            });
    rabbit.rabbitmqctl("close_all_connections", "test");
    assertTrue(recovered.await(SAFETY_NET_SECONDS, TimeUnit.SECONDS));

    publishHeartbeat("janus-exchange", "janus-events");

    awaitHeartbeat();
    assertEquals(1, consumers());
  }

  @Test
  void anUnwatchedEventFromJanus_reachesOnlyThePublisher() throws Exception {
    UUID userId = UUID.randomUUID();
    UUID meetingId = UUID.randomUUID();
    String unwatched =
        "{\"emitter\":\"vs-1\",\"type\":64,\"timestamp\":1767000000123456,\"opaque_id\":\"vo/%s/%s\",\"event\":{\"plugin\":\"janus.plugin.videoroom\",\"data\":{\"event\":\"unwatched\",\"room\":1234,\"id\":5678}}}"
            .formatted(userId, meetingId);
    try (Connection janus = broker.newConnection();
        Channel channel = janus.createChannel()) {
      channel.basicPublish(
          "janus-exchange", "janus-events", null, unwatched.getBytes(StandardCharsets.UTF_8));
    }

    ArgumentCaptor<MeetingVideoWatchedChanged> event =
        ArgumentCaptor.forClass(MeetingVideoWatchedChanged.class);
    verify(eventDispatcher, timeout(SAFETY_NET_SECONDS * 1000))
        .sendToUserExchange(eq(userId.toString()), event.capture());
    assertEquals(EventType.MEETING_VIDEO_WATCHED_CHANGED, event.getValue().getType());
    assertEquals(meetingId, event.getValue().getMeetingId());
    assertEquals(userId, event.getValue().getUserId());
    assertFalse(event.getValue().isWatched());
    assertEquals(1767000000123456L, event.getValue().getChangedAt());
    verify(eventDispatcher, never()).sendToUserExchange(anyList(), any(DomainEvent.class));
    verify(eventDispatcher, times(1)).sendToUserExchange(anyString(), any(DomainEvent.class));
  }
}
