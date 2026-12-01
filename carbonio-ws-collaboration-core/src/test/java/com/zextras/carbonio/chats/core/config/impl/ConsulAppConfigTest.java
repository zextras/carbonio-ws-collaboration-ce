// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.config.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.google.common.io.BaseEncoding;
import com.orbitz.consul.Consul;
import com.orbitz.consul.KeyValueClient;
import com.orbitz.consul.cache.ConsulCache.Listener;
import com.orbitz.consul.cache.KVCache;
import com.orbitz.consul.model.kv.ImmutableValue;
import com.orbitz.consul.model.kv.Value;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigContribution;
import com.zextras.carbonio.chats.core.config.ConfigName;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.MockedStatic.Verification;
import org.mockito.Mockito;

@UnitTest
class ConsulAppConfigTest {

  private final AppConfig appConfig;
  private final Consul consulClient;
  private final KeyValueClient keyValueClient;

  public ConsulAppConfigTest() {
    Consul.NetworkTimeoutConfig networkTimeoutConfig = mock(Consul.NetworkTimeoutConfig.class);
    when(networkTimeoutConfig.getClientReadTimeoutMillis()).thenReturn(20000);
    keyValueClient = mock(KeyValueClient.class, RETURNS_DEEP_STUBS);

    when(keyValueClient.getNetworkTimeoutConfig()).thenReturn(networkTimeoutConfig);
    consulClient = mock(Consul.class);
    when(consulClient.keyValueClient()).thenReturn(keyValueClient);
    appConfig =
        Optional.of(
                ConsulAppConfig.create(
                    consulClient, "TOKEN", List.of(new CoreConfigContribution())))
            .orElseThrow();
  }

  @Nested
  @DisplayName("Load required configurations tests")
  class LoadRequiredConfigurationsTests {

    @Test
    @DisplayName("Correctly retrieves required configurations and cache them")
    public void loadConfigurations_testOk() {
      KVCache kvCache = mock(KVCache.class);
      try (MockedStatic<KVCache> kvCacheMockedStatic = Mockito.mockStatic(KVCache.class)) {
        kvCacheMockedStatic
            .when((Verification) KVCache.newCache(eq(keyValueClient), anyString(), eq(10)))
            .thenReturn(kvCache);
        ArgumentCaptor<Listener> listenerArgumentCaptor = ArgumentCaptor.forClass(Listener.class);

        appConfig.load();

        // 5 distinct KV prefixes: carbonio-ws-collaboration/, carbonio-ws-collaboration-db/,
        // carbonio-message-broker/, carbonio-message-dispatcher-db/, carbonio-videoserver/
        verify(kvCache, times(5)).addListener(listenerArgumentCaptor.capture());
        Listener<String, Value> listener = listenerArgumentCaptor.getValue();
        assertNotNull(listener);
        listener.notify(
            Map.of(
                "db-username",
                ImmutableValue.builder()
                    .key("carbonio-ws-collaboration-db/db-username")
                    .value(
                        Base64.getEncoder()
                            .encodeToString("username".getBytes(StandardCharsets.UTF_8)))
                    .createIndex(0L)
                    .modifyIndex(0L)
                    .lockIndex(0L)
                    .flags(0L)
                    .build()));
        Optional<String> username = appConfig.get(String.class, ConfigName.DATABASE_USERNAME);
        assertTrue(username.isPresent());
        assertEquals("username", username.get());
      }
    }
  }

  @Nested
  @DisplayName("Get attribute tests")
  class GetAttributesTests {

    @Test
    @DisplayName("Correctly retrieves an attribute")
    public void getAttribute_testOk() {
      Value mockValue =
          ImmutableValue.builder()
              .key("carbonio-ws-collaboration-db/db-password")
              .value(BaseEncoding.base64().encode("testpsw".getBytes(StandardCharsets.UTF_8)))
              .createIndex(0L)
              .modifyIndex(0L)
              .lockIndex(0L)
              .flags(0L)
              .build();
      when(keyValueClient.getValue("carbonio-ws-collaboration-db/db-password"))
          .thenReturn(Optional.of(mockValue));
      appConfig.load();
      Optional<String> configValue;
      configValue = appConfig.get(String.class, ConfigName.DATABASE_PASSWORD);
      assertTrue(configValue.isPresent());
      assertEquals("testpsw", configValue.get());

      configValue = appConfig.get(String.class, ConfigName.DATABASE_PASSWORD);
      assertTrue(configValue.isPresent());
      assertEquals("testpsw", configValue.get());

      verify(keyValueClient, times(1)).getValue("carbonio-ws-collaboration-db/db-password");
      // 5 KVCache prefixes loaded by load() + 1 direct getValue() call = 6
      verify(consulClient, times(6)).keyValueClient();
    }

    @Test
    @DisplayName("Returns en empty optional if the attribute was not retrieved")
    public void getAttribute_testNotRetrieved() {
      when(keyValueClient.getValueAsString("carbonio-ws-collaboration-db/db-password"))
          .thenReturn(Optional.empty());

      Optional<String> configValue = appConfig.get(String.class, ConfigName.DATABASE_PASSWORD);
      assertTrue(configValue.isEmpty());

      verify(keyValueClient, times(1)).getValue("carbonio-ws-collaboration-db/db-password");
      verify(consulClient, times(1)).keyValueClient();
      verifyNoMoreInteractions(keyValueClient, consulClient);
    }

    @Test
    @DisplayName("Returns en empty optional if and exception is thrown")
    public void getAttribute_testException() {
      when(keyValueClient.getValueAsString("carbonio-ws-collaboration-db/db-password"))
          .thenThrow(new RuntimeException());

      Optional<String> configValue = appConfig.get(String.class, ConfigName.DATABASE_PASSWORD);
      assertTrue(configValue.isEmpty());

      verify(keyValueClient, times(1)).getValue("carbonio-ws-collaboration-db/db-password");
      verify(consulClient, times(1)).keyValueClient();
      verifyNoMoreInteractions(keyValueClient, consulClient);
    }
  }

  @Nested
  @DisplayName("Creation tests")
  class CreationTests {

    private final ConfigContribution duplicate =
        new ConfigContribution() {
          @Override
          public Map<String, String> consulKvMappings() {
            return Map.of("DATABASE_USERNAME", "other/db-username");
          }
        };

    private final List<ConfigContribution> duplicateCatalog =
        List.of(new CoreConfigContribution(), duplicate);

    @Test
    @DisplayName("A duplicate Consul KV mapping is rejected when a client is provided")
    void create_withClient_duplicateKeyThrows() {
      IllegalStateException exception =
          assertThrows(
              IllegalStateException.class,
              () -> ConsulAppConfig.create(consulClient, "TOKEN", duplicateCatalog));
      assertTrue(exception.getMessage().contains("DATABASE_USERNAME"));
    }

    @Test
    @DisplayName("A duplicate Consul KV mapping is rejected regardless of Consul reachability")
    void create_withHost_duplicateKeyThrows() {
      IllegalStateException exception =
          assertThrows(
              IllegalStateException.class,
              () -> ConsulAppConfig.create("127.0.0.1", 1, "TOKEN", duplicateCatalog));
      assertTrue(exception.getMessage().contains("DATABASE_USERNAME"));
    }

    @Test
    @DisplayName("A duplicate Consul KV mapping is rejected even without a token")
    void create_nullToken_duplicateKeyThrows() {
      assertThrows(
          IllegalStateException.class,
          () -> ConsulAppConfig.create(consulClient, null, duplicateCatalog));
      assertThrows(
          IllegalStateException.class,
          () -> ConsulAppConfig.create("127.0.0.1", 1, null, duplicateCatalog));
    }

    @Test
    @DisplayName("An unreachable Consul is skipped with a null config")
    void create_withHost_unreachableConsulReturnsNull() {
      assertNull(
          ConsulAppConfig.create("127.0.0.1", 1, "TOKEN", List.of(new CoreConfigContribution())));
    }
  }

  @Nested
  @DisplayName("Consul ACL token transport tests")
  class TokenTransportTests {

    private record RecordedRequest(String path, String query, String consulToken) {}

    @Test
    @DisplayName(
        "Sends the ACL token in the X-Consul-Token header, never as a token query parameter")
    void get_sendsTokenAsHeader() throws IOException {
      List<RecordedRequest> kvRequests = new CopyOnWriteArrayList<>();
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/v1/status/leader", exchange -> respond(exchange, "\"127.0.0.1:8300\""));
      server.createContext(
          "/v1/kv/",
          exchange -> {
            kvRequests.add(
                new RecordedRequest(
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders().getFirst("X-Consul-Token")));
            respond(
                exchange,
                "[{\"LockIndex\":0,\"Key\":\"carbonio-ws-collaboration-db/db-password\",\"Flags\":0,"
                    + "\"Value\":\""
                    + Base64.getEncoder().encodeToString("testpsw".getBytes(StandardCharsets.UTF_8))
                    + "\",\"CreateIndex\":1,\"ModifyIndex\":1}]");
          });
      server.start();
      try {
        AppConfig config =
            ConsulAppConfig.create(
                "127.0.0.1",
                server.getAddress().getPort(),
                "SECRET-TOKEN",
                List.of(new CoreConfigContribution()));
        assertNotNull(config);

        Optional<String> password = config.get(String.class, ConfigName.DATABASE_PASSWORD);

        assertEquals(Optional.of("testpsw"), password);
        assertEquals(1, kvRequests.size());
        RecordedRequest request = kvRequests.get(0);
        assertEquals("/v1/kv/carbonio-ws-collaboration-db/db-password", request.path());
        assertEquals("SECRET-TOKEN", request.consulToken());
        assertTrue(
            request.query() == null || !request.query().matches("(^|.*&)token=.*"),
            "token must not travel as a query parameter, query was: " + request.query());
      } finally {
        server.stop(0);
      }
    }

    private void respond(HttpExchange exchange, String json) throws IOException {
      byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, bytes.length);
      try (var body = exchange.getResponseBody()) {
        body.write(bytes);
      }
    }
  }
}
