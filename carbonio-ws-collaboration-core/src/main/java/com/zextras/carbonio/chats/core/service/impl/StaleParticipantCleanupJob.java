// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Singleton
public class StaleParticipantCleanupJob {

  private static final Duration FIRST_RUN_DELAY = Duration.ofMinutes(1);
  private static final Duration DEFAULT_DURATION = Duration.ofHours(12);

  private final ParticipantService participantService;
  private final ScheduledExecutorService scheduler;
  private final Duration staleParticipantAge;
  private final Duration cleanupInterval;

  @Inject
  public StaleParticipantCleanupJob(ParticipantService participantService, AppConfig appConfig) {
    this(
        participantService,
        appConfig,
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("StaleParticipantCleanupJob").daemon().factory()));
  }

  StaleParticipantCleanupJob(
      ParticipantService participantService,
      AppConfig appConfig,
      ScheduledExecutorService scheduler) {
    this.participantService = participantService;
    this.scheduler = scheduler;
    staleParticipantAge =
        configuredDuration(appConfig, ConfigName.STALE_PARTICIPANT_THRESHOLD_IN_HOURS);
    cleanupInterval =
        configuredDuration(appConfig, ConfigName.STALE_PARTICIPANT_CLEANUP_INTERVAL_IN_HOURS);
  }

  private static Duration configuredDuration(AppConfig appConfig, ConfigName key) {
    try {
      return appConfig
          .get(String.class, key)
          .map(StaleParticipantCleanupJob::parseHours)
          .orElse(DEFAULT_DURATION);
    } catch (IllegalArgumentException | ArithmeticException e) {
      ChatsLogger.warn(
          "Invalid hours for " + key + "; using " + DEFAULT_DURATION.toHours() + " hours");
      return DEFAULT_DURATION;
    }
  }

  private static Duration parseHours(String value) {
    long seconds = new BigDecimal(value.trim()).multiply(BigDecimal.valueOf(3600)).longValueExact();
    if (seconds <= 0) {
      throw new IllegalArgumentException("Expected positive hours");
    }
    return Duration.ofSeconds(seconds);
  }

  public void start() {
    scheduler.scheduleWithFixedDelay(
        this::runCleanup,
        FIRST_RUN_DELAY.toSeconds(),
        cleanupInterval.toSeconds(),
        TimeUnit.SECONDS);
    ChatsLogger.info(
        String.format(
            "Stale participant cleanup scheduled: threshold %ds, interval %ds",
            staleParticipantAge.toSeconds(), cleanupInterval.toSeconds()));
  }

  void runCleanup() {
    try {
      participantService.removeStaleParticipants(staleParticipantAge);
    } catch (Exception e) {
      ChatsLogger.error("Stale meeting participant cleanup failed", e);
    }
  }
}
