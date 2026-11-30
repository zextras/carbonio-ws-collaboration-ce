// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.entity.Subscription;
import com.zextras.carbonio.chats.core.data.model.StaleParticipant;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import com.zextras.carbonio.chats.core.repository.MeetingRepository;
import com.zextras.carbonio.chats.core.repository.ParticipantRepository;
import com.zextras.carbonio.chats.core.service.MeetingService;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.service.RoomService;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Singleton
public class MeetingCleanupJob {

  private static final Duration FIRST_RUN_DELAY = Duration.ofMinutes(1);
  private static final Duration DEFAULT_DURATION = Duration.ofHours(12);
  private static final Duration MINIMUM_EMPTY_MEETING_AGE = Duration.ofMinutes(5);

  private final ParticipantRepository participantRepository;
  private final ParticipantService participantService;
  private final MeetingRepository meetingRepository;
  private final MeetingService meetingService;
  private final RoomService roomService;
  private final ScheduledExecutorService scheduler;
  private final Duration staleParticipantAge;
  private final Duration cleanupInterval;

  @Inject
  public MeetingCleanupJob(
      ParticipantRepository participantRepository,
      ParticipantService participantService,
      MeetingRepository meetingRepository,
      MeetingService meetingService,
      RoomService roomService,
      AppConfig appConfig) {
    this(
        participantRepository,
        participantService,
        meetingRepository,
        meetingService,
        roomService,
        appConfig,
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("MeetingCleanupJob").daemon().factory()));
  }

  MeetingCleanupJob(
      ParticipantRepository participantRepository,
      ParticipantService participantService,
      MeetingRepository meetingRepository,
      MeetingService meetingService,
      RoomService roomService,
      AppConfig appConfig,
      ScheduledExecutorService scheduler) {
    this.participantRepository = participantRepository;
    this.participantService = participantService;
    this.meetingRepository = meetingRepository;
    this.meetingService = meetingService;
    this.roomService = roomService;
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
          .map(MeetingCleanupJob::parseHours)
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
            "Meeting cleanup scheduled: stale participant threshold %ds, interval %ds",
            staleParticipantAge.toSeconds(), cleanupInterval.toSeconds()));
  }

  void runCleanup() {
    try {
      participantRepository
          .claimStaleParticipants(staleParticipantAge)
          .forEach(this::removeStaleParticipant);
    } catch (Exception e) {
      ChatsLogger.error("Stale meeting participant cleanup failed", e);
    }
    try {
      meetingRepository
          .findEmptyActiveMeetings(MINIMUM_EMPTY_MEETING_AGE)
          .forEach(this::stopEmptyMeeting);
    } catch (Exception e) {
      ChatsLogger.error("Cleanup of meetings left without participants failed", e);
    }
  }

  private void removeStaleParticipant(StaleParticipant participant) {
    try {
      participantService.removeMeetingParticipant(UUID.fromString(participant.queueId()));
      ChatsLogger.info(
          String.format(
              "Removed stale participant '%s' from meeting '%s'",
              participant.userId(), participant.meetingId()));
    } catch (Exception e) {
      ChatsLogger.warn(
          String.format(
              "Unable to remove inactive participant '%s' from meeting '%s': %s",
              participant.userId(), participant.meetingId(), e.getMessage()));
    }
  }

  private void stopEmptyMeeting(Meeting meeting) {
    try {
      if (meetingService.stopMeetingIfEmpty(
          UserPrincipal.create(findRoomOwnerId(meeting.getRoomId())),
          UUID.fromString(meeting.getId()),
          MINIMUM_EMPTY_MEETING_AGE)) {
        ChatsLogger.info(
            String.format("Stopped meeting '%s' left without participants", meeting.getId()));
      }
    } catch (Exception e) {
      ChatsLogger.warn(
          String.format(
              "Unable to stop meeting '%s' left without participants: %s",
              meeting.getId(), e.getMessage()));
    }
  }

  private String findRoomOwnerId(String roomId) {
    return roomService.getRoom(UUID.fromString(roomId)).stream()
        .flatMap(room -> room.getSubscriptions().stream())
        .filter(Subscription::isOwner)
        .map(Subscription::getUserId)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("Room '" + roomId + "' has no owner"));
  }
}
