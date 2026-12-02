// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.exception;

import java.io.Serial;
import java.util.List;

public class MessageDispatcherGraphQlException extends MessageDispatcherException {

  @Serial private static final long serialVersionUID = 7316482905173648201L;

  private final List<String> errorCodes;

  public MessageDispatcherGraphQlException(String debugInfo, List<String> errorCodes) {
    super(debugInfo);
    this.errorCodes = List.copyOf(errorCodes);
  }

  public List<String> getErrorCodes() {
    return errorCodes;
  }
}
