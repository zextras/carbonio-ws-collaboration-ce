// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service;

import com.zextras.carbonio.async.model.MeetingReactionType;
import com.zextras.carbonio.chats.core.data.entity.Meeting;
import com.zextras.carbonio.chats.core.data.entity.Participant;
import com.zextras.carbonio.chats.core.data.entity.Room;
import com.zextras.carbonio.chats.core.data.type.JoinStatus;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import com.zextras.carbonio.chats.model.AudioStreamSettingsDto;
import com.zextras.carbonio.chats.model.HandStatusDto;
import com.zextras.carbonio.chats.model.JoinSettingsDto;
import com.zextras.carbonio.chats.model.MediaQualityRequestDto;
import com.zextras.carbonio.chats.model.MediaStreamSettingsDto;
import com.zextras.carbonio.chats.model.SubscriptionUpdatesDto;
import jakarta.annotation.Nullable;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public interface ParticipantService {

  JoinStatus insertMeetingParticipant(
      UUID meetingId, JoinSettingsDto joinSettingsDto, UserPrincipal currentUser);

  void removeMeetingParticipant(UUID meetingId, UserPrincipal currentUser);

  void removeMeetingParticipant(Meeting meeting, Room room, UUID userId);

  void removeMeetingParticipant(UUID queueId);

  void removeStaleParticipants(Duration staleParticipantAge);

  void kickMeetingParticipant(UUID meetingId, UUID userId, UserPrincipal currentUser);

  void updateMediaStream(
      UUID meetingId, MediaStreamSettingsDto mediaStreamSettingsDto, UserPrincipal currentUser);

  void updateAudioStream(
      UUID meetingId, AudioStreamSettingsDto audioStreamSettingsDto, UserPrincipal currentUser);

  void answerRtcMediaStream(UUID meetingId, String sdp, UserPrincipal currentUser);

  void updateSubscriptionsMediaStream(
      UUID meetingId, SubscriptionUpdatesDto subscriptionUpdatesDto, UserPrincipal currentUser);

  void updateSubscribedMediaQuality(
      UUID meetingId, MediaQualityRequestDto dto, UserPrincipal currentUser);

  void relayUplinkStatus(
      String meetingId,
      @Nullable java.math.BigDecimal networkScore,
      long changedAt,
      String toUserId,
      String senderUserId,
      @Nullable Integer maxUplinkTier,
      @Nullable Integer maxHardwareTier);

  void relayMeetingReaction(
      String meetingId, MeetingReactionType reaction, String senderUserId);

  void offerRtcAudioStream(UUID meetingId, String sdp, UserPrincipal currentUser);

  void iceRestartAudio(UUID meetingId, String sdp, UserPrincipal currentUser);

  void iceRestartVideo(UUID meetingId, String sdp, UserPrincipal currentUser);

  void iceRestartScreen(UUID meetingId, String sdp, UserPrincipal currentUser);

  void updateHandStatus(UUID meetingId, HandStatusDto handStatusDto, UserPrincipal currentUser);

  void clear(UUID meetingId);

  Optional<Participant> getByQueueId(UUID queueId);

  Participant updateParticipantQueueId(UUID userId, UUID meetingId, UUID newQueueId);
}
