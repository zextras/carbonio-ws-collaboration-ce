// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import com.zextras.carbonio.chats.core.config.impl.MockAppConfig;
import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.entity.Room;
import com.zextras.carbonio.chats.core.data.entity.Subscription;
import com.zextras.carbonio.chats.core.data.model.StaleParticipant;
import com.zextras.carbonio.chats.core.exception.VideoServerException;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.repository.MeetingRepository;
import com.zextras.carbonio.chats.core.repository.ParticipantRepository;
import com.zextras.carbonio.chats.core.service.MeetingService;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.RoomService;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

@UnitTest
class MeetingCleanupJobTest {

  private ScheduledExecutorService scheduler;
  private ParticipantRepository participantRepository;
  private ParticipantService participantService;
  private MeetingRepository meetingRepository;
  private MeetingService meetingService;
  private RoomService roomService;
  private MeetingCleanupJob cleaner;

  @BeforeEach
  void setUp() {
    scheduler = mock(ScheduledExecutorService.class);
    participantRepository = mock(ParticipantRepository.class);
    participantService = mock(ParticipantService.class);
    meetingRepository = mock(MeetingRepository.class);
    meetingService = mock(MeetingService.class);
    roomService = mock(RoomService.class);
    cleaner = cleanerWith(MockAppConfig.create());
  }

  private MeetingCleanupJob cleanerWith(AppConfig appConfig) {
    return new MeetingCleanupJob(
        participantRepository,
        participantService,
        meetingRepository,
        meetingService,
        roomService,
        appConfig,
        scheduler);
  }

  private static StaleParticipant staleParticipant() {
    return new StaleParticipant(
        UUID.randomUUID().toString(), UUID.randomUUID().toString(), UUID.randomUUID().toString());
  }

  private void claimReturns(StaleParticipant... participants) {
    when(participantRepository.claimStaleParticipants(Duration.ofHours(12)))
        .thenReturn(List.of(participants));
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
    verify(participantRepository).claimStaleParticipants(Duration.ofSeconds(72));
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
    verify(participantRepository).claimStaleParticipants(Duration.ofHours(12));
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
  void removesEveryParticipantUntouchedForTwelveHours() {
    StaleParticipant first = staleParticipant();
    StaleParticipant second = staleParticipant();
    claimReturns(first, second);

    cleaner.runCleanup();

    verify(participantService).removeMeetingParticipant(UUID.fromString(first.queueId()));
    verify(participantService).removeMeetingParticipant(UUID.fromString(second.queueId()));
  }

  @Test
  void logsEachRemovedParticipant() {
    StaleParticipant participant = staleParticipant();
    claimReturns(participant);

    String expected =
        String.format(
            "Removed stale participant '%s' from meeting '%s'",
            participant.userId(), participant.meetingId());

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.runCleanup();

      logger.verify(() -> ChatsLogger.info(expected));
    }
  }

  @Test
  void keepsRemovingAndLogsWhenOneRemovalFails() {
    StaleParticipant failing = staleParticipant();
    StaleParticipant next = staleParticipant();
    claimReturns(failing, next);
    VideoServerException failure = new VideoServerException("unreachable");
    doThrow(failure)
        .when(participantService)
        .removeMeetingParticipant(UUID.fromString(failing.queueId()));

    String expected =
        String.format(
            "Unable to remove inactive participant '%s' from meeting '%s': %s",
            failing.userId(), failing.meetingId(), failure.getMessage());

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.runCleanup();

      logger.verify(() -> ChatsLogger.warn(expected));
    }
    verify(participantService).removeMeetingParticipant(UUID.fromString(next.queueId()));
  }

  @Test
  void aFailingClaimDoesNotCancelLaterRuns() {
    when(participantRepository.claimStaleParticipants(any()))
        .thenThrow(new IllegalStateException("db down"));

    assertDoesNotThrow(cleaner::runCleanup);
  }

  private Meeting emptyMeetingInRoomWith(Subscription... members) {
    String roomId = UUID.randomUUID().toString();
    when(roomService.getRoom(UUID.fromString(roomId)))
        .thenReturn(Optional.of(Room.create().id(roomId).subscriptions(List.of(members))));
    return Meeting.create().id(UUID.randomUUID().toString()).roomId(roomId);
  }

  private static final Duration GRACE = Duration.ofMinutes(5);

  private void emptyActiveMeetings(Meeting... meetings) {
    when(meetingRepository.findEmptyActiveMeetings(GRACE)).thenReturn(List.of(meetings));
    when(meetingService.stopMeetingIfEmpty(any(), any(), eq(GRACE))).thenReturn(true);
  }

  private void verifyStopped(String userId, Meeting meeting) {
    verify(meetingService)
        .stopMeetingIfEmpty(UserPrincipal.create(userId), UUID.fromString(meeting.getId()), GRACE);
  }

  private static Subscription member(String userId, boolean owner) {
    return Subscription.create().userId(userId).owner(owner);
  }

  @Test
  void stopsEveryEmptyActiveMeetingAsItsOwner() {
    String owner = UUID.randomUUID().toString();
    Meeting first = emptyMeetingInRoomWith(member("member", false), member(owner, true));
    Meeting second = emptyMeetingInRoomWith(member(owner, true));
    emptyActiveMeetings(first, second);

    cleaner.runCleanup();

    verifyStopped(owner, first);
    verifyStopped(owner, second);
  }

  @Test
  void skipsAMeetingWhoseRoomHasNoOwner() {
    Meeting meeting = emptyMeetingInRoomWith(member(UUID.randomUUID().toString(), false));
    emptyActiveMeetings(meeting);

    cleaner.runCleanup();

    verify(meetingService, never()).stopMeetingIfEmpty(any(), any(), any());
  }

  @Test
  void keepsStoppingAndLogsWhenOneStopFails() {
    String owner = UUID.randomUUID().toString();
    Meeting failing = emptyMeetingInRoomWith(member(owner, true));
    Meeting next = emptyMeetingInRoomWith(member(owner, true));
    emptyActiveMeetings(failing, next);
    VideoServerException failure = new VideoServerException("unreachable");
    doThrow(failure)
        .when(meetingService)
        .stopMeetingIfEmpty(UserPrincipal.create(owner), UUID.fromString(failing.getId()), GRACE);

    String expected =
        String.format(
            "Unable to stop meeting '%s' left without participants: %s",
            failing.getId(), failure.getMessage());

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.runCleanup();

      logger.verify(() -> ChatsLogger.warn(expected));
    }
    verifyStopped(owner, next);
  }

  @Test
  void logsEachStoppedMeeting() {
    Meeting meeting = emptyMeetingInRoomWith(member(UUID.randomUUID().toString(), true));
    emptyActiveMeetings(meeting);

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.runCleanup();

      logger.verify(
          () ->
              ChatsLogger.info(
                  String.format(
                      "Stopped meeting '%s' left without participants", meeting.getId())));
    }
  }
}
