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
import java.util.function.Supplier;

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

  // Skipping a locked meeting is safe: whoever holds the lock is stopping or joining it.
  @Override
  public boolean runIfEmptyActive(String meetingId, Duration startedFor, Runnable action) {
    try (Transaction transaction = db.beginTransaction()) {
      boolean found =
          emptyActive(startedFor)
              .idEq(meetingId)
              .forUpdateSkipLocked()
              .findOneOrEmpty()
              .isPresent();
      if (found) {
        action.run();
      }
      transaction.commit();
      return found;
    }
  }

  @Override
  public <T> Optional<T> runIfActive(String meetingId, Supplier<T> action) {
    try (Transaction transaction = db.beginTransaction()) {
      Optional<T> result =
          db.find(Meeting.class)
              .where()
              .idEq(meetingId)
              .eq("active", true)
              .forUpdate()
              .findOneOrEmpty()
              .map(meeting -> action.get());
      transaction.commit();
      return result;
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
