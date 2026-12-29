// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.Inject;
import com.google.inject.name.Named;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.Delivery;
import com.rabbitmq.client.Recoverable;
import com.rabbitmq.client.RecoveryListener;
import com.zextras.carbonio.async.model.DomainEvent;
import com.zextras.carbonio.async.model.EventType;
import com.zextras.carbonio.chats.core.infrastructure.event.EventDispatcher;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class UserEventQueues {

  private static final String EXCHANGE = "wsc.events";
  private static final String USERS_HEADER = "users";
  private static final long SAFETY_NET_SECONDS = 30;
  private static final DomainEvent FENCE = DomainEvent.create().type(EventType.PONG);

  private final ConnectionFactory connectionFactory;
  private final EventDispatcher eventDispatcher;
  private final Connection publisherConnection;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final Map<String, String> userByQueue = new ConcurrentHashMap<>();
  private final Map<String, BlockingQueue<Delivery>> deliveries = new ConcurrentHashMap<>();
  private Channel channel;

  @Inject
  public UserEventQueues(
      ConnectionFactory connectionFactory,
      EventDispatcher eventDispatcher,
      @Named("publisher") Connection publisherConnection) {
    this.connectionFactory = connectionFactory;
    this.eventDispatcher = eventDispatcher;
    this.publisherConnection = publisherConnection;
  }

  public void awaitDispatcherAlive() throws InterruptedException {
    if (eventDispatcher.isAlive()) return;
    CountDownLatch recovered = new CountDownLatch(1);
    RecoveryListener listener =
        new RecoveryListener() {
          @Override
          public void handleRecovery(Recoverable recoverable) {
            recovered.countDown();
          }

          @Override
          public void handleRecoveryStarted(Recoverable recoverable) {}
        };
    Recoverable recoverable = (Recoverable) publisherConnection;
    recoverable.addRecoveryListener(listener);
    try {
      if (!eventDispatcher.isAlive() && !recovered.await(SAFETY_NET_SECONDS, TimeUnit.SECONDS)) {
        throw new AssertionError("the event dispatcher did not recover the broker connection");
      }
    } finally {
      recoverable.removeRecoveryListener(listener);
    }
  }

  public String queueFor(String userId) throws IOException, TimeoutException, InterruptedException {
    awaitDispatcherAlive();
    Channel current = channel();
    current.exchangeDeclare(EXCHANGE, BuiltinExchangeType.FANOUT, true);
    String queue = current.queueDeclare().getQueue();
    current.queueBind(queue, EXCHANGE, "");
    userByQueue.put(queue, userId);
    BlockingQueue<Delivery> received = new LinkedBlockingQueue<>();
    deliveries.put(queue, received);
    current.basicConsume(
        queue,
        true,
        (tag, delivery) -> {
          if (isFor(delivery, userId)) received.add(delivery);
        },
        tag -> {});
    return queue;
  }

  public Delivery next(String queue) throws InterruptedException {
    Delivery delivery = deliveries.get(queue).poll(SAFETY_NET_SECONDS, TimeUnit.SECONDS);
    if (delivery == null) throw new AssertionError("no WS event received on " + queue);
    return delivery;
  }

  public List<Delivery> drain(String queue) throws InterruptedException {
    eventDispatcher.sendToUserExchange(userByQueue.get(queue), FENCE);
    List<Delivery> events = new ArrayList<>();
    while (true) {
      Delivery delivery = next(queue);
      if (isFence(delivery)) return events;
      events.add(delivery);
    }
  }

  private boolean isFence(Delivery delivery) {
    try {
      return "Pong".equals(objectMapper.readTree(delivery.getBody()).path("type").asText());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static boolean isFor(Delivery delivery, String userId) {
    Map<String, Object> headers = delivery.getProperties().getHeaders();
    return headers != null
        && headers.get(USERS_HEADER) instanceof List<?> users
        && users.stream().anyMatch(user -> user.toString().equals(userId));
  }

  private synchronized Channel channel() throws IOException, TimeoutException {
    if (channel == null || !channel.isOpen()) {
      ConnectionFactory factory = connectionFactory.clone();
      // a recovered connection would declare its queues again after the broker reset of each class
      factory.setAutomaticRecoveryEnabled(false);
      factory.setTopologyRecoveryEnabled(false);
      channel = factory.newConnection("it-user-event-queues").createChannel();
    }
    return channel;
  }
}
