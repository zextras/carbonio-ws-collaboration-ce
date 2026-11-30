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
import io.ebean.Transaction;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

@Singleton
public class EbeanMeetingRepository implements MeetingRepository {

  private static final String PARTICIPANTS = "participants";

  private final Database db;

  @Inject
  public EbeanMeetingRepository(Database db) {
    this.db = db;
  }

  @Override
  public Optional<Meeting> getById(String meetingId) {
    return db.find(Meeting.class).fetch(PARTICIPANTS).where().eq("id", meetingId).findOneOrEmpty();
  }

  @Override
  public List<Meeting> getByRoomsIds(List<String> roomsIds) {
    return db.find(Meeting.class).fetch(PARTICIPANTS).where().in("roomId", roomsIds).findList();
  }

  @Override
  public Optional<Meeting> getByRoomId(String roomId) {
    return db.find(Meeting.class).fetch(PARTICIPANTS).where().eq("roomId", roomId).findOneOrEmpty();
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
  public List<Meeting> getEmptyActive(Duration startedFor) {
    return emptyActive(startedFor).findList();
  }

  // The row lock keeps concurrent instances from running the action on the same meeting.
  @Override
  public boolean runIfEmptyActive(String meetingId, Duration startedFor, Consumer<Meeting> action) {
    try (Transaction transaction = db.beginTransaction()) {
      Optional<Meeting> meeting =
          emptyActive(startedFor).idEq(meetingId).forUpdateSkipLocked().findOneOrEmpty();
      meeting.ifPresent(action);
      transaction.commit();
      return meeting.isPresent();
    }
  }

  private ExpressionList<Meeting> emptyActive(Duration startedFor) {
    return db.find(Meeting.class)
        .where()
        .eq("active", true)
        .isEmpty(PARTICIPANTS)
        .or()
        .isNull("startedAt")
        .lt("startedAt", OffsetDateTime.now(ZoneOffset.UTC).minus(startedFor))
        .endOr();
  }
}
