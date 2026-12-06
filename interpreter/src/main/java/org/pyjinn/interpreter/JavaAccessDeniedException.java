// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import java.util.Objects;

/**
 * Thrown when a Pyjinn script attempts a Java reflective operation disallowed by the script's
 * {@link JavaAccessPolicy}.
 */
public class JavaAccessDeniedException extends SecurityException {
  private final JavaAccessPolicy.AccessRequest request;
  private JavaAccessDeniedHandler.Action handledAction;

  public JavaAccessDeniedException(JavaAccessPolicy.AccessRequest request) {
    this(request, null);
  }

  public JavaAccessDeniedException(JavaAccessPolicy.AccessRequest request, String detail) {
    super(formatMessage(Objects.requireNonNull(request, "request"), detail));
    this.request = request;
  }

  /** Returns the reflective access request that was denied. */
  public JavaAccessPolicy.AccessRequest request() {
    return request;
  }

  JavaAccessDeniedHandler.Action handledAction() {
    return handledAction;
  }

  void setHandledAction(JavaAccessDeniedHandler.Action action) {
    this.handledAction = action;
  }

  private static String formatMessage(JavaAccessPolicy.AccessRequest request, String detail) {
    String target =
        request.memberName() != null
            ? request.prettyClassName() + "::" + request.memberName()
            : request.prettyClassName();
    String base = "Java reflection access denied (%s): %s".formatted(request.kind(), target);
    return detail != null ? base + " (" + detail + ")" : base;
  }
}
