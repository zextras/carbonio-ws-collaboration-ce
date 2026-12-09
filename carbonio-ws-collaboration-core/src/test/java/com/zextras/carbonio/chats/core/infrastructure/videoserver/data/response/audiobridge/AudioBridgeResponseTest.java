// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.data.response.audiobridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class AudioBridgeResponseTest {

  @Test
  void readsThePluginErrorCodeOfARoomThatAlreadyExists() throws JsonProcessingException {
    AudioBridgeResponse response =
        new ObjectMapper()
            .readValue(
                """
                {"janus":"success","plugindata":{"plugin":"janus.plugin.audiobridge",
                "data":{"audiobridge":"event","error_code":486,"error":"Room audio_x already exists"}}}
                """,
                AudioBridgeResponse.class);

    assertEquals("486", response.getPluginErrorCode());
  }
}
