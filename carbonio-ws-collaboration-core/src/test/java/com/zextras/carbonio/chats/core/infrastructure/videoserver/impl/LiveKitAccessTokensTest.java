// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.exception.VideoServerException;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerConfig;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@UnitTest
class LiveKitAccessTokensTest {

  private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
  private static final String SECRET = "fixture-secret-not-a-real-one";
  private static final String MEETING = "3a7f5a0e-1a2b-4c3d-8e9f-001122334455";
  private static final String USER = "9b2e1f30-0000-4000-8000-000000000001";

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final VideoServerConfig config = mock(VideoServerConfig.class);
  private LiveKitAccessTokens tokens;

  @BeforeEach
  void setUp() {
    when(config.getApiKey()).thenReturn(Optional.of("fixture-key"));
    when(config.getApiSecret()).thenReturn(Optional.of(SECRET));
    tokens = new LiveKitAccessTokens(config, objectMapper, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private JsonNode part(String token, int index) throws Exception {
    return objectMapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[index]));
  }

  @Test
  void participantToken_isAnHs256JwtSignedWithTheSecret() throws Exception {
    String token = tokens.participantToken(USER, MEETING);

    String[] parts = token.split("\\.");
    assertEquals(3, parts.length);
    assertEquals(objectMapper.readTree("{\"alg\":\"HS256\",\"typ\":\"JWT\"}"), part(token, 0));
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    assertArrayEquals(
        mac.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8)),
        Base64.getUrlDecoder().decode(parts[2]));
  }

  @Test
  void participantToken_identifiesTheUser_inTheMeetingRoom_forFiveMinutes() throws Exception {
    JsonNode claims = part(tokens.participantToken(USER, MEETING), 1);

    assertEquals("fixture-key", claims.get("iss").asText());
    assertEquals(USER, claims.get("sub").asText());
    assertEquals(NOW.getEpochSecond(), claims.get("nbf").asLong());
    assertEquals(NOW.getEpochSecond() + 300, claims.get("exp").asLong());
    assertEquals(
        objectMapper.readTree(
            "{\"room\":\""
                + MEETING
                + "\",\"roomJoin\":true,\"canSubscribe\":true,\"canPublish\":true,"
                + "\"canPublishSources\":[\"camera\",\"microphone\",\"screen_share\"],"
                + "\"canPublishData\":false,\"canUpdateOwnMetadata\":false}"),
        claims.get("video"));
  }

  @Test
  void participantToken_grantsNoAdminRight() throws Exception {
    JsonNode video = part(tokens.participantToken(USER, MEETING), 1).get("video");

    assertFalse(video.has("roomAdmin"));
    assertFalse(video.has("roomCreate"));
    assertFalse(video.has("roomList"));
    assertFalse(video.has("recorder"));
    assertFalse(video.has("hidden"));
  }

  @Test
  void roomAdminToken_isLimitedToTheRoom_forOneMinute() throws Exception {
    JsonNode claims =
        part(tokens.roomAdminToken(new LiveKitApiKey("fixture-key", SECRET), MEETING), 1);

    assertFalse(claims.has("sub"));
    assertEquals(NOW.getEpochSecond() + 60, claims.get("exp").asLong());
    assertEquals(
        objectMapper.readTree("{\"room\":\"" + MEETING + "\",\"roomAdmin\":true}"),
        claims.get("video"));
  }

  @Test
  void roomCreateToken_grantsRoomCreateOnly() throws Exception {
    JsonNode claims = part(tokens.roomCreateToken(new LiveKitApiKey("fixture-key", SECRET)), 1);

    assertEquals(objectMapper.readTree("{\"roomCreate\":true}"), claims.get("video"));
  }

  @Test
  void missingKey_failsAsAVideoServerError() {
    when(config.getApiKey()).thenReturn(Optional.empty());

    assertThrows(VideoServerException.class, () -> tokens.participantToken(USER, MEETING));
  }

  @Test
  void missingSecret_failsAsAVideoServerError() {
    when(config.getApiSecret()).thenReturn(Optional.empty());

    assertThrows(VideoServerException.class, () -> tokens.apiKey());
  }

  @Test
  void apiKey_neverPrintsTheSecret() {
    assertFalse(tokens.apiKey().toString().contains(SECRET));
  }
}
