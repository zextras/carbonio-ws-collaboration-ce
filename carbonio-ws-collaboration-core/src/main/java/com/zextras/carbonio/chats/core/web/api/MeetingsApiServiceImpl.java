// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.web.api;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.api.MeetingsApiService;
import com.zextras.carbonio.chats.core.cache.CacheVideoServerSession;
import com.zextras.carbonio.chats.core.data.type.CarbonioAttribute;
import com.zextras.carbonio.chats.core.data.type.UserType;
import com.zextras.carbonio.chats.core.exception.BadRequestException;
import com.zextras.carbonio.chats.core.exception.ForbiddenException;
import com.zextras.carbonio.chats.core.exception.UnauthorizedException;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.MessageBrokerVideoserverHealthMonitor;
import com.zextras.carbonio.chats.core.service.MeetingService;
import com.zextras.carbonio.chats.core.service.ParticipantService;
import com.zextras.carbonio.chats.core.web.api.mapper.MeetingMapper;
import com.zextras.carbonio.chats.core.web.security.UserPrincipal;
import com.zextras.carbonio.chats.model.AudioStreamSettingsDto;
import com.zextras.carbonio.chats.model.HandStatusDto;
import com.zextras.carbonio.chats.model.JoinMeetingResultDto;
import com.zextras.carbonio.chats.model.JoinSettingsDto;
import com.zextras.carbonio.chats.model.JoinStatusDto;
import com.zextras.carbonio.chats.model.KickParticipantDto;
import com.zextras.carbonio.chats.model.MediaQualityRequestDto;
import com.zextras.carbonio.chats.model.MediaStreamSettingsDto;
import com.zextras.carbonio.chats.model.NewMeetingDataDto;
import com.zextras.carbonio.chats.model.SessionDescriptionProtocolDto;
import com.zextras.carbonio.chats.model.SubscriptionUpdatesDto;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.SecurityContext;
import java.util.Optional;
import java.util.UUID;

@Singleton
public class MeetingsApiServiceImpl implements MeetingsApiService {

  private final MeetingService meetingService;
  protected final MeetingMapper meetingMapper;
  protected final ParticipantService participantService;
  protected final CacheVideoServerSession cacheVideoServerSession;
  protected final MessageBrokerVideoserverHealthMonitor messageBrokerVideoserverHealthMonitor;

  @Inject
  public MeetingsApiServiceImpl(
      MeetingService meetingService,
      MeetingMapper meetingMapper,
      ParticipantService participantService,
      CacheVideoServerSession cacheVideoServerSession,
      MessageBrokerVideoserverHealthMonitor messageBrokerVideoserverHealthMonitor) {
    this.meetingService = meetingService;
    this.meetingMapper = meetingMapper;
    this.participantService = participantService;
    this.cacheVideoServerSession = cacheVideoServerSession;
    this.messageBrokerVideoserverHealthMonitor = messageBrokerVideoserverHealthMonitor;
  }

  protected static UserPrincipal getCurrentUser(SecurityContext securityContext) {
    return Optional.ofNullable((UserPrincipal) securityContext.getUserPrincipal())
        .orElseThrow(UnauthorizedException::new);
  }

  /**
   * Gets meetings list for authenticated user.
   *
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response
   *         {@link Response) with status 200 and the meetings list
   *         {@link com.zextras.carbonio.chats.model.MeetingDto} of
   *         authenticated user in the body
   */
  @Override
  public Response listMeeting(SecurityContext securityContext) {
    return Response.ok()
        .entity(
            meetingMapper.ent2dto(
                meetingService.getMeetings(
                    Optional.ofNullable((UserPrincipal) securityContext.getUserPrincipal())
                        .orElseThrow(UnauthorizedException::new))))
        .build();
  }

  /**
   * Gets the requested meeting.
   *
   * @param meetingId       meeting identifier {@link UUID}}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response
   *         {@link Response) with status 200 and the requested meeting
   *         {@link com.zextras.carbonio.chats.model.MeetingDto} in
   *         the body
   */
  @Override
  public Response getMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    return Response.ok()
        .entity(meetingMapper.ent2dto(meetingService.getMeetingById(meetingId, currentUser)))
        .build();
  }

  /**
   * @param newMeetingDataDto data form creating a new meeting
   * @param securityContext   security context created by the authentication
   *                          filter {@link SecurityContext}
   * @return a response
   *         {@link Response) with status 200 and the requested meeting
   *         {@link com.zextras.carbonio.chats.model.MeetingDto} in
   *         the body
   */
  @Override
  public Response createMeeting(
      NewMeetingDataDto newMeetingDataDto, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (newMeetingDataDto.getRoomId() == null) {
      return Response.status(Status.BAD_REQUEST).build();
    } else {
      return Response.ok(
              meetingMapper.ent2dto(
                  meetingService.createMeeting(
                      currentUser,
                      newMeetingDataDto.getName(),
                      newMeetingDataDto.getMeetingType(),
                      newMeetingDataDto.getRoomId(),
                      newMeetingDataDto.getExpiration())))
          .build();
    }
  }

  /**
   * Deletes the requested meeting.
   *
   * @param meetingId       meeting identifier {@link UUID}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response deleteMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    meetingService.deleteMeetingById(meetingId, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Allows the authenticated user to join a meeting.
   *
   * @param meetingId       meeting identifier {@link UUID}
   * @param joinSettingsDto user requested access settings for meeting
   *                        {@link com.zextras.carbonio.chats.model.JoinSettingsDto}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response joinMeeting(
      UUID meetingId, JoinSettingsDto joinSettingsDto, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (!currentUser.hasEnabled(CarbonioAttribute.WSC_VIDEO_CALL_ENABLED)) {
      throw new ForbiddenException("Video call is not enabled for user");
    }
    messageBrokerVideoserverHealthMonitor.checkStatus();
    cacheVideoServerSession.remove(currentUser.getUUID(), meetingId.toString());
    participantService.insertMeetingParticipant(meetingId, joinSettingsDto, currentUser);
    return Response.status(Status.OK)
        .entity(new JoinMeetingResultDto().status(JoinStatusDto.ACCEPTED))
        .build();
  }

  /**
   * Removes the authenticated user from the meeting.
   *
   * @param meetingId       meeting identifier {@link UUID}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response leaveMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.removeMeetingParticipant(meetingId, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Kicks the specified user out of the meeting. Only a moderator can kick a participant.
   *
   * @param meetingId meeting identifier {@link UUID}
   * @param kickParticipantDto the participant to kick {@link KickParticipantDto}
   * @param securityContext security context created by the authentication filter {@link
   *     SecurityContext}
   * @return a response {@link Response} with status 204
   */
  @Override
  public Response kickMeetingParticipant(
      UUID meetingId, KickParticipantDto kickParticipantDto, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (UserType.GUEST.equals(currentUser.getUserType())) {
      throw new ForbiddenException();
    }
    participantService.kickMeetingParticipant(
        meetingId, kickParticipantDto.getUserToModerate(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Starts the meeting on the videoserver
   *
   * @param meetingId       meeting identifier {@link UUID}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response
   *         {@link Response) with status 200 and the updated meeting
   *         {@link com.zextras.carbonio.chats.model.MeetingDto} in
   *         the body
   */
  @Override
  public Response startMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (UserType.GUEST.equals(currentUser.getUserType())) {
      throw new ForbiddenException();
    }
    if (!currentUser.hasEnabled(CarbonioAttribute.WSC_VIDEO_CALL_ENABLED)) {
      throw new ForbiddenException("Video call is not enabled for user");
    }
    messageBrokerVideoserverHealthMonitor.checkStatus();
    return Response.status(Status.OK)
        .entity(meetingMapper.ent2dto(meetingService.startMeeting(currentUser, meetingId)))
        .build();
  }

  /**
   * Stops the meeting on the videoserver
   *
   * @param meetingId       meeting identifier {@link UUID}
   * @param securityContext security context created by the authentication filter
   *                        {@link SecurityContext}
   * @return a response
   *         {@link Response) with status 200 and the updated meeting
   *         {@link com.zextras.carbonio.chats.model.MeetingDto} in
   *         the body
   */
  @Override
  public Response stopMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    meetingService.getMeetingById(meetingId, currentUser);
    return Response.status(Status.OK)
        .entity(meetingMapper.ent2dto(meetingService.stopMeeting(currentUser, meetingId)))
        .build();
  }

  /**
   * Updates the media stream status in the meeting for the current session and
   * starts WebRTC negotiation with
   * VideoServer for the PeerConnection setup related to screen stream when it has
   * to be enabled.
   *
   * @param meetingId              meeting identifier {@link UUID} *
   * @param mediaStreamSettingsDto user settings request to update the media
   *                               stream status
   * @param securityContext        security context created by the authentication
   *                               filter {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response updateMediaStream(
      UUID meetingId,
      MediaStreamSettingsDto mediaStreamSettingsDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (mediaStreamSettingsDto.isEnabled() && mediaStreamSettingsDto.getSdp() == null) {
      throw new BadRequestException(
          String.format(
              "User '%s' cannot enable the media stream without sending an rtc offer",
              currentUser.getId()));
    }
    messageBrokerVideoserverHealthMonitor.checkStatus();
    participantService.updateMediaStream(meetingId, mediaStreamSettingsDto, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Updates the audio stream status in the meeting for the current session
   *
   * @param meetingId              meeting identifier {@link UUID}
   * @param audioStreamSettingsDto user settings request to update the audio
   *                               stream status
   * @param securityContext        security context created by the authentication
   *                               filter {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response updateAudioStream(
      UUID meetingId,
      AudioStreamSettingsDto audioStreamSettingsDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    messageBrokerVideoserverHealthMonitor.checkStatus();
    participantService.updateAudioStream(meetingId, audioStreamSettingsDto, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Update subscriptions of the current session to the desired media streams
   *
   * @param meetingId              meeting identifier {@link UUID}
   * @param subscriptionUpdatesDto contains all media streams which user wants to
   *                               update subscriptions for
   * @param securityContext        security context created by the authentication
   *                               filter {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response updateSubscriptionsMediaStream(
      UUID meetingId,
      SubscriptionUpdatesDto subscriptionUpdatesDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    if (subscriptionUpdatesDto.getSubscribe().isEmpty()
        && subscriptionUpdatesDto.getUnsubscribe().isEmpty()) {
      throw new BadRequestException("Subscription list and Unsubscription list must not be empty");
    }
    participantService.updateSubscriptionsMediaStream(
        meetingId, subscriptionUpdatesDto, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response updateSubscribedMediaQuality(
      UUID meetingId,
      MediaQualityRequestDto mediaQualityRequestDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.updateSubscribedMediaQuality(meetingId, mediaQualityRequestDto, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Completes WebRTC negotiation with VideoServer for the PeerConnection setup
   * related to media stream.
   *
   * @param meetingId                     meeting identifier {@link UUID}
   * @param sessionDescriptionProtocolDto the answer rtc session description
   * @param securityContext               security context created by the
   *                                      authentication filter
   *                                      {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response answerRtcMediaStream(
      UUID meetingId,
      SessionDescriptionProtocolDto sessionDescriptionProtocolDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.answerRtcMediaStream(
        meetingId, sessionDescriptionProtocolDto.getSdp(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  /**
   * Starts WebRTC negotiation with VideoServer for the PeerConnection setup
   * related to audio stream.
   *
   * @param meetingId                     meeting identifier {@link UUID}
   * @param sessionDescriptionProtocolDto the offer rtc session description
   * @param securityContext               security context created by the
   *                                      authentication filter
   *                                      {@link SecurityContext}
   * @return a response {@link Response) with status 204
   */
  @Override
  public Response offerRtcAudioStream(
      UUID meetingId,
      SessionDescriptionProtocolDto sessionDescriptionProtocolDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.offerRtcAudioStream(
        meetingId, sessionDescriptionProtocolDto.getSdp(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response iceRestartAudio(
      UUID meetingId,
      SessionDescriptionProtocolDto sessionDescriptionProtocolDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.iceRestartAudio(
        meetingId, sessionDescriptionProtocolDto.getSdp(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response iceRestartVideo(
      UUID meetingId,
      SessionDescriptionProtocolDto sessionDescriptionProtocolDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.iceRestartVideo(
        meetingId, sessionDescriptionProtocolDto.getSdp(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response iceRestartScreen(
      UUID meetingId,
      SessionDescriptionProtocolDto sessionDescriptionProtocolDto,
      SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    participantService.iceRestartScreen(
        meetingId, sessionDescriptionProtocolDto.getSdp(), currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response updateHandStatus(
      UUID meetingId, HandStatusDto handStatusDto, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    messageBrokerVideoserverHealthMonitor.checkStatus();
    participantService.updateHandStatus(meetingId, handStatusDto, currentUser);
    return Response.status(Status.NO_CONTENT).build();
  }

  @Override
  public Response declineMeeting(UUID meetingId, SecurityContext securityContext) {
    UserPrincipal currentUser = getCurrentUser(securityContext);
    meetingService.declineMeeting(meetingId, currentUser);
    return Response.noContent().build();
  }
}
