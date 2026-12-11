// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import java.util.Optional;
import org.junit.jupiter.api.Test;

@UnitTest
class VideoServerConfigImplTest {

  private final AppConfig appConfig = mock(AppConfig.class);
  private final VideoServerConfigImpl config = new VideoServerConfigImpl(appConfig);

  @Test
  void keyPair_isReadOnEveryCall_soAPairWrittenAfterBootIsSeen() {
    when(appConfig.get(String.class, ConfigName.VIDEO_SERVER_API_KEY))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of("fixture-key"));

    assertTrue(config.getApiKey().isEmpty());
    assertEquals(Optional.of("fixture-key"), config.getApiKey());
  }

  @Test
  void blankValues_areMissing_andValuesAreTrimmed() {
    when(appConfig.get(String.class, ConfigName.VIDEO_SERVER_API_KEY))
        .thenReturn(Optional.of("  "));
    when(appConfig.get(String.class, ConfigName.VIDEO_SERVER_API_SECRET))
        .thenReturn(Optional.of(" fixture-secret\n"));

    assertTrue(config.getApiKey().isEmpty());
    assertEquals(Optional.of("fixture-secret"), config.getApiSecret());
  }
}
