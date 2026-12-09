// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.videoroom;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class VideoRoomResponseTest {

  @Test
  void readsThePluginErrorCodeOfARoomThatAlreadyExists() throws JsonProcessingException {
    VideoRoomResponse response =
        new ObjectMapper()
            .readValue(
                """
                {"janus":"success","plugindata":{"plugin":"janus.plugin.videoroom",
                "data":{"videoroom":"event","error_code":427,"error":"Room video_x already exists"}}}
                """,
                VideoRoomResponse.class);

    assertEquals("427", response.getPluginErrorCode());
  }
}
