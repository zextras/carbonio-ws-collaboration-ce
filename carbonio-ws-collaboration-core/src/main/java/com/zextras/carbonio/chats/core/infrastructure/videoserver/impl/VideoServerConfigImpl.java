// SPDX-FileCopyrightText: 2024 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.impl;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.zextras.carbonio.chats.core.config.AppConfig;
import com.zextras.carbonio.chats.core.config.ConfigName;
import com.zextras.carbonio.chats.core.infrastructure.videoserver.VideoServerConfig;
import java.util.Optional;

// read on every call: the videoserver setup may write the key pair after this service started
@Singleton
public class VideoServerConfigImpl implements VideoServerConfig {

  private final AppConfig appConfig;

  @Inject
  public VideoServerConfigImpl(AppConfig appConfig) {
    this.appConfig = appConfig;
  }

  @Override
  public Optional<String> getApiKey() {
    return read(ConfigName.VIDEO_SERVER_API_KEY);
  }

  @Override
  public Optional<String> getApiSecret() {
    return read(ConfigName.VIDEO_SERVER_API_SECRET);
  }

  private Optional<String> read(ConfigName name) {
    return appConfig.get(String.class, name).map(String::trim).filter(value -> !value.isEmpty());
  }
}
