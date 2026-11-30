// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.repository.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.repository.MeetingRepository;
import io.ebean.Database;
import io.ebean.ExpressionList;
import io.ebean.annotation.Transactional;
import io.ebean.annotation.TxType;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Singleton
public class EbeanMeetingRepository implements MeetingRepository {

  private final Database db;

  @Inject
  public EbeanMeetingRepository(Database db) {
    this.db = db;
  }

  @Override
  public Optional<Meeting> getById(String meetingId) {
    return db.find(Meeting.class)
        .fetch("participants")
        .where()
        .eq("id", meetingId)
        .findOneOrEmpty();
  }

  @Override
  public List<Meeting> getByRoomsIds(List<String> roomsIds) {
    return db.find(Meeting.class).fetch("participants").where().in("roomId", roomsIds).findList();
  }

  @Override
  public Optional<Meeting> getByRoomId(String roomId) {
    return db.find(Meeting.class)
        .fetch("participants")
        .where()
        .eq("roomId", roomId)
        .findOneOrEmpty();
  }

  @Override
  public Meeting insert(Meeting meeting) {
    db.insert(meeting);
    return meeting;
  }

  @Override
  public Meeting update(Meeting meeting) {
    db.update(meeting);
    return meeting;
  }

  @Override
  public void delete(Meeting meeting) {
    db.delete(meeting);
  }

  @Override
  public List<Meeting> findEmptyActiveMeetings(Duration minimumMeetingAge) {
    return emptyActiveMeetings(minimumMeetingAge).findList();
  }

  @Override
  @Transactional(type = TxType.MANDATORY)
  public boolean tryLockEmptyActiveMeeting(String meetingId, Duration minimumMeetingAge) {
    if (db.find(Meeting.class)
        .where()
        .idEq(meetingId)
        .eq("active", true)
        .forUpdateSkipLocked()
        .findOneOrEmpty()
        .isEmpty()) {
      return false;
    }
    return emptyActiveMeetings(minimumMeetingAge).idEq(meetingId).exists();
  }

  @Override
  @Transactional(type = TxType.MANDATORY)
  public boolean lockActiveMeetingForJoin(String meetingId) {
    return db.sqlQuery(
            "SELECT ID FROM CHATS.MEETING WHERE ID = :meetingId AND ACTIVE FOR KEY SHARE")
        .setParameter("meetingId", meetingId)
        .findOneOrEmpty()
        .isPresent();
  }

  private ExpressionList<Meeting> emptyActiveMeetings(Duration minimumMeetingAge) {
    return db.find(Meeting.class)
        .where()
        .eq("active", true)
        .isEmpty("participants")
        .or()
        .isNull("startedAt")
        .lt("startedAt", OffsetDateTime.now(ZoneOffset.UTC).minus(minimumMeetingAge))
        .endOr();
  }
}
