// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver.impl;

public record LiveKitApiKey(String key, String secret) {

  @Override
  public String toString() {
    return "LiveKitApiKey[key=" + key + "]";
  }
}
