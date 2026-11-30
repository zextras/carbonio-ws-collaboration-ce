// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.entity.Participant;
import com.zextras.carbonio.chats.core.data.model.StaleParticipant;
import com.zextras.carbonio.chats.core.data.type.MeetingType;
import com.zextras.carbonio.chats.core.repository.ParticipantRepository;
import com.zextras.carbonio.chats.it.annotations.ApiIntegrationTest;
import com.zextras.carbonio.chats.it.entity.ParticipantBuilder;
import com.zextras.carbonio.chats.it.utils.IntegrationTestUtils;
import com.zextras.carbonio.chats.it.utils.MeetingTestUtils;
import com.zextras.carbonio.chats.model.RoomTypeDto;
import io.ebean.Database;
import io.ebean.Transaction;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@ApiIntegrationTest
class ParticipantRepositoryIT {

  private static final Duration TWELVE_HOURS = Duration.ofHours(12);

  private final ParticipantRepository participantRepository;
  private final IntegrationTestUtils integrationTestUtils;
  private final MeetingTestUtils meetingTestUtils;
  private final Database database;

  private final UUID staleUserId = UUID.randomUUID();
  private final String staleQueueId = UUID.randomUUID().toString();
  private UUID meetingId;

  ParticipantRepositoryIT(
      ParticipantRepository participantRepository,
      IntegrationTestUtils integrationTestUtils,
      MeetingTestUtils meetingTestUtils,
      Database database) {
    this.participantRepository = participantRepository;
    this.integrationTestUtils = integrationTestUtils;
    this.meetingTestUtils = meetingTestUtils;
    this.database = database;
  }

  @BeforeEach
  void seedOneStaleAndOneActiveParticipant() {
    UUID roomId = UUID.randomUUID();
    UUID activeUserId = UUID.randomUUID();
    String activeQueueId = UUID.randomUUID().toString();
    integrationTestUtils.generateAndSaveRoom(
        roomId, RoomTypeDto.GROUP, "room", List.of(staleUserId, activeUserId));
    meetingId =
        meetingTestUtils.generateAndSaveMeeting(
            roomId,
            List.of(
                ParticipantBuilder.create(staleUserId, staleQueueId),
                ParticipantBuilder.create(activeUserId, activeQueueId)));
    database
        .sqlUpdate(
            "UPDATE CHATS.PARTICIPANT SET UPDATED_AT = now() - CASE WHEN QUEUE_ID = :staleQueueId"
                + " THEN interval '13 hours' ELSE interval '11 hours' END"
                + " WHERE QUEUE_ID IN (:staleQueueId, :activeQueueId)")
        .setParameter("staleQueueId", staleQueueId)
        .setParameter("activeQueueId", activeQueueId)
        .execute();
  }

  @Test
  void claimStale_returnsOnlyParticipantsUntouchedForLongerThanTheThreshold() {
    assertEquals(
        List.of(new StaleParticipant(meetingId.toString(), staleUserId.toString(), staleQueueId)),
        participantRepository.claimStale(TWELVE_HOURS));
  }

  @Test
  void claimStale_doesNotReturnTheSameParticipantTwice() {
    participantRepository.claimStale(TWELVE_HOURS);

    assertTrue(participantRepository.claimStale(TWELVE_HOURS).isEmpty());
  }

  private Meeting meeting(boolean active) {
    UUID roomId = UUID.randomUUID();
    integrationTestUtils.generateAndSaveRoom(
        roomId, RoomTypeDto.GROUP, "room", List.of(UUID.randomUUID()));
    UUID id =
        meetingTestUtils.generateAndSaveMeeting(roomId, MeetingType.PERMANENT, List.of(), active);
    return meetingTestUtils.getMeetingById(id).orElseThrow();
  }

  private static Participant joining(Meeting meeting) {
    return Participant.create(meeting, UUID.randomUUID().toString())
        .queueId(UUID.randomUUID().toString())
        .createdAt(OffsetDateTime.now());
  }

  @Test
  void insertIfMeetingActive_insertsOnlyIntoAnActiveMeeting() {
    Meeting active = meeting(true);
    Meeting stopped = meeting(false);

    assertTrue(participantRepository.insertIfMeetingActive(joining(active)));
    assertFalse(participantRepository.insertIfMeetingActive(joining(stopped)));
    assertEquals(1, participantRepository.getByMeetingId(active.getId()).size());
    assertTrue(participantRepository.getByMeetingId(stopped.getId()).isEmpty());
  }

  @Test
  void insertIfMeetingActive_waitsForAStopInProgressAndRefusesTheStoppedMeeting() throws Exception {
    Meeting meeting = meeting(true);

    try (Transaction stop = database.createTransaction()) {
      database
          .find(Meeting.class)
          .where()
          .idEq(meeting.getId())
          .forUpdate()
          .usingTransaction(stop)
          .findOne();
      database.execute(
          database
              .sqlUpdate("UPDATE CHATS.MEETING SET ACTIVE = false WHERE ID = :id")
              .setParameter("id", meeting.getId()),
          stop);
      CompletableFuture<Boolean> join =
          CompletableFuture.supplyAsync(
              () -> participantRepository.insertIfMeetingActive(joining(meeting)));
      assertThrows(TimeoutException.class, () -> join.get(300, TimeUnit.MILLISECONDS));

      stop.commit();
      assertFalse(join.get(10, TimeUnit.SECONDS));
    }
    assertTrue(participantRepository.getByMeetingId(meeting.getId()).isEmpty());
  }
}
