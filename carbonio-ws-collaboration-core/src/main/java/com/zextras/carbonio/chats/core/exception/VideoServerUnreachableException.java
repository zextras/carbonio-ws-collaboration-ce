// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.exception;

import java.io.Serial;

public class VideoServerUnreachableException extends VideoServerException {

  @Serial private static final long serialVersionUID = 4630284017331542910L;

  public VideoServerUnreachableException(String debugInfo) {
    super(debugInfo);
  }

  public VideoServerUnreachableException(String debugInfo, Throwable cause) {
    super(debugInfo, cause);
  }
}
