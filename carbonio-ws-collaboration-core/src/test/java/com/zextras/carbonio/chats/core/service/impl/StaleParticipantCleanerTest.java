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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

@UnitTest
class StaleParticipantCleanerTest {

  private ScheduledExecutorService scheduler;
  private ParticipantRepository participantRepository;
  private ParticipantService participantService;
  private MeetingRepository meetingRepository;
  private MeetingService meetingService;
  private RoomService roomService;
  private StaleParticipantCleaner cleaner;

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

  private StaleParticipantCleaner cleanerWith(AppConfig appConfig) {
    return new StaleParticipantCleaner(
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
    when(participantRepository.claimStale(Duration.ofHours(12))).thenReturn(List.of(participants));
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
    cleaner.run();

    verifySchedule(Duration.ofSeconds(18));
    verify(participantRepository).claimStale(Duration.ofSeconds(72));
  }

  @Test
  void fallsBackToDefaultsForInvalidValues() {
    cleaner =
        cleanerWith(
            MockAppConfig.create()
                .set(ConfigName.STALE_PARTICIPANT_THRESHOLD_IN_HOURS, "invalid")
                .set(ConfigName.STALE_PARTICIPANT_CLEANUP_INTERVAL_IN_HOURS, "0"));

    cleaner.start();
    cleaner.run();

    verifySchedule(Duration.ofHours(12));
    verify(participantRepository).claimStale(Duration.ofHours(12));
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

    cleaner.run();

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
      cleaner.run();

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
      cleaner.run();

      logger.verify(() -> ChatsLogger.warn(expected));
    }
    verify(participantService).removeMeetingParticipant(UUID.fromString(next.queueId()));
  }

  @Test
  void aFailingClaimDoesNotCancelLaterRuns() {
    when(participantRepository.claimStale(any())).thenThrow(new IllegalStateException("db down"));

    assertDoesNotThrow(cleaner::run);
  }

  private Meeting emptyMeetingInRoomWith(Subscription... members) {
    String roomId = UUID.randomUUID().toString();
    when(roomService.getRoom(UUID.fromString(roomId)))
        .thenReturn(Optional.of(Room.create().id(roomId).subscriptions(List.of(members))));
    return Meeting.create().id(UUID.randomUUID().toString()).roomId(roomId);
  }

  private void emptyActiveMeetings(Meeting... meetings) {
    Duration grace = Duration.ofMinutes(5);
    when(meetingRepository.getEmptyActive(grace)).thenReturn(List.of(meetings));
    when(meetingRepository.runIfEmptyActive(any(), eq(grace), any()))
        .thenAnswer(
            invocation -> {
              String meetingId = invocation.getArgument(0);
              Consumer<Meeting> action = invocation.getArgument(2);
              action.accept(
                  Arrays.stream(meetings)
                      .filter(m -> m.getId().equals(meetingId))
                      .findFirst()
                      .orElseThrow());
              return true;
            });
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

    cleaner.run();

    verify(meetingService).stopMeeting(UserPrincipal.create(owner), UUID.fromString(first.getId()));
    verify(meetingService)
        .stopMeeting(UserPrincipal.create(owner), UUID.fromString(second.getId()));
  }

  @Test
  void stopsAsAMemberWhenTheRoomHasNoOwner() {
    String member = UUID.randomUUID().toString();
    Meeting meeting = emptyMeetingInRoomWith(member(member, false));
    emptyActiveMeetings(meeting);

    cleaner.run();

    verify(meetingService)
        .stopMeeting(UserPrincipal.create(member), UUID.fromString(meeting.getId()));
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
        .stopMeeting(UserPrincipal.create(owner), UUID.fromString(failing.getId()));

    String expected =
        String.format(
            "Unable to stop meeting '%s' left without participants: %s",
            failing.getId(), failure.getMessage());

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.run();

      logger.verify(() -> ChatsLogger.warn(expected));
    }
    verify(meetingService).stopMeeting(UserPrincipal.create(owner), UUID.fromString(next.getId()));
  }

  @Test
  void logsEachStoppedMeeting() {
    Meeting meeting = emptyMeetingInRoomWith(member(UUID.randomUUID().toString(), true));
    emptyActiveMeetings(meeting);

    try (MockedStatic<ChatsLogger> logger = mockStatic(ChatsLogger.class)) {
      cleaner.run();

      logger.verify(
          () ->
              ChatsLogger.info(
                  String.format(
                      "Stopped meeting '%s' left without participants", meeting.getId())));
    }
  }
}
