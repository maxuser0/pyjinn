// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

/**
 * Handler invoked by the Pyjinn virtual machine when a script triggers a {@link
 * JavaAccessDeniedException}.
 *
 * <p>Allows the embedding application to inspect, log, or audit access denials and decide whether
 * each denial is thrown into the script (catchable by script {@code try}/{@code except}) or thrown
 * out of the script directly to the Java caller.
 */
@FunctionalInterface
public interface JavaAccessDeniedHandler {

  /** Action to take when a script triggers a {@link JavaAccessDeniedException}. */
  enum Action {
    /** Throw the exception into the script VM so script {@code try}/{@code except} can catch it. */
    THROW_INTO_SCRIPT,
    /**
     * Bypass script {@code try}/{@code except}/{@code finally} handlers and throw the exception out
     * of the script directly to the Java caller.
     */
    THROW_OUT_OF_SCRIPT
  }

  /**
   * Called once when a {@link JavaAccessDeniedException} is raised during script execution (with
   * the Pyjinn script stack trace already attached).
   */
  Action onAccessDenied(JavaAccessDeniedException exception);

  /** Always throws access denials into the script VM (catchable by {@code try}/{@code except}). */
  static JavaAccessDeniedHandler throwIntoScript() {
    return exception -> Action.THROW_INTO_SCRIPT;
  }

  /** Always bypasses script exception handlers and throws access denials out of the script. */
  static JavaAccessDeniedHandler throwOutOfScript() {
    return exception -> Action.THROW_OUT_OF_SCRIPT;
  }
}
