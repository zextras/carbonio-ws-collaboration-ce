// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.messaging.impl.graphql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zextras.carbonio.chats.core.annotations.UnitTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@UnitTest
class GraphQlResponseTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  private GraphQlResponse parse(String json) throws JsonProcessingException {
    return objectMapper.readValue(json, GraphQlResponse.class);
  }

  @Test
  @DisplayName("errorCodes returns an empty list when the response has no errors")
  void errorCodes_noErrors_returnsEmptyList() throws JsonProcessingException {
    assertTrue(parse("{\"data\":{}}").errorCodes().isEmpty());
  }

  @Test
  @DisplayName("errorCodes returns the extensions code of each error")
  void errorCodes_withCodes_returnsCodes() throws JsonProcessingException {
    GraphQlResponse response =
        parse(
            "{\"errors\":[{\"message\":\"a\",\"extensions\":{\"code\":\"room_not_found\"}},"
                + "{\"message\":\"b\",\"extensions\":{\"code\":\"not_room_member\"}}]}");

    assertEquals(List.of("room_not_found", "not_room_member"), response.errorCodes());
  }

  @Test
  @DisplayName("errorCodes returns an empty string for an error without a code")
  void errorCodes_missingCode_returnsEmptyString() throws JsonProcessingException {
    GraphQlResponse response =
        parse(
            "{\"errors\":[{\"message\":\"a\"},"
                + "{\"message\":\"b\",\"extensions\":{\"code\":\"not_room_member\"}}]}");

    assertEquals(List.of("", "not_room_member"), response.errorCodes());
  }
}
