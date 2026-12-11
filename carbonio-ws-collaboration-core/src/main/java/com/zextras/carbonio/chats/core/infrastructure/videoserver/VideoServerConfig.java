// SPDX-FileCopyrightText: 2024 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.infrastructure.videoserver;

import java.util.Optional;

public interface VideoServerConfig {

  Optional<String> getApiKey();

  Optional<String> getApiSecret();
}
