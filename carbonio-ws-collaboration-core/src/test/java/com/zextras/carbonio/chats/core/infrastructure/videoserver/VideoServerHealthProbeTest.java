// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@UnitTest
class VideoServerHealthProbeTest {

  private final VideoServerService videoServerService = mock(VideoServerService.class);
  private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
  private final VideoServerHealthProbe probe =
      new VideoServerHealthProbe(videoServerService, scheduler);

  @Test
  void start_probesAtOnce_thenEveryFiveSeconds() {
    probe.start();

    verify(scheduler).scheduleWithFixedDelay(any(), eq(0L), eq(5_000L), eq(TimeUnit.MILLISECONDS));
  }

  @Test
  void eachRun_probesTheVideoServers() {
    probe.start();
    ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
    verify(scheduler).scheduleWithFixedDelay(run.capture(), eq(0L), eq(5_000L), any());

    run.getValue().run();
    run.getValue().run();

    verify(videoServerService, times(2)).probe();
  }

  @Test
  void failingRun_isContained_soTheScheduleGoesOn() {
    doThrow(new IllegalStateException("boom")).when(videoServerService).probe();

    assertDoesNotThrow(probe::probe);
  }
}
