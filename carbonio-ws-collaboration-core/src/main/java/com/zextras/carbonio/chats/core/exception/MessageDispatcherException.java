// SPDX-FileCopyrightText: 2023 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.exception;

import com.zextras.carbonio.chats.core.infrastructure.DependencyType;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;

public class MessageDispatcherException extends DependencyException implements Serializable {

  @Serial private static final long serialVersionUID = 2549718943520474692L;

  private static final DependencyType type = DependencyType.XMPP_SERVER;

  private final List<String> graphQlErrorCodes;

  public MessageDispatcherException() {
    super(type);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(Throwable cause) {
    super(type, cause);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(String debugInfo) {
    super(type, debugInfo);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(String debugInfo, Throwable cause) {
    super(type, debugInfo, cause);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(String error, String debugInfo) {
    super(type, error, debugInfo);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(String error, String debugInfo, Throwable cause) {
    super(type, error, debugInfo, cause);
    this.graphQlErrorCodes = List.of();
  }

  protected MessageDispatcherException(
      String error,
      String debugInfo,
      Throwable cause,
      boolean enableSuppression,
      boolean writableStackTrace) {
    super(type, error, debugInfo, cause, enableSuppression, writableStackTrace);
    this.graphQlErrorCodes = List.of();
  }

  public MessageDispatcherException(String debugInfo, List<String> graphQlErrorCodes) {
    super(type, debugInfo);
    this.graphQlErrorCodes = List.copyOf(graphQlErrorCodes);
  }

  public List<String> getGraphQlErrorCodes() {
    return graphQlErrorCodes;
  }
}
