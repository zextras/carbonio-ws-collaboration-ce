// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.repository;

import com.zextras.carbonio.chats.core.data.entity.Meeting;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public interface MeetingRepository {

  Optional<Meeting> getById(String meetingId);

  List<Meeting> getByRoomsIds(List<String> roomsIds);

  Optional<Meeting> getByRoomId(String roomId);

  Meeting insert(Meeting meeting);

  Meeting update(Meeting meeting);

  void delete(Meeting meeting);

  List<Meeting> getEmptyActive(Duration startedFor);

  boolean runIfEmptyActive(String meetingId, Duration startedFor, Runnable action);

  <T> Optional<T> runIfActive(String meetingId, Supplier<T> action);
}
