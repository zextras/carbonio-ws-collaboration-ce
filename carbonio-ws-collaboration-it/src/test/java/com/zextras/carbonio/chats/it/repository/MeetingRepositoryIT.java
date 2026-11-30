// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.it.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.type.MeetingType;
import com.zextras.carbonio.chats.core.repository.MeetingRepository;
import com.zextras.carbonio.chats.it.annotations.ApiIntegrationTest;
import com.zextras.carbonio.chats.it.entity.ParticipantBuilder;
import com.zextras.carbonio.chats.it.utils.IntegrationTestUtils;
import com.zextras.carbonio.chats.it.utils.MeetingTestUtils;
import com.zextras.carbonio.chats.model.RoomTypeDto;
import io.ebean.Database;
import io.ebean.Transaction;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

@ApiIntegrationTest
class MeetingRepositoryIT {

  private static final Duration GRACE = Duration.ofMinutes(5);

  private final MeetingRepository meetingRepository;
  private final IntegrationTestUtils integrationTestUtils;
  private final MeetingTestUtils meetingTestUtils;
  private final Database database;

  MeetingRepositoryIT(
      MeetingRepository meetingRepository,
      IntegrationTestUtils integrationTestUtils,
      MeetingTestUtils meetingTestUtils,
      Database database) {
    this.meetingRepository = meetingRepository;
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
  void getEmptyActive_returnsOnlyActiveMeetingsWithoutParticipantsStartedBeforeTheGrace() {
    UUID stale = meeting(true, "6 minutes");
    meeting(false, "6 minutes");
    meeting(true, "1 minute");
    meeting(
        true,
        "6 minutes",
        ParticipantBuilder.create(UUID.randomUUID(), UUID.randomUUID().toString()));

    assertEquals(List.of(stale.toString()), ids(meetingRepository.getEmptyActive(GRACE)));
  }

  @Test
  void runIfEmptyActive_runsTheActionForAnEmptyActiveMeeting() {
    UUID stale = meeting(true, "6 minutes");
    List<String> ran = new ArrayList<>();

    assertTrue(
        meetingRepository.runIfEmptyActive(stale.toString(), GRACE, () -> ran.add("stopped")));
    assertEquals(List.of("stopped"), ran);
  }

  @Test
  void runIfEmptyActive_skipsAMeetingThatGotAParticipant() {
    UUID meetingId =
        meeting(
            true,
            "6 minutes",
            ParticipantBuilder.create(UUID.randomUUID(), UUID.randomUUID().toString()));
    List<String> ran = new ArrayList<>();

    assertFalse(
        meetingRepository.runIfEmptyActive(meetingId.toString(), GRACE, () -> ran.add("stopped")));
    assertTrue(ran.isEmpty());
  }

  @Test
  void runIfEmptyActive_skipsAMeetingLockedByAnotherTransaction() {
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
          meetingRepository.runIfEmptyActive(stale.toString(), GRACE, () -> ran.add("stopped")));
    }
    assertTrue(ran.isEmpty());
  }

  @Test
  void runIfEmptyActive_rollsBackWhenTheActionFails() {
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
        () -> meetingRepository.runIfEmptyActive(meetingId, GRACE, failingStop));
    assertTrue(meetingTestUtils.getMeetingById(stale).orElseThrow().getActive());
  }

  @Test
  void runIfActive_runsTheActionOnlyForAnActiveMeeting() {
    UUID active = meeting(true, "1 minute");
    UUID stopped = meeting(false, "1 minute");

    assertEquals(
        Optional.of("stopped"), meetingRepository.runIfActive(active.toString(), () -> "stopped"));
    assertEquals(
        Optional.empty(), meetingRepository.runIfActive(stopped.toString(), () -> "stopped"));
  }

  @Test
  void runIfActive_waitsForAStopInProgressAndSkipsTheMeetingItStopped() throws Exception {
    UUID meetingId = meeting(true, "1 minute");

    try (Transaction stop = database.createTransaction()) {
      stopInTransaction(stop, meetingId);
      CompletableFuture<Optional<String>> secondStop =
          CompletableFuture.supplyAsync(
              () -> meetingRepository.runIfActive(meetingId.toString(), () -> "stopped twice"));
      assertThrows(TimeoutException.class, () -> secondStop.get(300, TimeUnit.MILLISECONDS));

      stop.commit();
      assertEquals(Optional.empty(), secondStop.get(10, TimeUnit.SECONDS));
    }
  }

  private void stopInTransaction(Transaction transaction, UUID meetingId) {
    database
        .find(Meeting.class)
        .where()
        .idEq(meetingId.toString())
        .forUpdate()
        .usingTransaction(transaction)
        .findOne();
    database.execute(
        database
            .sqlUpdate("UPDATE CHATS.MEETING SET ACTIVE = false WHERE ID = :id")
            .setParameter("id", meetingId.toString()),
        transaction);
  }
}
