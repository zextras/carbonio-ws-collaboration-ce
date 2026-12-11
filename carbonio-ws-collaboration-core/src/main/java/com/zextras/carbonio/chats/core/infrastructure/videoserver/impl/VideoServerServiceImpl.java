// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.core.exception.VideoServerUnreachableException;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerClient;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerConnection;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerParticipant;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerService;
import com.zextras.carbonio.chats.core.logging.ChatsLogger;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Singleton
public class VideoServerServiceImpl implements VideoServerService {

  public static final String CONNECTION_PATH = "/services/videoserver";
  public static final String VIDEO_SERVER_NAME = "carbonio-videoserver";

  private final VideoServerClient videoServerClient;
  private final VideoServerMonitor videoServerMonitor;
  private final LiveKitAccessTokens accessTokens;
  private final Clock clock;

  @Inject
  public VideoServerServiceImpl(
      VideoServerClient videoServerClient,
      VideoServerMonitor videoServerMonitor,
      LiveKitAccessTokens accessTokens,
      Clock clock) {
    this.videoServerClient = videoServerClient;
    this.videoServerMonitor = videoServerMonitor;
    this.accessTokens = accessTokens;
    this.clock = clock;
  }

  @Override
  public void startMeeting(String meetingId) {
    openRoom(meetingId);
  }

  @Override
  public void stopMeeting(String meetingId) {
    clientOf(meetingId)
        .ifPresent(
            client -> {
              try {
                if (!client.deleteRoom(meetingId)) {
                  ChatsLogger.debug("Videoserver room " + meetingId + " was already closed");
                }
              } catch (VideoServerUnreachableException e) {
                ChatsLogger.warn(
                    "Videoserver room " + meetingId + " not closed: " + e.getDebugInfo());
              }
            });
    afterMeetingStopped(meetingId);
  }

  @Override
  public VideoServerConnection getConnection(String userId, String meetingId) {
    VideoServerClient client = openRoom(meetingId);
    return new VideoServerConnection(
        connectionPath(meetingId, client), accessTokens.participantToken(userId, meetingId));
  }

  @Override
  public void destroyMeetingParticipant(String userId, String meetingId) {
    clientOf(meetingId)
        .ifPresent(
            client -> {
              try {
                client.removeParticipant(meetingId, userId, Instant.now(clock));
              } catch (VideoServerUnreachableException e) {
                ChatsLogger.warn(
                    String.format(
                        "Participant %s not removed from videoserver room %s: %s",
                        userId, meetingId, e.getDebugInfo()));
              }
            });
  }

  @Override
  public void muteAudioStream(String userId, String meetingId) {
    Optional<VideoServerClient> client = clientOf(meetingId);
    Optional<VideoServerParticipant> participant =
        client.flatMap(c -> c.getParticipant(meetingId, userId));
    if (participant.isEmpty()) {
      ChatsLogger.debug(
          String.format(
              "%s is not connected to videoserver room %s, nothing to mute", userId, meetingId));
      return;
    }
    participant
        .get()
        .unmutedMicrophones()
        .forEach(track -> client.get().mutePublishedTrack(meetingId, userId, track.sid()));
  }

  @Override
  public void probe() {
    probeTargets()
        .forEach(
            (name, client) -> {
              if (client.isHealthy()) {
                videoServerMonitor.onHeartbeat(name);
              } else {
                ChatsLogger.debug("Video server '" + name + "' failed its health probe");
              }
            });
  }

  @Override
  public boolean isAlive() {
    return probeTargets().values().stream().anyMatch(VideoServerClient::isHealthy);
  }

  /** The node already serving the meeting, if any. */
  protected Optional<VideoServerClient> clientOf(String meetingId) {
    return Optional.of(videoServerClient);
  }

  protected VideoServerClient clientForNewMeeting(String meetingId) {
    return videoServerClient;
  }

  /** Called every time the room is opened (meeting start and each connection request). */
  protected void afterMeetingStarted(String meetingId, VideoServerClient client) {}

  protected void afterMeetingStopped(String meetingId) {}

  protected String connectionPath(String meetingId, VideoServerClient client) {
    return CONNECTION_PATH;
  }

  protected Map<String, VideoServerClient> probeTargets() {
    return Map.of(VIDEO_SERVER_NAME, videoServerClient);
  }

  private VideoServerClient openRoom(String meetingId) {
    VideoServerClient client =
        clientOf(meetingId).orElseGet(() -> clientForNewMeeting(meetingId));
    client.createRoom(meetingId);
    afterMeetingStarted(meetingId, client);
    return client;
  }
}
