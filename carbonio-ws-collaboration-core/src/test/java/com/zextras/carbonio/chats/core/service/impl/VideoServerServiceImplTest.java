// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.data.entity.VideoServerMeeting;
import com.zextras.carbonio.chats.core.data.entity.VideoServerSession;
import com.zextras.carbonio.chats.core.exception.VideoServerException;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerClient;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerConfig;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerMonitor;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerService;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.media.Feed;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.media.MediaType;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.media.RtcSessionDescription;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.media.RtcType;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.media.Stream;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.request.VideoServerMessageRequest;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.request.audiobridge.*;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.request.videoroom.*;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.PluginErrorResponse;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.VideoServerDataInfo;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.VideoServerResponse;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.audiobridge.AudioBridgeDataInfo;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.audiobridge.AudioBridgePluginData;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.audiobridge.AudioBridgeResponse;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.videoroom.VideoRoomDataInfo;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.videoroom.VideoRoomPluginData;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.videoroom.VideoRoomResponse;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.impl.VideoServerServiceImpl;
import com.zextras.carbonio.chats.core.repository.VideoServerMeetingRepository;
import com.zextras.carbonio.chats.core.repository.VideoServerSessionRepository;
import com.zextras.carbonio.chats.model.MediaStreamDto;
import com.zextras.carbonio.chats.model.MediaStreamSettingsDto;
import com.zextras.carbonio.chats.model.MediaStreamSettingsDto.TypeEnum;
import com.zextras.carbonio.chats.model.SubscriptionUpdatesDto;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

@UnitTest
class VideoServerServiceImplTest {

  private final VideoServerClient videoServerClient;
  private final VideoServerClient injectedVideoServerClient;
  private final Clock clock;
  private final VideoServerMeetingRepository videoServerMeetingRepository;
  private final VideoServerSessionRepository videoServerSessionRepository;
  private final VideoServerService videoServerService;
  private final VideoServerConfig videoServerConfig;
  private final VideoServerMonitor videoServerMonitor;

  public VideoServerServiceImplTest() {
    this.videoServerClient = mock(VideoServerClient.class);
    this.injectedVideoServerClient = mock(VideoServerClient.class, "injectedVideoServerClient");
    this.videoServerMeetingRepository = mock(VideoServerMeetingRepository.class);
    this.videoServerSessionRepository = mock(VideoServerSessionRepository.class);
    this.clock = mock(Clock.class);
    when(clock.instant()).thenReturn(Instant.parse("2022-01-01T11:00:00Z"));
    when(clock.getZone()).thenReturn(ZoneId.of("UTC+01:00"));
    videoServerConfig = mock(VideoServerConfig.class);
    when(videoServerConfig.getApiSecret()).thenReturn("token");
    when(videoServerConfig.getBitrate()).thenReturn(8000000);
    when(videoServerConfig.getBitrateCap()).thenReturn(true);
    videoServerMonitor = mock(VideoServerMonitor.class);

    this.videoServerService =
        new VideoServerServiceImpl(
            videoServerConfig,
            injectedVideoServerClient,
            videoServerMeetingRepository,
            videoServerSessionRepository,
            videoServerMonitor,
            clock) {
          @Override
          protected VideoServerClient clientFor(VideoServerMeeting videoServerMeeting) {
            return videoServerClient;
          }

          @Override
          protected VideoServerClient clientForNewMeeting(String meetingId) {
            return videoServerClient;
          }
        };
  }

  private UUID meeting1Id;
  private UUID meeting1SessionId;
  private UUID meeting1AudioHandleId;
  private UUID meeting1VideoHandleId;
  private UUID meeting1AudioRoomId;
  private UUID meeting1VideoRoomId;
  private UUID user1Id;
  private UUID user2Id;
  private UUID user3Id;
  private UUID queue1Id;
  private UUID queue2Id;
  private UUID queue3Id;
  private UUID user1SessionId;
  private UUID user2SessionId;
  private UUID user3SessionId;
  private UUID user1AudioHandleId;
  private UUID user1VideoOutHandleId;
  private UUID user1VideoInHandleId;
  private UUID user2VideoInHandleId;
  private UUID user3VideoInHandleId;
  private UUID user1ScreenHandleId;

  @BeforeEach
  void init() {
    meeting1Id = UUID.randomUUID();
    meeting1SessionId = UUID.randomUUID();
    meeting1AudioHandleId = UUID.randomUUID();
    meeting1VideoHandleId = UUID.randomUUID();
    meeting1AudioRoomId = UUID.randomUUID();
    meeting1VideoRoomId = UUID.randomUUID();
    user1Id = UUID.randomUUID();
    user2Id = UUID.randomUUID();
    user3Id = UUID.randomUUID();
    queue1Id = UUID.randomUUID();
    queue2Id = UUID.randomUUID();
    queue3Id = UUID.randomUUID();
    user1SessionId = UUID.randomUUID();
    user2SessionId = UUID.randomUUID();
    user3SessionId = UUID.randomUUID();
    user1AudioHandleId = UUID.randomUUID();
    user1VideoOutHandleId = UUID.randomUUID();
    user1VideoInHandleId = UUID.randomUUID();
    user2VideoInHandleId = UUID.randomUUID();
    user3VideoInHandleId = UUID.randomUUID();
    user1ScreenHandleId = UUID.randomUUID();
  }

  @AfterEach
  void cleanup() {
    verifyNoInteractions(injectedVideoServerClient);
    verifyNoMoreInteractions(videoServerClient);
    verifyNoMoreInteractions(videoServerMeetingRepository);
    verifyNoMoreInteractions(videoServerSessionRepository);
    reset(videoServerClient, videoServerMeetingRepository, videoServerSessionRepository);
  }

  private VideoServerMeeting createVideoServerMeeting(UUID meetingId) {
    VideoServerMeeting videoServerMeeting =
        VideoServerMeeting.create()
            .meetingId(meetingId.toString())
            .connectionId(meeting1SessionId.toString())
            .audioHandleId(meeting1AudioHandleId.toString())
            .videoHandleId(meeting1VideoHandleId.toString())
            .audioRoomId(meeting1AudioRoomId.toString())
            .videoRoomId(meeting1VideoRoomId.toString())
            .videoServerSessions(List.of());
    when(videoServerMeetingRepository.getById(meetingId.toString()))
        .thenReturn(Optional.of(videoServerMeeting));
    return videoServerMeeting;
  }

  private static final String TEMPORARY_SESSION = "temporary-session";

  private static VideoServerMessageRequest janusRequest(String action) {
    return argThat(request -> request != null && action.equals(request.getMessageRequest()));
  }

  private static VideoServerMessageRequest attach(String plugin, String opaqueId) {
    return argThat(
        request ->
            request != null
                && "attach".equals(request.getMessageRequest())
                && plugin.equals(request.getPluginName())
                && opaqueId.equals(request.getOpaqueId()));
  }

  private static PluginErrorResponse janusError(long code) {
    return PluginErrorResponse.create().code(code);
  }

  private void temporarySessionAttachedTo(String plugin, String opaqueId, String handleId) {
    when(videoServerClient.sendVideoServerRequest(janusRequest("create")))
        .thenReturn(
            VideoServerResponse.create()
                .status("success")
                .data(VideoServerDataInfo.create().id(TEMPORARY_SESSION)));
    when(videoServerClient.sendConnectionVideoServerRequest(
            eq(TEMPORARY_SESSION), attach(plugin, opaqueId)))
        .thenReturn(
            VideoServerResponse.create()
                .status("success")
                .data(VideoServerDataInfo.create().id(handleId)));
    when(videoServerClient.sendConnectionVideoServerRequest(
            eq(TEMPORARY_SESSION), janusRequest("destroy")))
        .thenReturn(VideoServerResponse.create().status("success"));
  }

  @Nested
  @DisplayName("Start Meeting tests")
  class StartMeetingTests {

    @Test
    void startMeeting_testReusesRoomsLeftOnTheVideoServer() {
      when(videoServerClient.sendVideoServerRequest(any()))
          .thenReturn(
              VideoServerResponse.create()
                  .status("success")
                  .data(VideoServerDataInfo.create().id(meeting1SessionId.toString())));
      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), any()))
          .thenReturn(
              VideoServerResponse.create()
                  .status("success")
                  .data(VideoServerDataInfo.create().id(meeting1AudioHandleId.toString())),
              VideoServerResponse.create()
                  .status("success")
                  .data(VideoServerDataInfo.create().id(meeting1VideoHandleId.toString())));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()), eq(meeting1AudioHandleId.toString()), any()))
          .thenReturn(
              AudioBridgeResponse.create()
                  .status("success")
                  .pluginData(
                      AudioBridgePluginData.create()
                          .dataInfo(
                              AudioBridgeDataInfo.create().audioBridge("event").errorCode("486"))));
      when(videoServerClient.sendVideoRoomRequest(
              eq(meeting1SessionId.toString()), eq(meeting1VideoHandleId.toString()), any()))
          .thenReturn(
              VideoRoomResponse.create()
                  .status("success")
                  .pluginData(
                      VideoRoomPluginData.create()
                          .dataInfo(
                              VideoRoomDataInfo.create().videoRoom("event").errorCode("427"))));

      videoServerService.startMeeting(meeting1Id.toString());

      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerClient).sendVideoServerRequest(any());
      verify(videoServerClient, times(2))
          .sendConnectionVideoServerRequest(eq(meeting1SessionId.toString()), any());
      verify(videoServerClient)
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()), eq(meeting1AudioHandleId.toString()), any());
      verify(videoServerClient)
          .sendVideoRoomRequest(
              eq(meeting1SessionId.toString()), eq(meeting1VideoHandleId.toString()), any());
      verify(videoServerMeetingRepository)
          .insert(
              VideoServerMeeting.create()
                  .meetingId(meeting1Id.toString())
                  .connectionId(meeting1SessionId.toString())
                  .audioHandleId(meeting1AudioHandleId.toString())
                  .videoHandleId(meeting1VideoHandleId.toString())
                  .audioRoomId("audio_" + meeting1Id)
                  .videoRoomId("video_" + meeting1Id));
    }

    @Test
    @DisplayName("Start a new meeting on a room")
    void startMeeting_testOk() {
      VideoServerResponse sessionResponse =
          VideoServerResponse.create()
              .status("success")
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1SessionId.toString()));
      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenReturn(sessionResponse);

      VideoServerResponse audioHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1AudioHandleId.toString()));

      VideoServerResponse videoHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1VideoHandleId.toString()));

      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(audioHandleResponse, videoHandleResponse);

      AudioBridgeResponse audioRoomResponse =
          AudioBridgeResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1AudioHandleId.toString())
              .pluginData(
                  AudioBridgePluginData.create()
                      .plugin("janus.plugin.audiobridge")
                      .dataInfo(
                          AudioBridgeDataInfo.create()
                              .audioBridge("created")
                              .room(meeting1AudioRoomId.toString())
                              .permanent(false)));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(audioRoomResponse);

      VideoRoomResponse videoRoomResponse =
          VideoRoomResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1VideoHandleId.toString())
              .pluginData(
                  VideoRoomPluginData.create()
                      .plugin("janus.plugin.videoroom")
                      .dataInfo(
                          VideoRoomDataInfo.create()
                              .videoRoom("created")
                              .room(meeting1VideoRoomId.toString())
                              .permanent(false)));
      when(videoServerClient.sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(videoRoomResponse);

      videoServerService.startMeeting(meeting1Id.toString());

      ArgumentCaptor<VideoServerMessageRequest> createConnectionRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createHandleRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createAudioRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createVideoRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(createConnectionRequestCaptor.capture());
      verify(videoServerClient, times(2))
          .sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), createHandleRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              createAudioRoomRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              createVideoRoomRequestCaptor.capture());
      verify(videoServerMeetingRepository, times(1))
          .insert(
              VideoServerMeeting.create()
                  .meetingId(meeting1Id.toString())
                  .connectionId(meeting1SessionId.toString())
                  .audioHandleId(meeting1AudioHandleId.toString())
                  .videoHandleId(meeting1VideoHandleId.toString())
                  .audioRoomId(meeting1AudioRoomId.toString())
                  .videoRoomId(meeting1VideoRoomId.toString()));

      assertEquals(1, createConnectionRequestCaptor.getAllValues().size());
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("create").apiSecret("token"),
          createConnectionRequestCaptor.getValue());

      assertEquals(2, createHandleRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createAudioHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(0);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.audiobridge")
              .apiSecret("token")
              .opaqueId("meeting/a/" + meeting1Id.toString()),
          createAudioHandleMessageRequest);
      VideoServerMessageRequest createVideoHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(1);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.videoroom")
              .apiSecret("token")
              .opaqueId("meeting/v/" + meeting1Id.toString()),
          createVideoHandleMessageRequest);

      assertEquals(1, createAudioRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createAudioRoomMessageRequest =
          createAudioRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeCreateRequest.create()
                      .request("create")
                      .room("audio_" + meeting1Id)
                      .permanent(false)
                      .description("audio_room_" + meeting1Id)
                      .isPrivate(false)
                      .record(false)
                      .samplingRate(16000L)
                      .audioActivePackets(10L)
                      .audioLevelAverage(65)
                      .audioLevelEvent(true)),
          createAudioRoomMessageRequest);

      assertEquals(1, createVideoRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createVideoRoomMessageRequest =
          createVideoRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomCreateRequest.create()
                      .request("create")
                      .room("video_" + meeting1Id)
                      .permanent(false)
                      .description("video_room_" + meeting1Id)
                      .isPrivate(false)
                      .record(false)
                      .videoorientExt(false)
                      .publishers(100)
                      .bitrate(8000000)
                      .bitrateCap(true)
                      .firFreq(5)
                      .videoCodec("vp8,h264,vp9,h265,av1")),
          createVideoRoomMessageRequest);
    }

    @Test
    @DisplayName("Try to start a meeting with different default settings")
    void startMeeting_testDifferentDefaultSettings() {
      when(videoServerConfig.getBitrate()).thenReturn(440);
      when(videoServerConfig.getBitrateCap()).thenReturn(false);
      VideoServerResponse sessionResponse =
          VideoServerResponse.create()
              .status("success")
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1SessionId.toString()));
      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenReturn(sessionResponse);

      VideoServerResponse audioHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1AudioHandleId.toString()));

      VideoServerResponse videoHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(meeting1VideoHandleId.toString()));

      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(audioHandleResponse, videoHandleResponse);

      AudioBridgeResponse audioRoomResponse =
          AudioBridgeResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1AudioHandleId.toString())
              .pluginData(
                  AudioBridgePluginData.create()
                      .plugin("janus.plugin.audiobridge")
                      .dataInfo(
                          AudioBridgeDataInfo.create()
                              .audioBridge("created")
                              .room(meeting1AudioRoomId.toString())
                              .permanent(false)));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(audioRoomResponse);

      VideoRoomResponse videoRoomResponse =
          VideoRoomResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1VideoHandleId.toString())
              .pluginData(
                  VideoRoomPluginData.create()
                      .plugin("janus.plugin.videoroom")
                      .dataInfo(
                          VideoRoomDataInfo.create()
                              .videoRoom("created")
                              .room(meeting1VideoRoomId.toString())
                              .permanent(false)));
      when(videoServerClient.sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(videoRoomResponse);

      videoServerService.startMeeting(meeting1Id.toString());

      ArgumentCaptor<VideoServerMessageRequest> createConnectionRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createHandleRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createAudioRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createVideoRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(createConnectionRequestCaptor.capture());
      verify(videoServerClient, times(2))
          .sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), createHandleRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              createAudioRoomRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              createVideoRoomRequestCaptor.capture());
      verify(videoServerMeetingRepository, times(1))
          .insert(
              VideoServerMeeting.create()
                  .meetingId(meeting1Id.toString())
                  .connectionId(meeting1SessionId.toString())
                  .audioHandleId(meeting1AudioHandleId.toString())
                  .videoHandleId(meeting1VideoHandleId.toString())
                  .audioRoomId(meeting1AudioRoomId.toString())
                  .videoRoomId(meeting1VideoRoomId.toString()));

      assertEquals(1, createConnectionRequestCaptor.getAllValues().size());
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("create").apiSecret("token"),
          createConnectionRequestCaptor.getValue());

      assertEquals(2, createHandleRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createAudioHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(0);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.audiobridge")
              .apiSecret("token")
              .opaqueId("meeting/a/" + meeting1Id.toString()),
          createAudioHandleMessageRequest);
      VideoServerMessageRequest createVideoHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(1);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.videoroom")
              .apiSecret("token")
              .opaqueId("meeting/v/" + meeting1Id.toString()),
          createVideoHandleMessageRequest);

      assertEquals(1, createAudioRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createAudioRoomMessageRequest =
          createAudioRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeCreateRequest.create()
                      .request("create")
                      .room("audio_" + meeting1Id)
                      .permanent(false)
                      .description("audio_room_" + meeting1Id)
                      .isPrivate(false)
                      .record(false)
                      .samplingRate(16000L)
                      .audioActivePackets(10L)
                      .audioLevelAverage(65)
                      .audioLevelEvent(true)),
          createAudioRoomMessageRequest);

      assertEquals(1, createVideoRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest createVideoRoomMessageRequest =
          createVideoRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomCreateRequest.create()
                      .request("create")
                      .room("video_" + meeting1Id)
                      .permanent(false)
                      .description("video_room_" + meeting1Id)
                      .isPrivate(false)
                      .record(false)
                      .videoorientExt(false)
                      .publishers(100)
                      .bitrate(440)
                      .bitrateCap(false)
                      .firFreq(5)
                      .videoCodec("vp8,h264,vp9,h265,av1")),
          createVideoRoomMessageRequest);
    }

    @Test
    @DisplayName("Try to start a meeting which is already active")
    void startMeeting_testIgnoresAlreadyActive() {
      createVideoServerMeeting(meeting1Id);

      videoServerService.startMeeting(meeting1Id.toString());

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to start a new meeting but create connection fails")
    void startMeeting_testErrorCreateConnectionFails() {
      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenThrow(new VideoServerException());

      assertThrows(
          VideoServerException.class,
          () -> videoServerService.startMeeting(meeting1Id.toString()),
          "Failed to start meeting: " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Stop Meeting tests")
  class StopMeetingTests {

    @Test
    @DisplayName("Stop an existing meeting")
    void stopMeeting_testOk() {
      createVideoServerMeeting(meeting1Id);

      VideoRoomResponse destroyVideoRoomResponse =
          VideoRoomResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1VideoHandleId.toString())
              .pluginData(
                  VideoRoomPluginData.create()
                      .plugin("janus.plugin.videoroom")
                      .dataInfo(VideoRoomDataInfo.create().videoRoom("destroyed")));
      when(videoServerClient.sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyVideoRoomResponse);

      VideoServerResponse destroyVideoRoomPluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyVideoRoomPluginResponse);

      AudioBridgeResponse destroyAudioRoomResponse =
          AudioBridgeResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(meeting1AudioHandleId.toString())
              .pluginData(
                  AudioBridgePluginData.create()
                      .plugin("janus.plugin.audiobridge")
                      .dataInfo(AudioBridgeDataInfo.create().audioBridge("destroyed")));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyAudioRoomResponse);

      VideoServerResponse destroyAudioBridgePluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyAudioBridgePluginResponse);

      VideoServerResponse destroyConnectionResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(meeting1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(destroyConnectionResponse);

      videoServerService.stopMeeting(meeting1Id.toString());

      ArgumentCaptor<VideoServerMessageRequest> destroyVideoRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyVideoRoomPluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyAudioRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyAudioBridgePluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyConnectionRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              destroyVideoRoomRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1VideoHandleId.toString()),
              destroyVideoRoomPluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              destroyAudioRoomRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              destroyAudioBridgePluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), destroyConnectionRequestCaptor.capture());
      verify(videoServerMeetingRepository, times(1)).deleteById(meeting1Id.toString());

      assertEquals(1, destroyVideoRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyVideoRoomRequest = destroyVideoRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomDestroyRequest.create()
                      .request("destroy")
                      .room(meeting1VideoRoomId.toString())
                      .permanent(false)),
          destroyVideoRoomRequest);

      assertEquals(1, destroyVideoRoomPluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyVideoRoomPluginRequest =
          destroyVideoRoomPluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyVideoRoomPluginRequest);

      assertEquals(1, destroyAudioRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyAudioRoomRequest = destroyAudioRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeDestroyRequest.create()
                      .request("destroy")
                      .room(meeting1AudioRoomId.toString())
                      .permanent(false)),
          destroyAudioRoomRequest);

      assertEquals(1, destroyAudioBridgePluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyAudioBridgePluginRequest =
          destroyAudioBridgePluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyAudioBridgePluginRequest);

      assertEquals(1, destroyConnectionRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyConnectionRequest =
          destroyConnectionRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("destroy").apiSecret("token"),
          destroyConnectionRequest);
    }

    @Test
    void stopMeeting_testDestroysRemainingParticipantSessions() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      videoServerMeeting.videoServerSessions(
          List.of(
              VideoServerSession.create()
                  .userId(user1Id.toString())
                  .videoServerMeeting(videoServerMeeting)
                  .connectionId(user1SessionId.toString())
                  .audioHandleId(user1AudioHandleId.toString())
                  .videoOutHandleId(user1VideoOutHandleId.toString())
                  .videoInHandleId(user1VideoInHandleId.toString())
                  .screenHandleId(user1ScreenHandleId.toString())));
      VideoServerResponse success = VideoServerResponse.create().status("success");
      when(videoServerClient.sendHandleVideoServerRequest(any(), any(), any())).thenReturn(success);
      when(videoServerClient.sendConnectionVideoServerRequest(any(), any())).thenReturn(success);
      when(videoServerClient.sendAudioBridgeRequest(any(), any(), any()))
          .thenReturn(AudioBridgeResponse.create().status("success"));
      when(videoServerClient.sendVideoRoomRequest(any(), any(), any()))
          .thenReturn(VideoRoomResponse.create().status("success"));

      videoServerService.stopMeeting(meeting1Id.toString());

      InOrder inOrder = inOrder(videoServerClient);
      for (UUID handleId :
          List.of(
              user1AudioHandleId,
              user1VideoOutHandleId,
              user1VideoInHandleId,
              user1ScreenHandleId)) {
        inOrder
            .verify(videoServerClient)
            .sendHandleVideoServerRequest(
                eq(user1SessionId.toString()), eq(handleId.toString()), any());
      }
      inOrder
          .verify(videoServerClient)
          .sendConnectionVideoServerRequest(eq(user1SessionId.toString()), any());
      inOrder
          .verify(videoServerClient)
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()), eq(meeting1AudioHandleId.toString()), any());
      verify(videoServerClient)
          .sendVideoRoomRequest(
              eq(meeting1SessionId.toString()), eq(meeting1VideoHandleId.toString()), any());
      verify(videoServerClient, times(2))
          .sendHandleVideoServerRequest(eq(meeting1SessionId.toString()), any(), any());
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(eq(meeting1SessionId.toString()), any());
      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerMeetingRepository).deleteById(meeting1Id.toString());
    }

    @Test
    void stopMeeting_testDestroysRoomsThroughATemporarySessionWhenTheMeetingSessionIsGone() {
      createVideoServerMeeting(meeting1Id);
      String audioOpaqueId = "meeting/a/" + meeting1Id;
      String videoOpaqueId = "meeting/v/" + meeting1Id;
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()), eq(meeting1AudioHandleId.toString()), any()))
          .thenReturn(AudioBridgeResponse.create().status("error").error(janusError(458)));
      when(videoServerClient.sendVideoRoomRequest(
              eq(meeting1SessionId.toString()), eq(meeting1VideoHandleId.toString()), any()))
          .thenReturn(VideoRoomResponse.create().status("error").error(janusError(458)));
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(meeting1SessionId.toString()), any(), any()))
          .thenReturn(VideoServerResponse.create().status("error"));
      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(meeting1SessionId.toString()), any()))
          .thenReturn(VideoServerResponse.create().status("error"));
      temporarySessionAttachedTo("janus.plugin.audiobridge", audioOpaqueId, "temporary-audio");
      temporarySessionAttachedTo("janus.plugin.videoroom", videoOpaqueId, "temporary-video");
      when(videoServerClient.sendAudioBridgeRequest(
              eq(TEMPORARY_SESSION), eq("temporary-audio"), any()))
          .thenReturn(
              AudioBridgeResponse.create()
                  .status("success")
                  .pluginData(
                      AudioBridgePluginData.create()
                          .dataInfo(AudioBridgeDataInfo.create().audioBridge("destroyed"))));
      when(videoServerClient.sendVideoRoomRequest(
              eq(TEMPORARY_SESSION), eq("temporary-video"), any()))
          .thenReturn(
              VideoRoomResponse.create()
                  .status("success")
                  .pluginData(
                      VideoRoomPluginData.create()
                          .dataInfo(VideoRoomDataInfo.create().videoRoom("destroyed"))));

      videoServerService.stopMeeting(meeting1Id.toString());

      VideoServerMessageRequest destroyAudioRoom =
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeDestroyRequest.create()
                      .request("destroy")
                      .room(meeting1AudioRoomId.toString())
                      .permanent(false));
      VideoServerMessageRequest destroyVideoRoom =
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomDestroyRequest.create()
                      .request("destroy")
                      .room(meeting1VideoRoomId.toString())
                      .permanent(false));
      verify(videoServerClient)
          .sendAudioBridgeRequest(
              meeting1SessionId.toString(), meeting1AudioHandleId.toString(), destroyAudioRoom);
      verify(videoServerClient)
          .sendAudioBridgeRequest(TEMPORARY_SESSION, "temporary-audio", destroyAudioRoom);
      verify(videoServerClient)
          .sendVideoRoomRequest(
              meeting1SessionId.toString(), meeting1VideoHandleId.toString(), destroyVideoRoom);
      verify(videoServerClient)
          .sendVideoRoomRequest(TEMPORARY_SESSION, "temporary-video", destroyVideoRoom);
      verify(videoServerClient, times(2)).sendVideoServerRequest(janusRequest("create"));
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(
              eq(TEMPORARY_SESSION), attach("janus.plugin.audiobridge", audioOpaqueId));
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(
              eq(TEMPORARY_SESSION), attach("janus.plugin.videoroom", videoOpaqueId));
      verify(videoServerClient, times(2))
          .sendConnectionVideoServerRequest(eq(TEMPORARY_SESSION), janusRequest("destroy"));
      verify(videoServerClient, times(2))
          .sendHandleVideoServerRequest(eq(meeting1SessionId.toString()), any(), any());
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(eq(meeting1SessionId.toString()), any());
      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerMeetingRepository).deleteById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to stop a meeting that does not exist, it ignores it silently")
    void stopMeeting_testErrorMeetingNotExists() {
      videoServerService.stopMeeting(meeting1Id.toString());

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }
  }

  @Nested
  @DisplayName("Add Meeting Participant tests")
  class AddMeetingParticipantTests {

    @Test
    @DisplayName("add a participant in an existing meeting")
    void addMeetingParticipant_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);

      VideoServerResponse sessionResponse =
          VideoServerResponse.create()
              .status("success")
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1SessionId.toString()));
      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenReturn(sessionResponse);

      VideoServerResponse audioHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1AudioHandleId.toString()));

      VideoServerResponse videoOutHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1VideoOutHandleId.toString()));

      VideoServerResponse videoInHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1VideoInHandleId.toString()));

      VideoServerResponse screenHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1ScreenHandleId.toString()));

      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(
              audioHandleResponse,
              videoOutHandleResponse,
              videoInHandleResponse,
              screenHandleResponse);

      VideoRoomResponse joinPublisherVideoResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoOutHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(joinPublisherVideoResponse);

      VideoRoomResponse joinPublisherScreenResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1ScreenHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(joinPublisherScreenResponse);

      videoServerService.addMeetingParticipant(
          user1Id.toString(), queue1Id.toString(), meeting1Id.toString(), false, true);

      ArgumentCaptor<VideoServerMessageRequest> createConnectionRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> createHandleRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> joinPublisherVideoRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> joinPublisherScreenRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(createConnectionRequestCaptor.capture());
      verify(videoServerClient, times(4))
          .sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), createHandleRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              joinPublisherVideoRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              joinPublisherScreenRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1))
          .insert(
              VideoServerSession.create(user1Id.toString(), queue1Id.toString(), videoServerMeeting)
                  .connectionId(user1SessionId.toString())
                  .audioHandleId(user1AudioHandleId.toString())
                  .videoOutHandleId(user1VideoOutHandleId.toString())
                  .videoInHandleId(user1VideoInHandleId.toString())
                  .screenHandleId(user1ScreenHandleId.toString()));

      assertEquals(1, createConnectionRequestCaptor.getAllValues().size());
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("create").apiSecret("token"),
          createConnectionRequestCaptor.getValue());

      assertEquals(4, createHandleRequestCaptor.getAllValues().size());
      VideoServerMessageRequest audioHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(0);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.audiobridge")
              .apiSecret("token")
              .opaqueId("a/" + user1Id.toString() + "/" + meeting1Id.toString()),
          audioHandleMessageRequest);
      VideoServerMessageRequest videoOutHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(1);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.videoroom")
              .apiSecret("token")
              .opaqueId("vo/" + user1Id.toString() + "/" + meeting1Id.toString()),
          videoOutHandleMessageRequest);
      VideoServerMessageRequest videoInHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(2);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.videoroom")
              .apiSecret("token")
              .opaqueId("vi/" + user1Id.toString() + "/" + meeting1Id.toString()),
          videoInHandleMessageRequest);
      VideoServerMessageRequest screenHandleMessageRequest =
          createHandleRequestCaptor.getAllValues().get(3);
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("attach")
              .pluginName("janus.plugin.videoroom")
              .apiSecret("token")
              .opaqueId("s/" + user1Id.toString() + "/" + meeting1Id.toString()),
          screenHandleMessageRequest);

      assertEquals(1, joinPublisherVideoRequestCaptor.getAllValues().size());
      VideoServerMessageRequest joinPublisherVideoRequest =
          joinPublisherVideoRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomJoinRequest.create()
                      .request("join")
                      .ptype("publisher")
                      .room(meeting1VideoRoomId.toString())
                      .id(user1Id.toString() + "/video")),
          joinPublisherVideoRequest);

      assertEquals(1, joinPublisherScreenRequestCaptor.getAllValues().size());
      VideoServerMessageRequest joinPublisherScreenRequest =
          joinPublisherScreenRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomJoinRequest.create()
                      .request("join")
                      .ptype("publisher")
                      .room(meeting1VideoRoomId.toString())
                      .id(user1Id.toString() + "/screen")),
          joinPublisherScreenRequest);
    }

    @Test
    @DisplayName("Try to add a participant which is already in")
    void addMeetingParticipant_testIgnoreAlreadyPresent() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .screenHandleId(user1ScreenHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.addMeetingParticipant(
          user1Id.toString(), queue1Id.toString(), meeting1Id.toString(), false, true);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to add a participant in a meeting that does not exist")
    void addMeetingParticipant_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.addMeetingParticipant(
                  user1Id.toString(), queue1Id.toString(), meeting1Id.toString(), false, true),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to add a participant in a meeting but create connection fails")
    void addMeetingParticipant_testErrorCreateConnectionFails() {
      createVideoServerMeeting(meeting1Id);

      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenThrow(new VideoServerException());

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.addMeetingParticipant(
                  user1Id.toString(), queue1Id.toString(), meeting1Id.toString(), false, true),
          "An error occurred while adding participant " + user1Id + " to meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(any(VideoServerMessageRequest.class));
    }

    @Test
    @DisplayName(
        "Try to add a participant in a meeting but video server returns error joining as publisher")
    void addMeetingParticipant_testErrorJoiningAsPublisher() {
      createVideoServerMeeting(meeting1Id);

      VideoServerResponse sessionResponse =
          VideoServerResponse.create()
              .status("success")
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1SessionId.toString()));
      when(videoServerClient.sendVideoServerRequest(any(VideoServerMessageRequest.class)))
          .thenReturn(sessionResponse);

      VideoServerResponse audioHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1AudioHandleId.toString()));

      VideoServerResponse videoOutHandleResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .data(VideoServerDataInfo.create().id(user1VideoOutHandleId.toString()));

      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(audioHandleResponse, videoOutHandleResponse);

      VideoRoomResponse joinPublisherVideoResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(joinPublisherVideoResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.addMeetingParticipant(
                  user1Id.toString(), queue1Id.toString(), meeting1Id.toString(), false, true),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is joining video room as publisher");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoServerRequest(any(VideoServerMessageRequest.class));
      verify(videoServerClient, times(4))
          .sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), any(VideoServerMessageRequest.class));
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Destroy Meeting Participant tests")
  class DestroyMeetingParticipantTests {

    @Test
    @DisplayName("destroy a participant in a meeting when it's in")
    void destroyMeetingParticipant_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .screenHandleId(user1ScreenHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoServerResponse destroyAudioBridgePluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyAudioBridgePluginResponse);

      VideoServerResponse destroyVideoOutRoomPluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyVideoOutRoomPluginResponse);

      VideoServerResponse destroyVideoInRoomPluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyVideoInRoomPluginResponse);

      VideoServerResponse destroyVideoScreenPluginResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(destroyVideoScreenPluginResponse);

      VideoServerResponse destroyConnectionResponse =
          VideoServerResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), any(VideoServerMessageRequest.class)))
          .thenReturn(destroyConnectionResponse);

      videoServerService.destroyMeetingParticipant(user1Id.toString(), meeting1Id.toString());

      ArgumentCaptor<VideoServerMessageRequest> destroyAudioBridgePluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyVideoInRoomPluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyVideoOutRoomPluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyVideoScreenPluginRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerMessageRequest> destroyConnectionRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              destroyAudioBridgePluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              destroyVideoOutRoomPluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              destroyVideoInRoomPluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendHandleVideoServerRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              destroyVideoScreenPluginRequestCaptor.capture());
      verify(videoServerClient, times(1))
          .sendConnectionVideoServerRequest(
              eq(user1SessionId.toString()), destroyConnectionRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1)).remove(videoServerSession);

      assertEquals(1, destroyAudioBridgePluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyAudioBridgePluginRequest =
          destroyAudioBridgePluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyAudioBridgePluginRequest);

      assertEquals(1, destroyVideoOutRoomPluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyVideoOutRoomPluginRequest =
          destroyVideoOutRoomPluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyVideoOutRoomPluginRequest);

      assertEquals(1, destroyVideoInRoomPluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyVideoInRoomPluginRequest =
          destroyVideoInRoomPluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyVideoInRoomPluginRequest);

      assertEquals(1, destroyVideoScreenPluginRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyVideoScreenPluginRequest =
          destroyVideoScreenPluginRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("detach").apiSecret("token"),
          destroyVideoScreenPluginRequest);

      assertEquals(1, destroyConnectionRequestCaptor.getAllValues().size());
      VideoServerMessageRequest destroyConnectionRequest =
          destroyConnectionRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create().messageRequest("destroy").apiSecret("token"),
          destroyConnectionRequest);
    }

    @Test
    @DisplayName(
        "Try to destroy a participant in a meeting that does not exist, it ignores it silently")
    void destroyMeetingParticipant_testErrorMeetingNotExists() {
      videoServerService.destroyMeetingParticipant(user1Id.toString(), meeting1Id.toString());

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to destroy a participant in a meeting when it's not in, it ignores it silently")
    void destroyMeetingParticipant_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      videoServerService.destroyMeetingParticipant(user1Id.toString(), meeting1Id.toString());

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }
  }

  @Nested
  @DisplayName("Update media stream tests")
  class UpdateMediaStreamTests {

    @Test
    @DisplayName("enable video stream in a meeting")
    void updateMediaStream_testEnableVideoOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse publishStreamVideoRoomResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoOutHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(publishStreamVideoRoomResponse);

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(true)
              .sdp("session-description-protocol"));

      ArgumentCaptor<VideoServerMessageRequest> publishStreamVideoRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              publishStreamVideoRoomRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, publishStreamVideoRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest publishStreamVideoRoomRequest =
          publishStreamVideoRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomPublishRequest.create()
                      .request("publish")
                      .filename("video" + "_" + user1Id + "_" + "20220101T120000"))
              .rtcSessionDescription(
                  RtcSessionDescription.create()
                      .type(RtcType.OFFER)
                      .sdp("session-description-protocol")),
          publishStreamVideoRoomRequest);

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSessionUpdated = videoServerSessionCaptor.getValue();
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(true),
          videoServerSessionUpdated);
    }

    @Test
    @DisplayName("enable screen stream in a meeting")
    void updateMediaStream_testEnableScreenOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse publishStreamVideoRoomResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1ScreenHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(publishStreamVideoRoomResponse);

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.SCREEN)
              .enabled(true)
              .sdp("session-description-protocol"));

      ArgumentCaptor<VideoServerMessageRequest> publishStreamVideoRoomRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              publishStreamVideoRoomRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, publishStreamVideoRoomRequestCaptor.getAllValues().size());
      VideoServerMessageRequest publishStreamVideoRoomRequest =
          publishStreamVideoRoomRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomPublishRequest.create()
                      .request("publish")
                      .filename("screen" + "_" + user1Id + "_" + "20220101T120000"))
              .rtcSessionDescription(
                  RtcSessionDescription.create()
                      .type(RtcType.OFFER)
                      .sdp("session-description-protocol")),
          publishStreamVideoRoomRequest);

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSessionUpdated = videoServerSessionCaptor.getValue();
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(true),
          videoServerSessionUpdated);
    }

    @Test
    @DisplayName("disable video stream in a meeting")
    void updateMediaStream_testDisableVideoOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(false)
              .sdp("session-description-protocol"));

      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSessionUpdated = videoServerSessionCaptor.getValue();
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(false),
          videoServerSessionUpdated);
    }

    @Test
    @DisplayName("disable screen stream in a meeting")
    void updateMediaStream_testDisableScreenOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.SCREEN)
              .enabled(false)
              .sdp("session-description-protocol"));

      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSessionUpdated = videoServerSessionCaptor.getValue();
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(false),
          videoServerSessionUpdated);
    }

    @Test
    @DisplayName("Try to update media stream on a meeting that does not exist")
    void updateMediaStream_testErrorMeetingNotExists() {
      MediaStreamSettingsDto mediaStreamSettingsDto =
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(true)
              .sdp("session-description-protocol");

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateMediaStream(
                  user1Id.toString(), meeting1Id.toString(), mediaStreamSettingsDto),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to update media stream on a meeting of a participant that is not in")
    void updateMediaStream_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      MediaStreamSettingsDto mediaStreamSettingsDto =
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(true)
              .sdp("session-description-protocol");

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateMediaStream(
                  user1Id.toString(), meeting1Id.toString(), mediaStreamSettingsDto),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to update media stream on a meeting but video server returns error publishing video"
            + " stream")
    void updateMediaStream_testErrorPublishingVideoStream() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse publishStreamVideoRoomResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(publishStreamVideoRoomResponse);

      MediaStreamSettingsDto mediaStreamSettingsDto =
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(true)
              .sdp("session-description-protocol");
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateMediaStream(
                  user1Id.toString(), meeting1Id.toString(), mediaStreamSettingsDto),
          "An error occurred while connection id "
              + queue1Id.toString()
              + " is publishing video stream");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }

    @Test
    @DisplayName("Try to enable video stream on a meeting when it is already enabled")
    void updateMediaStream_testIgnoreVideoStreamAlreadyEnabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(true)
              .sdp("session-description-protocol"));

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to enable screen stream on a meeting when it is already enabled")
    void updateMediaStream_testIgnoreScreenStreamAlreadyEnabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.SCREEN)
              .enabled(true)
              .sdp("session-description-protocol"));

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to disable video stream on a meeting when it is already disabled")
    void updateMediaStream_testIgnoreVideoStreamAlreadyDisabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .videoOutHandleId(user1VideoOutHandleId.toString())
              .videoOutStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.VIDEO)
              .enabled(false)
              .sdp("session-description-protocol"));

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to disable screen stream on a meeting when it is already disabled")
    void updateMediaStream_testIgnoreScreenStreamAlreadyDisabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .screenHandleId(user1ScreenHandleId.toString())
              .screenStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          MediaStreamSettingsDto.create()
              .type(TypeEnum.SCREEN)
              .enabled(false)
              .sdp("session-description-protocol"));

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }
  }

  @Nested
  @DisplayName("enable audio stream in a meeting")
  class UpdateAudioStreamTests {

    @Test
    @DisplayName("enable audio stream test")
    void updateAudioStream_testEnableOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse updateAudioStreamResponse =
          AudioBridgeResponse.create()
              .status("success")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1AudioHandleId.toString())
              .pluginData(
                  AudioBridgePluginData.create()
                      .plugin("janus.plugin.audiobridge")
                      .dataInfo(AudioBridgeDataInfo.create().audioBridge("success")));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateAudioStreamResponse);

      videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true);

      ArgumentCaptor<VideoServerMessageRequest> updateAudioStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              updateAudioStreamRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, updateAudioStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest updateAudioStreamRequest =
          updateAudioStreamRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeMuteRequest.create()
                      .request("unmute")
                      .room(meeting1AudioRoomId.toString())
                      .id(user1Id.toString())),
          updateAudioStreamRequest);

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSessionUpdated = videoServerSessionCaptor.getValue();
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(true),
          videoServerSessionUpdated);
    }

    @Test
    void updateAudioStream_testMutesThroughATemporarySessionWhenTheMeetingHandleIsGone() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));
      String audioOpaqueId = "meeting/a/" + meeting1Id;
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()), eq(meeting1AudioHandleId.toString()), any()))
          .thenReturn(AudioBridgeResponse.create().status("error").error(janusError(459)));
      temporarySessionAttachedTo("janus.plugin.audiobridge", audioOpaqueId, "temporary-audio");
      when(videoServerClient.sendAudioBridgeRequest(
              eq(TEMPORARY_SESSION), eq("temporary-audio"), any()))
          .thenReturn(
              AudioBridgeResponse.create()
                  .status("success")
                  .pluginData(
                      AudioBridgePluginData.create()
                          .dataInfo(AudioBridgeDataInfo.create().audioBridge("success"))));

      videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true);

      VideoServerMessageRequest unmute =
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  AudioBridgeMuteRequest.create()
                      .request("unmute")
                      .room(meeting1AudioRoomId.toString())
                      .id(user1Id.toString()));
      verify(videoServerClient)
          .sendAudioBridgeRequest(
              meeting1SessionId.toString(), meeting1AudioHandleId.toString(), unmute);
      verify(videoServerClient)
          .sendAudioBridgeRequest(TEMPORARY_SESSION, "temporary-audio", unmute);
      verify(videoServerClient).sendVideoServerRequest(janusRequest("create"));
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(
              eq(TEMPORARY_SESSION), attach("janus.plugin.audiobridge", audioOpaqueId));
      verify(videoServerClient)
          .sendConnectionVideoServerRequest(eq(TEMPORARY_SESSION), janusRequest("destroy"));
      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerSessionRepository).update(videoServerSession);
      assertTrue(videoServerSession.hasAudioStreamOn());
    }

    @Test
    @DisplayName("Try to update audio stream on a meeting that does not exist")
    void updateAudioStream_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to update audio stream on a meeting of a participant that is not in")
    void updateAudioStream_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to update audio stream on a meeting but video server returns error enabling audio"
            + " stream")
    void updateAudioStream_testErrorEnablingAudioStream() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse updateAudioStreamResponse =
          AudioBridgeResponse.create()
              .status("error")
              .pluginData(
                  AudioBridgePluginData.create()
                      .plugin("janus.plugin.audiobridge")
                      .dataInfo(AudioBridgeDataInfo.create().audioBridge("error")));
      when(videoServerClient.sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateAudioStreamResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true),
          "An error occurred while setting audio stream status for "
              + user1Id
              + " with connection id "
              + queue1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(meeting1SessionId.toString()),
              eq(meeting1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }

    @Test
    @DisplayName("Try to enable audio stream on a meeting when it is already enabled")
    void updateAudioStream_testIgnoreAudioStreamAlreadyEnabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), true);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to disable audio stream on a meeting when it is already disabled")
    void updateAudioStream_testIgnoreAudioStreamAlreadyDisabled() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .audioHandleId(user1AudioHandleId.toString())
              .audioStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      videoServerService.updateAudioStream(user1Id.toString(), meeting1Id.toString(), false);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }
  }

  @Nested
  @DisplayName("Answer rtc media stream tests")
  class AnswerRtcMediaStreamTests {

    @Test
    @DisplayName("send answer for video stream")
    void answerRtcMediaStream_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse answerRtcMediaStreamResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(answerRtcMediaStreamResponse);

      videoServerService.answerRtcMediaStream(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      ArgumentCaptor<VideoServerMessageRequest> answerRtcMediaStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              answerRtcMediaStreamRequestCaptor.capture());

      assertEquals(1, answerRtcMediaStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest answerRtcMediaStreamRequest =
          answerRtcMediaStreamRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(VideoRoomStartVideoInRequest.create().request("start"))
              .rtcSessionDescription(
                  RtcSessionDescription.create()
                      .type(RtcType.ANSWER)
                      .sdp("session-description-protocol")),
          answerRtcMediaStreamRequest);
    }

    @Test
    @DisplayName("Try to send answer for media stream on a meeting that does not exist")
    void answerRtcMediaStream_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.answerRtcMediaStream(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to send answer for media stream on a meeting of a participant that is not in")
    void answerRtcMediaStream_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.answerRtcMediaStream(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to send answer for media stream on a meeting but video server returns error which is"
            + " ignored")
    void answerRtcMediaStream_testIgnoreErrorStartingReceivingVideoStreams() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(false);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse answerRtcMediaStreamResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(answerRtcMediaStreamResponse);

      videoServerService.answerRtcMediaStream(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Update subscriptions media stream tests")
  class UpdateSubscriptionsMediaStreamTests {

    @Test
    @DisplayName("subscribe to another participant stream video for first time")
    void updateSubscriptionsMediaStream_testJoinSubscriberOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user2VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession1, videoServerSession2));

      VideoRoomResponse joinSubscriberResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(joinSubscriberResponse);

      videoServerService.updateSubscriptionsMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString()))));

      ArgumentCaptor<VideoServerSession> videoServerSessionCaptor =
          ArgumentCaptor.forClass(VideoServerSession.class);
      ArgumentCaptor<VideoServerMessageRequest> joinSubscriberRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              joinSubscriberRequestCaptor.capture());
      verify(videoServerSessionRepository, times(1)).update(videoServerSessionCaptor.capture());

      assertEquals(1, joinSubscriberRequestCaptor.getAllValues().size());
      VideoServerMessageRequest joinSubscriberRequest = joinSubscriberRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomJoinRequest.create()
                      .request("join")
                      .ptype("subscriber")
                      .useMsid(true)
                      .room(meeting1VideoRoomId.toString())
                      .streams(
                          List.of(
                              Stream.create()
                                  .feed(
                                      Feed.create()
                                          .type(MediaType.VIDEO)
                                          .userId(user2Id.toString())
                                          .toString())))),
          joinSubscriberRequest);

      assertEquals(1, videoServerSessionCaptor.getAllValues().size());
      VideoServerSession videoServerSession = videoServerSessionCaptor.getAllValues().get(0);
      assertEquals(
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(true),
          videoServerSession);
    }

    @Test
    @DisplayName("subscribe to another participant stream video")
    void updateSubscriptionsMediaStream_testSubscribeOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(true);
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user2VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession1, videoServerSession2));

      VideoRoomResponse updateSubscriptionsMediaStreamResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateSubscriptionsMediaStreamResponse);

      videoServerService.updateSubscriptionsMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString()))));

      ArgumentCaptor<VideoServerMessageRequest> updateSubscriptionsMediaStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              updateSubscriptionsMediaStreamRequestCaptor.capture());

      assertEquals(1, updateSubscriptionsMediaStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest updateSubscriptionMediaStreamRequest =
          updateSubscriptionsMediaStreamRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomUpdateSubscriptionsRequest.create()
                      .request("update")
                      .subscriptions(
                          List.of(
                              Stream.create()
                                  .feed(
                                      Feed.create()
                                          .type(MediaType.VIDEO)
                                          .userId(user2Id.toString())
                                          .toString())))
                      .unsubscriptions(List.of())),
          updateSubscriptionMediaStreamRequest);
    }

    @Test
    @DisplayName("unsubscribe from another participant stream video")
    void updateSubscriptionsMediaStream_testUnSubscribeOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(true);
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user2VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession1, videoServerSession2));

      VideoRoomResponse updateSubscriptionsMediaStreamResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateSubscriptionsMediaStreamResponse);

      videoServerService.updateSubscriptionsMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          SubscriptionUpdatesDto.create()
              .unsubscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString()))));

      ArgumentCaptor<VideoServerMessageRequest> updateSubscriptionsMediaStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              updateSubscriptionsMediaStreamRequestCaptor.capture());

      assertEquals(1, updateSubscriptionsMediaStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest updateSubscriptionMediaStreamRequest =
          updateSubscriptionsMediaStreamRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomUpdateSubscriptionsRequest.create()
                      .request("update")
                      .subscriptions(List.of())
                      .unsubscriptions(
                          List.of(
                              Stream.create()
                                  .feed(
                                      Feed.create()
                                          .type(MediaType.VIDEO)
                                          .userId(user2Id.toString())
                                          .toString())))),
          updateSubscriptionMediaStreamRequest);
    }

    @Test
    @DisplayName("subscribe and unsubscribe to and from other participants' stream video")
    void updateSubscriptionsMediaStream_testSubscribeAndUnSubscribeOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(true);
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user2VideoInHandleId.toString());
      VideoServerSession videoServerSession3 =
          VideoServerSession.create()
              .userId(user3Id.toString())
              .queueId(queue3Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user3SessionId.toString())
              .videoInHandleId(user3VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(
          List.of(videoServerSession1, videoServerSession2, videoServerSession3));

      VideoRoomResponse updateSubscriptionsMediaStreamResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateSubscriptionsMediaStreamResponse);

      videoServerService.updateSubscriptionsMediaStream(
          user1Id.toString(),
          meeting1Id.toString(),
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString())))
              .unsubscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user3Id.toString()))));

      ArgumentCaptor<VideoServerMessageRequest> updateSubscriptionsMediaStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              updateSubscriptionsMediaStreamRequestCaptor.capture());

      assertEquals(1, updateSubscriptionsMediaStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest updateSubscriptionMediaStreamRequest =
          updateSubscriptionsMediaStreamRequestCaptor.getValue();
      assertEquals(
          VideoServerMessageRequest.create()
              .messageRequest("message")
              .apiSecret("token")
              .videoServerPluginRequest(
                  VideoRoomUpdateSubscriptionsRequest.create()
                      .request("update")
                      .subscriptions(
                          List.of(
                              Stream.create()
                                  .feed(
                                      Feed.create()
                                          .type(MediaType.VIDEO)
                                          .userId(user2Id.toString())
                                          .toString())))
                      .unsubscriptions(
                          List.of(
                              Stream.create()
                                  .feed(
                                      Feed.create()
                                          .type(MediaType.VIDEO)
                                          .userId(user3Id.toString())
                                          .toString())))),
          updateSubscriptionMediaStreamRequest);
    }

    @Test
    @DisplayName("Try to update subscriptions for media stream on a meeting that does not exist")
    void updateSubscriptionsMediaStream_testErrorMeetingNotExists() {
      SubscriptionUpdatesDto subscriptionUpdatesDto =
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString())));
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateSubscriptionsMediaStream(
                  user1Id.toString(), meeting1Id.toString(), subscriptionUpdatesDto),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to update subscriptions for media stream on a meeting of a participant that is not in")
    void updateSubscriptionsMediaStream_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      SubscriptionUpdatesDto subscriptionUpdatesDto =
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString())));
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateSubscriptionsMediaStream(
                  user1Id.toString(), meeting1Id.toString(), subscriptionUpdatesDto),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to update subscriptions for media stream on a meeting but video server returns error"
            + " joining as subscriber")
    void updateSubscriptionsMediaStream_testErrorJoiningAsSubscriber() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession1, videoServerSession2));

      VideoRoomResponse joinSubscriberResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(joinSubscriberResponse);

      SubscriptionUpdatesDto subscriptionUpdatesDto =
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString())));
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.updateSubscriptionsMediaStream(
                  user1Id.toString(), meeting1Id.toString(), subscriptionUpdatesDto),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is joining video room as subscriber"
              + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }

    @Test
    @DisplayName(
        "Try to update subscriptions for media stream on a meeting but video server returns error"
            + " which is ignored")
    void updateSubscriptionsMediaStream_testIgnoreErrorUpdatingSubscriptions() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession1 =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString())
              .videoInStreamOn(true);
      VideoServerSession videoServerSession2 =
          VideoServerSession.create()
              .userId(user2Id.toString())
              .queueId(queue2Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user2SessionId.toString())
              .videoInHandleId(user2VideoInHandleId.toString())
              .videoInStreamOn(true);
      videoServerMeeting.videoServerSessions(List.of(videoServerSession1, videoServerSession2));

      VideoRoomResponse updateSubscriptionsMediaStreamResponse =
          VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(updateSubscriptionsMediaStreamResponse);

      SubscriptionUpdatesDto subscriptionUpdatesDto =
          SubscriptionUpdatesDto.create()
              .subscribe(
                  List.of(
                      MediaStreamDto.create()
                          .type(MediaStreamDto.TypeEnum.VIDEO)
                          .userId(user2Id.toString())));

      videoServerService.updateSubscriptionsMediaStream(
          user1Id.toString(), meeting1Id.toString(), subscriptionUpdatesDto);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Offer rtc audio stream tests")
  class OfferRtcAudioStreamTests {

    @Test
    @DisplayName("send offer for audio stream")
    void offerRtcAudioStream_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse offerRtcAudioStreamResponse =
          AudioBridgeResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1AudioHandleId.toString());
      when(videoServerClient.sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(offerRtcAudioStreamResponse);

      videoServerService.offerRtcAudioStream(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      ArgumentCaptor<VideoServerMessageRequest> offerRtcAudioStreamRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              offerRtcAudioStreamRequestCaptor.capture());

      assertEquals(1, offerRtcAudioStreamRequestCaptor.getAllValues().size());
      VideoServerMessageRequest offerRtcAudioStreamRequest =
          offerRtcAudioStreamRequestCaptor.getValue();
      assertEquals("message", offerRtcAudioStreamRequest.getMessageRequest());
      assertEquals("token", offerRtcAudioStreamRequest.getApiSecret());
      assertEquals(
          "session-description-protocol",
          offerRtcAudioStreamRequest.getRtcSessionDescription().getSdp());
      AudioBridgeJoinRequest audioBridgeJoinRequest =
          (AudioBridgeJoinRequest) offerRtcAudioStreamRequest.getVideoServerPluginRequest();
      assertEquals("join", audioBridgeJoinRequest.getRequest());
      assertEquals(meeting1AudioRoomId.toString(), audioBridgeJoinRequest.getRoom());
      assertTrue(audioBridgeJoinRequest.getMuted());
      assertEquals(
          "audio" + "_" + user1Id + "_" + "20220101T120000", audioBridgeJoinRequest.getFilename());
    }

    @Test
    @DisplayName("Try to send offer for audio stream on a meeting that does not exist")
    void offerRtcAudioStream_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.offerRtcAudioStream(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName("Try to send offer for audio stream on a meeting of a participant that is not in")
    void offerRtcAudioStream_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.offerRtcAudioStream(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to send offer for audio stream on a meeting but video server returns error joining"
            + " audio room")
    void offerRtcAudioStream_testErrorJoiningAudioRoom() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse offerRtcAudioStreamResponse =
          AudioBridgeResponse.create().status("error");
      when(videoServerClient.sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(offerRtcAudioStreamResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.offerRtcAudioStream(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is joining the audio room");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Ice restart audio tests")
  class IceRestartAudioTests {

    @Test
    @DisplayName("It triggers ice restart for audio")
    void iceRestartAudio_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse iceRestartAudioResponse =
          AudioBridgeResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1AudioHandleId.toString());
      when(videoServerClient.sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartAudioResponse);

      videoServerService.iceRestartAudio(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      ArgumentCaptor<VideoServerMessageRequest> iceRestartAudioRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              iceRestartAudioRequestCaptor.capture());

      assertEquals(1, iceRestartAudioRequestCaptor.getAllValues().size());
      VideoServerMessageRequest iceRestartAudioRequest = iceRestartAudioRequestCaptor.getValue();
      assertEquals("message", iceRestartAudioRequest.getMessageRequest());
      assertEquals("token", iceRestartAudioRequest.getApiSecret());
      assertEquals(
          "session-description-protocol",
          iceRestartAudioRequest.getRtcSessionDescription().getSdp());
      AudioBridgeConfigureRequest audioBridgeConfigureRequest =
          (AudioBridgeConfigureRequest) iceRestartAudioRequest.getVideoServerPluginRequest();
      assertEquals("configure", audioBridgeConfigureRequest.getRequest());
    }

    @Test
    @DisplayName("Try to trigger ice restart for audio stream on a meeting that does not exist")
    void iceRestartAudio_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartAudio(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for audio stream on a meeting of a participant that is not in")
    void iceRestartAudio_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartAudio(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for audio stream on a meeting but video server returns error")
    void iceRestartAudio_testErrorResponseFromVideoServer() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      AudioBridgeResponse iceRestartAudioResponse = AudioBridgeResponse.create().status("error");
      when(videoServerClient.sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartAudioResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartAudio(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is triggering audio ice restart");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendAudioBridgeRequest(
              eq(user1SessionId.toString()),
              eq(user1AudioHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Ice restart video tests")
  class IceRestartVideoTests {

    @Test
    @DisplayName("It triggers ice restart for video in")
    void iceRestartVideoIn_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartVideoInResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoInHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartVideoInResponse);

      videoServerService.iceRestartVideo(user1Id.toString(), meeting1Id.toString(), null);

      ArgumentCaptor<VideoServerMessageRequest> iceRestartVideoInRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              iceRestartVideoInRequestCaptor.capture());

      assertEquals(1, iceRestartVideoInRequestCaptor.getAllValues().size());
      VideoServerMessageRequest iceRestartVideoInRequest =
          iceRestartVideoInRequestCaptor.getValue();
      assertEquals("message", iceRestartVideoInRequest.getMessageRequest());
      assertEquals("token", iceRestartVideoInRequest.getApiSecret());
      assertNull(iceRestartVideoInRequest.getRtcSessionDescription());
      VideoRoomConfigureRequest videoRoomConfigureRequest =
          (VideoRoomConfigureRequest) iceRestartVideoInRequest.getVideoServerPluginRequest();
      assertEquals("configure", videoRoomConfigureRequest.getRequest());
      assertTrue(videoRoomConfigureRequest.getRestart());
    }

    @Test
    @DisplayName("It triggers ice restart for video out")
    void iceRestartVideoOut_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartVideoOutResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1VideoOutHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartVideoOutResponse);

      videoServerService.iceRestartVideo(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      ArgumentCaptor<VideoServerMessageRequest> iceRestartVideoOutRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              iceRestartVideoOutRequestCaptor.capture());

      assertEquals(1, iceRestartVideoOutRequestCaptor.getAllValues().size());
      VideoServerMessageRequest iceRestartVideoOutRequest =
          iceRestartVideoOutRequestCaptor.getValue();
      assertEquals("message", iceRestartVideoOutRequest.getMessageRequest());
      assertEquals("token", iceRestartVideoOutRequest.getApiSecret());
      assertEquals(
          "session-description-protocol",
          iceRestartVideoOutRequest.getRtcSessionDescription().getSdp());
      VideoRoomConfigureRequest videoRoomConfigureRequest =
          (VideoRoomConfigureRequest) iceRestartVideoOutRequest.getVideoServerPluginRequest();
      assertEquals("configure", videoRoomConfigureRequest.getRequest());
    }

    @Test
    @DisplayName("Try to trigger ice restart for video stream on a meeting that does not exist")
    void iceRestartVideo_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartVideo(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for video stream on a meeting of a participant that is not in")
    void iceRestartVideo_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartVideo(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for video in stream on a meeting but video server returns"
            + " error")
    void iceRestartVideoIn_testErrorResponseFromVideoServer() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartVideoInResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartVideoInResponse);

      assertThrows(
          VideoServerException.class,
          () -> videoServerService.iceRestartVideo(user1Id.toString(), meeting1Id.toString(), null),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is triggering video in ice restart");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for video out stream on a meeting but video server returns"
            + " error")
    void iceRestartVideoOut_testErrorResponseFromVideoServer() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoOutHandleId(user1VideoOutHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartVideoOutResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartVideoOutResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartVideo(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is triggering video out ice restart");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoOutHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Ice restart screen tests")
  class IceRestartScreenTests {

    @Test
    @DisplayName("It triggers ice restart for screen")
    void iceRestartScreen_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartScreenResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id")
              .handleId(user1ScreenHandleId.toString());
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartScreenResponse);

      videoServerService.iceRestartScreen(
          user1Id.toString(), meeting1Id.toString(), "session-description-protocol");

      ArgumentCaptor<VideoServerMessageRequest> iceRestartScreenRequestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              iceRestartScreenRequestCaptor.capture());

      assertEquals(1, iceRestartScreenRequestCaptor.getAllValues().size());
      VideoServerMessageRequest iceRestartScreenRequest = iceRestartScreenRequestCaptor.getValue();
      assertEquals("message", iceRestartScreenRequest.getMessageRequest());
      assertEquals("token", iceRestartScreenRequest.getApiSecret());
      assertEquals(
          "session-description-protocol",
          iceRestartScreenRequest.getRtcSessionDescription().getSdp());
      VideoRoomConfigureRequest videoRoomConfigureRequest =
          (VideoRoomConfigureRequest) iceRestartScreenRequest.getVideoServerPluginRequest();
      assertEquals("configure", videoRoomConfigureRequest.getRequest());
    }

    @Test
    @DisplayName("Try to trigger ice restart for screen stream on a meeting that does not exist")
    void iceRestartScreen_testErrorMeetingNotExists() {
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartScreen(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No videoserver meeting found for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for screen stream on a meeting of a participant that is not in")
    void iceRestartScreen_testErrorParticipantNotExists() {
      createVideoServerMeeting(meeting1Id);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartScreen(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "No Videoserver session found for user " + user1Id + " for the meeting " + meeting1Id);

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
    }

    @Test
    @DisplayName(
        "Try to trigger ice restart for screen stream on a meeting but video server returns error")
    void iceRestartScreen_testErrorResponseFromVideoServer() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .screenHandleId(user1ScreenHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse iceRestartScreenResponse = VideoRoomResponse.create().status("error");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(iceRestartScreenResponse);

      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.iceRestartScreen(
                  user1Id.toString(), meeting1Id.toString(), "session-description-protocol"),
          "An error occurred while user "
              + user1Id
              + " with connection id "
              + queue1Id
              + " is triggering screen ice restart");

      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1ScreenHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }

  @Nested
  @DisplayName("Video server down tests")
  class VideoServerDownTests {

    private VideoServerSession joinUser1(VideoServerMeeting videoServerMeeting) {
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .audioHandleId(user1AudioHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));
      return videoServerSession;
    }

    @Test
    void leave_afterTheVideoServerShutDown_forgetsTheSessionWithoutCallingTheVideoServer() {
      VideoServerSession videoServerSession = joinUser1(createVideoServerMeeting(meeting1Id));
      when(videoServerMonitor.isShutDown()).thenReturn(true);

      videoServerService.destroyMeetingParticipant(user1Id.toString(), meeting1Id.toString());

      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerSessionRepository).remove(videoServerSession);
    }

    @Test
    void leave_fromAVideoServerThatDoesNotAnswer_keepsTheSession() {
      joinUser1(createVideoServerMeeting(meeting1Id));
      when(videoServerClient.sendHandleVideoServerRequest(any(), any(), any()))
          .thenThrow(new VideoServerException("Something went wrong executing request"));

      String user = user1Id.toString();
      String meeting = meeting1Id.toString();

      assertThrows(
          VideoServerException.class,
          () -> videoServerService.destroyMeetingParticipant(user, meeting));

      verify(videoServerMeetingRepository).getById(meeting);
      verify(videoServerClient).sendHandleVideoServerRequest(any(), any(), any());
    }

    @Test
    void stop_onAVideoServerThatDoesNotAnswer_keepsTheMeeting() {
      createVideoServerMeeting(meeting1Id);
      when(videoServerClient.sendAudioBridgeRequest(any(), any(), any()))
          .thenThrow(new VideoServerException("Something went wrong executing request"));

      String meeting = meeting1Id.toString();

      assertThrows(VideoServerException.class, () -> videoServerService.stopMeeting(meeting));

      verify(videoServerMeetingRepository).getById(meeting);
      verify(videoServerClient).sendAudioBridgeRequest(any(), any(), any());
    }

    @Test
    void stop_afterTheVideoServerShutDown_forgetsTheMeetingWithoutCallingTheVideoServer() {
      createVideoServerMeeting(meeting1Id);
      when(videoServerMonitor.isShutDown()).thenReturn(true);

      videoServerService.stopMeeting(meeting1Id.toString());

      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerMeetingRepository).deleteById(meeting1Id.toString());
    }

    @Test
    void leave_fromARestartedVideoServerThatNoLongerHasTheSession_stillForgetsIt() {
      VideoServerSession videoServerSession = joinUser1(createVideoServerMeeting(meeting1Id));
      VideoServerResponse noSuchSession = VideoServerResponse.create().status("error");
      when(videoServerClient.sendHandleVideoServerRequest(any(), any(), any()))
          .thenReturn(noSuchSession);
      when(videoServerClient.sendConnectionVideoServerRequest(any(), any()))
          .thenReturn(noSuchSession);

      videoServerService.destroyMeetingParticipant(user1Id.toString(), meeting1Id.toString());

      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerClient, times(4)).sendHandleVideoServerRequest(any(), any(), any());
      verify(videoServerClient).sendConnectionVideoServerRequest(any(), any());
      verify(videoServerSessionRepository).remove(videoServerSession);
    }

    @Test
    void stop_onARestartedVideoServerThatNoLongerHasTheMeeting_stillForgetsIt() {
      createVideoServerMeeting(meeting1Id);
      VideoServerResponse noSuchSession = VideoServerResponse.create().status("error");
      when(videoServerClient.sendAudioBridgeRequest(any(), any(), any()))
          .thenReturn(AudioBridgeResponse.create().status("error"));
      when(videoServerClient.sendVideoRoomRequest(any(), any(), any()))
          .thenReturn(VideoRoomResponse.create().status("error"));
      when(videoServerClient.sendHandleVideoServerRequest(any(), any(), any()))
          .thenReturn(noSuchSession);
      when(videoServerClient.sendConnectionVideoServerRequest(any(), any()))
          .thenReturn(noSuchSession);

      videoServerService.stopMeeting(meeting1Id.toString());

      verify(videoServerMeetingRepository).getById(meeting1Id.toString());
      verify(videoServerClient).sendAudioBridgeRequest(any(), any(), any());
      verify(videoServerClient).sendVideoRoomRequest(any(), any(), any());
      verify(videoServerClient, times(2)).sendHandleVideoServerRequest(any(), any(), any());
      verify(videoServerClient).sendConnectionVideoServerRequest(any(), any());
      verify(videoServerMeetingRepository).deleteById(meeting1Id.toString());
    }
  }

  @Nested
  @DisplayName("Health check tests")
  class HealthCheckTests {

    private final VideoServerService plainVideoServerService =
        new VideoServerServiceImpl(
            videoServerConfig,
            videoServerClient,
            videoServerMeetingRepository,
            videoServerSessionRepository,
            videoServerMonitor,
            clock);

    @Test
    @DisplayName("Send is alive request to video server")
    void isAlive_testOK() {
      VideoServerResponse sessionResponse =
          VideoServerResponse.create().status("server_info").transactionId("transaction-id");
      when(videoServerClient.sendGetInfoRequest()).thenReturn(sessionResponse);

      assertTrue(plainVideoServerService.isAlive());

      verify(videoServerClient, times(1)).sendGetInfoRequest();
    }

    @Test
    @DisplayName("Send is alive request to video server and it returns error")
    void isAlive_testErrorResponse() {
      VideoServerResponse sessionResponse =
          VideoServerResponse.create().status("error").transactionId("transaction-id");
      when(videoServerClient.sendGetInfoRequest()).thenReturn(sessionResponse);

      assertFalse(plainVideoServerService.isAlive());

      verify(videoServerClient, times(1)).sendGetInfoRequest();
    }

    @Test
    @DisplayName("Send is alive request to video server and it throws exception")
    void isAlive_testExceptionError() {
      when(videoServerClient.sendGetInfoRequest()).thenThrow(RuntimeException.class);

      assertFalse(plainVideoServerService.isAlive());

      verify(videoServerClient, times(1)).sendGetInfoRequest();
    }
  }

  @Nested
  @DisplayName("Configure subscribed stream tests")
  class ConfigureSubscribedStreamTests {

    @Test
    @DisplayName("Configure subscriber substream/temporal for a video feed")
    void configureSubscribedStream_testOk() {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));

      VideoRoomResponse configureResponse =
          VideoRoomResponse.create()
              .status("ack")
              .connectionId(user1SessionId.toString())
              .transactionId("transaction-id");
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(configureResponse);

      videoServerService.configureSubscribedStream(
          user1Id.toString(), meeting1Id.toString(), "0", 1, 2);

      ArgumentCaptor<VideoServerMessageRequest> requestCaptor =
          ArgumentCaptor.forClass(VideoServerMessageRequest.class);
      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              requestCaptor.capture());

      VideoServerMessageRequest captured = requestCaptor.getValue();
      VideoRoomConfigureRequest pluginReq =
          (VideoRoomConfigureRequest) captured.getVideoServerPluginRequest();
      assertEquals("configure", pluginReq.getRequest());
      assertEquals(1, pluginReq.getStreams().size());
      assertEquals("0", pluginReq.getStreams().get(0).getMid());
      assertEquals(1, pluginReq.getStreams().get(0).getSubstream());
      assertEquals(2, pluginReq.getStreams().get(0).getTemporal());
    }

    @Test
    @DisplayName("Throws VideoServerException when configure response is null")
    void configureSubscribedStream_nullResponse_throwsException() {
      stubConfigureSubscribedStreamSession(null);
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.configureSubscribedStream(
                  user1Id.toString(), meeting1Id.toString(), "0", 1, null));
      verifyConfigureSubscribedStreamInteractions();
    }

    @Test
    @DisplayName("Throws VideoServerException when configure response status is not ACK")
    void configureSubscribedStream_nonAckResponse_throwsException() {
      stubConfigureSubscribedStreamSession(VideoRoomResponse.create().status("error"));
      assertThrows(
          VideoServerException.class,
          () ->
              videoServerService.configureSubscribedStream(
                  user1Id.toString(), meeting1Id.toString(), "0", 1, null));
      verifyConfigureSubscribedStreamInteractions();
    }

    private void stubConfigureSubscribedStreamSession(VideoRoomResponse response) {
      VideoServerMeeting videoServerMeeting = createVideoServerMeeting(meeting1Id);
      VideoServerSession videoServerSession =
          VideoServerSession.create()
              .userId(user1Id.toString())
              .queueId(queue1Id.toString())
              .videoServerMeeting(videoServerMeeting)
              .connectionId(user1SessionId.toString())
              .videoInHandleId(user1VideoInHandleId.toString());
      videoServerMeeting.videoServerSessions(List.of(videoServerSession));
      when(videoServerClient.sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class)))
          .thenReturn(response);
    }

    private void verifyConfigureSubscribedStreamInteractions() {
      verify(videoServerMeetingRepository, times(1)).getById(meeting1Id.toString());
      verify(videoServerClient, times(1))
          .sendVideoRoomRequest(
              eq(user1SessionId.toString()),
              eq(user1VideoInHandleId.toString()),
              any(VideoServerMessageRequest.class));
    }
  }
}
