// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import com.zextras.carbonio.chats.core.config.impl.MockAppConfig;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import java.time.Duration;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@UnitTest
class StaleParticipantCleanupJobTest {

  private ScheduledExecutorService scheduler;
  private ParticipantService participantService;
  private StaleParticipantCleanupJob cleaner;

  @BeforeEach
  void setUp() {
    scheduler = mock(ScheduledExecutorService.class);
    participantService = mock(ParticipantService.class);
    cleaner = cleanerWith(MockAppConfig.create());
  }

  private StaleParticipantCleanupJob cleanerWith(AppConfig appConfig) {
    return new StaleParticipantCleanupJob(participantService, appConfig, scheduler);
  }

  @Test
  void runsOneMinuteAfterStartThenEveryTwelveHoursByDefault() {
    cleaner.start();

    verifySchedule(Duration.ofHours(12));
  }

  @Test
  void usesConfiguredThresholdAndIntervalIndependently() {
    cleaner =
        cleanerWith(
            MockAppConfig.create()
                .set(ConfigName.STALE_PARTICIPANT_THRESHOLD_IN_HOURS, "0.02")
                .set(ConfigName.STALE_PARTICIPANT_CLEANUP_INTERVAL_IN_HOURS, "0.005"));

    cleaner.start();
    cleaner.runCleanup();

    verifySchedule(Duration.ofSeconds(18));
    verify(participantService).removeStaleParticipants(Duration.ofSeconds(72));
  }

  @Test
  void fallsBackToDefaultsForInvalidValues() {
    cleaner =
        cleanerWith(
            MockAppConfig.create()
                .set(ConfigName.STALE_PARTICIPANT_THRESHOLD_IN_HOURS, "invalid")
                .set(ConfigName.STALE_PARTICIPANT_CLEANUP_INTERVAL_IN_HOURS, "0"));

    cleaner.start();
    cleaner.runCleanup();

    verifySchedule(Duration.ofHours(12));
    verify(participantService).removeStaleParticipants(Duration.ofHours(12));
  }

  private void verifySchedule(Duration interval) {
    verify(scheduler)
        .scheduleWithFixedDelay(
            any(Runnable.class),
            eq(Duration.ofMinutes(1).toSeconds()),
            eq(interval.toSeconds()),
            eq(TimeUnit.SECONDS));
  }

  @Test
  void aFailedCleanupDoesNotCancelLaterRuns() {
    Duration threshold = Duration.ofHours(12);
    doThrow(new IllegalStateException("db down"))
        .doNothing()
        .when(participantService)
        .removeStaleParticipants(threshold);

    assertDoesNotThrow(cleaner::runCleanup);
    cleaner.runCleanup();

    verify(participantService, times(2)).removeStaleParticipants(threshold);
  }
}
