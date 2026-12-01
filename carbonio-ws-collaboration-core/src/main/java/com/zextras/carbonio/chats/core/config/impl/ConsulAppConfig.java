// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.config.impl;

import com.orbitz.consul.Consul;
import com.orbitz.consul.cache.ConsulCache;
import com.orbitz.consul.cache.KVCache;
import com.orbitz.consul.config.CacheConfig;
import com.orbitz.consul.config.ClientConfig;
import com.orbitz.consul.model.kv.Value;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigContribution;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import jakarta.annotation.Nullable;
import java.net.URL;
import java.time.Duration;
import java.util.*;

public class ConsulAppConfig extends AppConfig {

  private static final AppConfigType CONFIG_TYPE = AppConfigType.CONSUL;
  private static final int CONSUL_CLIENT_READ_TIMEOUT_SECONDS = 15;
  private static final int CONSUL_CONFIG_WATCH_SECONDS = 10;

  private final Consul consulClient;
  private final List<KVCache> kvCacheList;
  private final Map<String, String> cache;
  private final Map<String, String> namesMapping;

  private boolean loaded = false;

  private ConsulAppConfig(Consul consulClient, Map<String, String> namesMapping) {
    super();
    this.consulClient = consulClient;
    this.kvCacheList = new ArrayList<>();
    this.cache = new HashMap<>();
    this.namesMapping = namesMapping;

    namesMapping.values().forEach(consulName -> cache.put(consulName, null));
  }

  private static Map<String, String> mergeConsulKvMappings(Collection<ConfigContribution> catalog) {
    Map<String, String> merged = new HashMap<>();
    catalog.forEach(
        contribution ->
            contribution
                .consulKvMappings()
                .forEach(
                    (name, consulName) -> {
                      if (merged.containsKey(name)) {
                        throw new IllegalStateException(
                            "Duplicate Consul KV mapping for config key " + name);
                      }
                      merged.put(name, consulName);
                    }));
    return merged;
  }

  /**
   * Creates a Consul-backed config on top of an existing client. The client must already carry the
   * ACL token (for instance built with {@link Consul.Builder#withTokenAuth(String)}): this config
   * never adds it to the requests itself. {@code consulToken} is only checked for presence.
   */
  public static AppConfig create(
      Consul consulClient, @Nullable String consulToken, Collection<ConfigContribution> catalog) {
    return createWithMappings(consulClient, consulToken, mergeConsulKvMappings(catalog));
  }

  private static AppConfig createWithMappings(
      Consul consulClient, @Nullable String consulToken, Map<String, String> namesMapping) {
    if (consulToken == null) {
      ChatsLogger.warn("Consul token not found");
      return null;
    }
    return new ConsulAppConfig(consulClient, namesMapping);
  }

  public static AppConfig create(
      String consulHost,
      Integer consulPort,
      @Nullable String consulToken,
      Collection<ConfigContribution> catalog) {
    Map<String, String> namesMapping = mergeConsulKvMappings(catalog);
    if (consulToken == null) {
      ChatsLogger.warn("Consul token not found");
      return null;
    }
    try {
      return createWithMappings(
          Consul.builder()
              .withUrl(new URL("http", consulHost, consulPort, ""))
              // X-Consul-Token header: the token query parameter is deprecated by Consul
              .withTokenAuth(consulToken)
              .withReadTimeoutMillis(CONSUL_CLIENT_READ_TIMEOUT_SECONDS * 1000)
              .withClientConfiguration(
                  new ClientConfig(
                      CacheConfig.builder()
                          .withMinDelayBetweenRequests(Duration.ofSeconds(60))
                          .withMinDelayOnEmptyResult(Duration.ofSeconds(30))
                          .withBackOffDelay(Duration.ofSeconds(30))
                          .build()))
              .build(),
          consulToken,
          namesMapping);
    } catch (Exception e) {
      ChatsLogger.warn("Unable to connect to Consul", e);
      return null;
    }
  }

  @Override
  public AppConfig load() {
    try {
      namesMapping.values().stream()
          .map(consulName -> consulName.substring(0, consulName.indexOf("/") + 1))
          .distinct()
          .forEach(
              prefix -> {
                KVCache kvCache =
                    KVCache.newCache(
                        consulClient.keyValueClient(), prefix, CONSUL_CONFIG_WATCH_SECONDS);
                kvCache.addListener(values -> values.values().forEach(this::addToCache));
                kvCache.start();
                kvCacheList.add(kvCache);
              });
      loaded = true;
      ChatsLogger.info("Consul config loaded");
    } catch (Exception e) {
      loaded = false;
      kvCacheList.forEach(ConsulCache::close);
      ChatsLogger.warn("Error while loading consul config", e);
    }
    return this;
  }

  private void addToCache(@Nullable Value value) {
    if (value != null && cache.containsKey(value.getKey())) {
      cache.put(value.getKey(), value.getValueAsString().orElse(null));
    }
  }

  @Override
  public boolean isLoaded() {
    return loaded;
  }

  @Override
  protected <T> Optional<T> getConfigByImplementation(Class<T> clazz, String key) {
    String consulName = namesMapping.get(key);
    if (consulName == null) {
      return Optional.empty();
    }
    try {
      cache.computeIfAbsent(
          consulName,
          cacheKey ->
              consulClient
                  .keyValueClient()
                  .getValue(cacheKey)
                  .flatMap(Value::getValueAsString)
                  .orElse(null));
      return Optional.ofNullable(cache.get(consulName))
          .map(configValue -> castToGeneric(clazz, configValue));
    } catch (RuntimeException ex) {
      ChatsLogger.debug(
          String.format(
              "Error while reading %s from consul config: %s: %s",
              key, ex.getClass().getSimpleName(), ex.getMessage()));
      return Optional.empty();
    }
  }

  @Override
  protected boolean setConfigByImplementation(String key, String value) {
    return false;
  }

  @Override
  public AppConfigType getType() {
    return CONFIG_TYPE;
  }
}
