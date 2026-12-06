// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import java.util.Objects;

/**
 * Policy controlling which Java classes and members a Pyjinn {@link Script} may access via
 * reflection.
 *
 * <p>Implementations must be thread-safe if shared across multiple {@link Script} instances, and
 * should behave deterministically for a given {@link AccessRequest} because {@link Script} caches
 * resolved reflection lookups in {@link SymbolCache}.
 */
@FunctionalInterface
public interface JavaAccessPolicy {

  /** Category of Java reflective operation being checked. */
  enum AccessKind {
    /** Resolving a class via {@code JavaClass("...")} or nested class lookup ({@code Outer.Inner}). */
    CLASS,
    /** Invoking a Java constructor via {@code JavaClass("...")(...)}. */
    CONSTRUCTOR,
    /** Invoking a static or instance Java method. */
    METHOD,
    /** Reading a static or instance Java field. */
    FIELD,
    /** Creating a dynamic proxy for a Java interface (explicitly or via lambda promotion). */
    PROXY
  }

  /**
   * Details of a reflective access attempt, using pretty (unobfuscated) names.
   *
   * @param kind the reflection operation being attempted.
   * @param prettyClassName unobfuscated binary class name (e.g. {@code "java.lang.System"}, {@code
   *     "com.app.Outer$Inner"}).
   * @param memberName unobfuscated method/field name, {@code "<init>"} for {@link
   *     AccessKind#CONSTRUCTOR}, or {@code null} for {@link AccessKind#CLASS} and {@link
   *     AccessKind#PROXY}.
   * @param runtimeClass the resolved Java {@link Class}, or {@code null} when checking {@link
   *     AccessKind#CLASS} prior to invoking the {@link ClassLoader}.
   */
  record AccessRequest(
      AccessKind kind, String prettyClassName, String memberName, Class<?> runtimeClass) {
    public AccessRequest {
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(prettyClassName, "prettyClassName");
    }
  }

  /** Returns {@code true} if the reflective access described by {@code request} is permitted. */
  boolean isAllowed(AccessRequest request);

  /**
   * Returns the default action when a script triggers a {@link JavaAccessDeniedException} under
   * this policy (used by {@link Script} unless an explicit {@link JavaAccessDeniedHandler} is
   * configured on {@link Script.Builder}).
   */
  default JavaAccessDeniedHandler.Action onAccessDenied(JavaAccessDeniedException exception) {
    return JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT;
  }

  /**
   * Returns a policy that allows a request only if both this policy and {@code other} allow it.
   *
   * <p>For {@link #onAccessDenied}, returns {@link JavaAccessDeniedHandler.Action#THROW_OUT_OF_SCRIPT}
   * if either policy specifies it.
   */
  default JavaAccessPolicy and(JavaAccessPolicy other) {
    Objects.requireNonNull(other, "other");
    JavaAccessPolicy self = this;
    return new JavaAccessPolicy() {
      @Override
      public boolean isAllowed(AccessRequest request) {
        return self.isAllowed(request) && other.isAllowed(request);
      }

      @Override
      public JavaAccessDeniedHandler.Action onAccessDenied(JavaAccessDeniedException exception) {
        var action = self.onAccessDenied(exception);
        return action == JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT
            ? action
            : other.onAccessDenied(exception);
      }
    };
  }

  /**
   * Returns a policy that allows a request if either this policy or {@code other} allows it.
   *
   * <p>For {@link #onAccessDenied}, returns {@link JavaAccessDeniedHandler.Action#THROW_OUT_OF_SCRIPT}
   * if either policy specifies it.
   */
  default JavaAccessPolicy or(JavaAccessPolicy other) {
    Objects.requireNonNull(other, "other");
    JavaAccessPolicy self = this;
    return new JavaAccessPolicy() {
      @Override
      public boolean isAllowed(AccessRequest request) {
        return self.isAllowed(request) || other.isAllowed(request);
      }

      @Override
      public JavaAccessDeniedHandler.Action onAccessDenied(JavaAccessDeniedException exception) {
        var action = self.onAccessDenied(exception);
        return action == JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT
            ? action
            : other.onAccessDenied(exception);
      }
    };
  }

  /** Permits all JVM-accessible Java reflection (default for {@link Script}). */
  static JavaAccessPolicy allowAll() {
    return request -> true;
  }

  /** Denies all Java reflection (pure Pyjinn execution). */
  static JavaAccessPolicy denyAll() {
    return request -> false;
  }
}
