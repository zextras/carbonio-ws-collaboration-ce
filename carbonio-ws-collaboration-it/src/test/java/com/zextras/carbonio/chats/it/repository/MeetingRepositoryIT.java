// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.entity.Room;
import com.zextras.carbonio.chats.core.data.entity.Subscription;
import com.zextras.carbonio.chats.core.data.type.JoinStatus;
import com.zextras.carbonio.chats.core.data.type.MeetingType;
import com.zextras.carbonio.chats.core.infrastructure.event.EventDispatcher;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerService;
import com.zextras.carbonio.chats.core.repository.MeetingRepository;
import com.zextras.carbonio.chats.core.repository.ParticipantRepository;
import com.zextras.carbonio.chats.core.service.MeetingService;
import com.zextras.carbonio.chats.core.service.MembersService;
import com.zextras.carbonio.chats.core.service.RoomService;
import com.zextras.carbonio.chats.core.service.impl.ParticipantServiceImpl;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import com.zextras.carbonio.chats.it.annotations.ApiIntegrationTest;
import com.zextras.carbonio.chats.it.entity.ParticipantBuilder;
import com.zextras.carbonio.chats.it.utils.IntegrationTestUtils;
import com.zextras.carbonio.chats.it.utils.MeetingTestUtils;
import com.zextras.carbonio.chats.model.JoinSettingsDto;
import com.zextras.carbonio.chats.model.RoomTypeDto;
import io.ebean.Database;
import io.ebean.Transaction;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

@ApiIntegrationTest
class MeetingRepositoryIT {

  private static final Duration GRACE = Duration.ofMinutes(5);

  private final MeetingRepository meetingRepository;
  private final ParticipantRepository participantRepository;
  private final IntegrationTestUtils integrationTestUtils;
  private final MeetingTestUtils meetingTestUtils;
  private final Database database;

  MeetingRepositoryIT(
      MeetingRepository meetingRepository,
      ParticipantRepository participantRepository,
      IntegrationTestUtils integrationTestUtils,
      MeetingTestUtils meetingTestUtils,
      Database database) {
    this.meetingRepository = meetingRepository;
    this.participantRepository = participantRepository;
    this.integrationTestUtils = integrationTestUtils;
    this.meetingTestUtils = meetingTestUtils;
    this.database = database;
  }

  private UUID meeting(boolean active, String startedAgo, ParticipantBuilder... participants) {
    UUID roomId = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    integrationTestUtils.generateAndSaveRoom(roomId, RoomTypeDto.GROUP, "room", List.of(userId));
    UUID meetingId =
        meetingTestUtils.generateAndSaveMeeting(
            roomId, MeetingType.PERMANENT, List.of(participants), active);
    database
        .sqlUpdate(
            "UPDATE CHATS.MEETING SET STARTED_AT = now() - CAST(:ago AS interval) WHERE ID = :id")
        .setParameter("ago", startedAgo)
        .setParameter("id", meetingId.toString())
        .execute();
    return meetingId;
  }

  private static List<String> ids(List<Meeting> meetings) {
    return meetings.stream().map(Meeting::getId).toList();
  }

  @Test
  void findEmptyActiveMeetings_excludesMeetingsYoungerThanTheMinimumAge() {
    UUID stale = meeting(true, "6 minutes");
    meeting(false, "6 minutes");
    meeting(true, "1 minute");
    meeting(
        true,
        "6 minutes",
        ParticipantBuilder.create(UUID.randomUUID(), UUID.randomUUID().toString()));

    assertEquals(List.of(stale.toString()), ids(meetingRepository.findEmptyActiveMeetings(GRACE)));
  }

  @Test
  void withLockedEmptyActiveMeeting_runsTheActionForAnEmptyActiveMeeting() {
    UUID stale = meeting(true, "6 minutes");
    List<String> ran = new ArrayList<>();

    assertTrue(
        meetingRepository.withLockedEmptyActiveMeeting(
            stale.toString(), GRACE, () -> ran.add("stopped")));
    assertEquals(List.of("stopped"), ran);
  }

  @Test
  void withLockedEmptyActiveMeeting_skipsAMeetingThatGotAParticipant() {
    UUID meetingId =
        meeting(
            true,
            "6 minutes",
            ParticipantBuilder.create(UUID.randomUUID(), UUID.randomUUID().toString()));
    List<String> ran = new ArrayList<>();

    assertFalse(
        meetingRepository.withLockedEmptyActiveMeeting(
            meetingId.toString(), GRACE, () -> ran.add("stopped")));
    assertTrue(ran.isEmpty());
  }

  @Test
  void withLockedEmptyActiveMeeting_skipsAMeetingLockedByAnotherTransaction() {
    UUID stale = meeting(true, "6 minutes");
    List<String> ran = new ArrayList<>();

    try (Transaction other = database.createTransaction()) {
      database
          .find(Meeting.class)
          .where()
          .idEq(stale.toString())
          .forUpdate()
          .usingTransaction(other)
          .findOne();

      assertFalse(
          meetingRepository.withLockedEmptyActiveMeeting(
              stale.toString(), GRACE, () -> ran.add("stopped")));
    }
    assertTrue(ran.isEmpty());
  }

  @Test
  void cleanupSkipsAnEmptyMeetingWhileItsFirstParticipantIsJoiningJanus() {
    UUID meetingId = meeting(true, "6 minutes");
    Meeting meeting = meetingRepository.getById(meetingId.toString()).orElseThrow();
    UserPrincipal user = UserPrincipal.create(UUID.randomUUID()).queueId(UUID.randomUUID());
    MeetingService meetingService = mock(MeetingService.class);
    RoomService roomService = mock(RoomService.class);
    VideoServerService videoServer = mock(VideoServerService.class);
    when(meetingService.getMeetingEntity(meetingId)).thenReturn(Optional.of(meeting));
    when(roomService.getRoom(UUID.fromString(meeting.getRoomId())))
        .thenReturn(
            Optional.of(
                Room.create().subscriptions(List.of(Subscription.create().userId(user.getId())))));
    doAnswer(
            invocation -> {
              boolean cleanupRan =
                  CompletableFuture.supplyAsync(
                          () ->
                              meetingRepository.withLockedEmptyActiveMeeting(
                                  meetingId.toString(),
                                  GRACE,
                                  () -> meetingRepository.update(meeting.active(false))))
                      .get(5, TimeUnit.SECONDS);
              assertFalse(cleanupRan);
              return null;
            })
        .when(videoServer)
        .addMeetingParticipant(anyString(), anyString(), anyString(), anyBoolean(), anyBoolean());
    ParticipantServiceImpl participantService =
        new ParticipantServiceImpl(
            meetingService,
            roomService,
            mock(MembersService.class),
            participantRepository,
            videoServer,
            mock(EventDispatcher.class),
            Clock.systemUTC());

    assertEquals(
        JoinStatus.ACCEPTED,
        participantService.insertMeetingParticipant(
            meetingId,
            JoinSettingsDto.create().audioStreamEnabled(false).videoStreamEnabled(false),
            user));
    assertTrue(participantRepository.getById(meetingId.toString(), user.getId()).isPresent());
  }

  @Test
  void withLockedEmptyActiveMeeting_rollsBackWhenTheActionFails() {
    UUID stale = meeting(true, "6 minutes");
    String meetingId = stale.toString();
    Runnable failingStop =
        () -> {
          meetingRepository.update(
              meetingTestUtils.getMeetingById(stale).orElseThrow().active(false));
          throw new IllegalStateException("video server unreachable");
        };

    assertThrows(
        IllegalStateException.class,
        () -> meetingRepository.withLockedEmptyActiveMeeting(meetingId, GRACE, failingStop));
    assertTrue(meetingTestUtils.getMeetingById(stale).orElseThrow().getActive());
  }
}
