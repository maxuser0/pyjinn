// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

/**
 * Immutable, thread-safe, last-match-wins rule-based {@link JavaAccessPolicy}.
 *
 * <p>Rules are evaluated in order; the last matching rule determines whether an {@link
 * AccessRequest} is allowed or denied. If no rule matches, access is denied by default (start with
 * {@code allow all} or {@code allow **} to allow by default).
 *
 * <p>Text configuration format:
 *
 * <pre>{@code
 * # Comments start with '#' (full-line or trailing). Blank lines are ignored.
 * let_script_catch_denials false          # or 'true' (default)
 *
 * allow all                               # alias for 'allow **' (or 'deny all' for 'deny **')
 * deny  java.lang.reflect.**
 * deny  java.lang.System
 * allow java.lang.System::currentTimeMillis
 * allow java.util.*                       # direct classes in java.util only
 * deny  java.io.File::new                 # constructor ('new' or '<init>')
 * allow re:^com\.app\.model\..*::get.*    # optional regex rule
 * }</pre>
 *
 * <p>Member-level rule semantics:
 *
 * <ul>
 *   <li>Class-level rules (no {@code ::}) match all {@link AccessKind}s for matching classes.
 *   <li>Member-level {@code allow} rules ({@code allow Class::member}) match that member and also
 *       allow {@link AccessKind#CLASS} for the class so scripts can reference it via {@code
 *       JavaClass("...")} to reach the allowed member.
 *   <li>Member-level {@code deny} rules ({@code deny Class::member}) match only that member and do
 *       not deny {@link AccessKind#CLASS}.
 * </ul>
 */
public final class JavaAccessRules implements JavaAccessPolicy {

  private static final String MEMBER_SEPARATOR = "::";
  private static final String REGEX_PREFIX = "re:";
  private static final String CTOR_MEMBER_NAME = "<init>";

  public enum Effect {
    ALLOW,
    DENY
  }

  /** A single parsed rule (for inspection, logging, and diagnostics). */
  public record Rule(Effect effect, String pattern, boolean isRegex) {
    public Rule {
      Objects.requireNonNull(effect, "effect");
      Objects.requireNonNull(pattern, "pattern");
    }
  }

  /** Thrown when a text ruleset contains invalid syntax or a disallowed directive/regex. */
  public static class RuleParseException extends IllegalArgumentException {
    private final int lineNumber;

    public RuleParseException(int lineNumber, String message) {
      super(formatError(lineNumber, message));
      this.lineNumber = lineNumber;
    }

    public RuleParseException(int lineNumber, String message, Throwable cause) {
      super(formatError(lineNumber, message), cause);
      this.lineNumber = lineNumber;
    }

    /** 1-based line number where the error occurred, or {@code -1} if not from line parsing. */
    public int lineNumber() {
      return lineNumber;
    }

    private static String formatError(int lineNumber, String message) {
      return lineNumber > 0 ? "Line %d: %s".formatted(lineNumber, message) : message;
    }
  }

  private record CompiledRule(Rule rule, Pattern classPattern, Pattern memberPattern) {
    boolean matches(AccessRequest request) {
      if (!classPattern.matcher(request.prettyClassName()).matches()) {
        return false;
      }
      if (memberPattern == null) {
        return true;
      }
      return switch (request.kind()) {
        case CLASS -> rule.effect() == Effect.ALLOW;
        case PROXY -> false;
        case METHOD, FIELD, CONSTRUCTOR ->
            request.memberName() != null && memberPattern.matcher(request.memberName()).matches();
      };
    }
  }

  private final JavaAccessDeniedHandler.Action onDeniedAction;
  private final List<CompiledRule> compiledRules;
  private final List<Rule> rules;

  private JavaAccessRules(
      JavaAccessDeniedHandler.Action onDeniedAction, List<CompiledRule> compiledRules) {
    this.onDeniedAction = Objects.requireNonNull(onDeniedAction, "onDeniedAction");
    this.compiledRules = List.copyOf(compiledRules);
    this.rules = this.compiledRules.stream().map(CompiledRule::rule).toList();
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Parses rules from text (unmatched requests are denied unless a rule such as {@code allow all} matches). */
  public static JavaAccessRules parse(String text) {
    Objects.requireNonNull(text, "text");
    return builder().parse(text).build();
  }

  /** Parses rules from a {@link Reader} (unmatched requests are denied unless a rule matches). */
  public static JavaAccessRules parse(Reader reader) throws IOException {
    Objects.requireNonNull(reader, "reader");
    return builder().parse(reader).build();
  }

  /** Parses rules from a stream of lines (unmatched requests are denied unless a rule matches). */
  public static JavaAccessRules parse(Stream<String> lines) {
    Objects.requireNonNull(lines, "lines");
    return builder().parse(lines).build();
  }

  /** Returns the configured action when a reflection call is denied by this ruleset. */
  public JavaAccessDeniedHandler.Action onDeniedAction() {
    return onDeniedAction;
  }

  public List<Rule> rules() {
    return rules;
  }

  /**
   * Returns the last rule that matched {@code request}, or empty if no rule matched (in which case
   * access is denied by default).
   */
  public Optional<Rule> matchingRule(AccessRequest request) {
    Objects.requireNonNull(request, "request");
    for (int i = compiledRules.size() - 1; i >= 0; --i) {
      var compiled = compiledRules.get(i);
      if (compiled.matches(request)) {
        return Optional.of(compiled.rule());
      }
    }
    return Optional.empty();
  }

  @Override
  public boolean isAllowed(AccessRequest request) {
    Objects.requireNonNull(request, "request");
    for (int i = compiledRules.size() - 1; i >= 0; --i) {
      var compiled = compiledRules.get(i);
      if (compiled.matches(request)) {
        return compiled.rule().effect() == Effect.ALLOW;
      }
    }
    return false;
  }

  @Override
  public JavaAccessDeniedHandler.Action onAccessDenied(JavaAccessDeniedException exception) {
    return onDeniedAction;
  }

  public static final class Builder {
    private JavaAccessDeniedHandler.Action onDeniedAction =
        JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT;
    private boolean allowRegexInConfig = true;
    private boolean allowLetScriptCatchDenialsDirectiveInConfig = true;
    private final List<CompiledRule> compiledRules = new ArrayList<>();

    private Builder() {}

    /** Sets the action taken when a reflection call is denied (defaults to {@link JavaAccessDeniedHandler.Action#THROW_INTO_SCRIPT}). */
    public Builder onDeniedAction(JavaAccessDeniedHandler.Action action) {
      this.onDeniedAction = Objects.requireNonNull(action, "action");
      return this;
    }

    public Builder onDeniedThrowIntoScript() {
      return onDeniedAction(JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT);
    }

    public Builder onDeniedThrowOutOfScript() {
      return onDeniedAction(JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT);
    }

    /** Appends a universal allow rule (equivalent to {@code allow("**")} / {@code allow all}). */
    public Builder allowAll() {
      return allow("**");
    }

    /** Appends a universal deny rule (equivalent to {@code deny("**")} / {@code deny all}). */
    public Builder denyAll() {
      return deny("**");
    }

    /** Adds a glob allow rule (e.g. {@code "java.util.**"}, {@code "all"}, or {@code "java.lang.System::nanoTime"}). */
    public Builder allow(String globPattern) {
      compiledRules.add(compileGlobRule(Effect.ALLOW, globPattern, -1));
      return this;
    }

    /** Adds a glob deny rule (e.g. {@code "java.lang.reflect.**"}, {@code "all"}, or {@code "java.io.File::new"}). */
    public Builder deny(String globPattern) {
      compiledRules.add(compileGlobRule(Effect.DENY, globPattern, -1));
      return this;
    }

    /** Adds a regex allow rule (anchored; optional {@code ::} splits class and member regexes). */
    public Builder allowRegex(String regexPattern) {
      compiledRules.add(compileRegexRule(Effect.ALLOW, regexPattern, -1));
      return this;
    }

    /** Adds a regex deny rule (anchored; optional {@code ::} splits class and member regexes). */
    public Builder denyRegex(String regexPattern) {
      compiledRules.add(compileRegexRule(Effect.DENY, regexPattern, -1));
      return this;
    }

    /**
     * Adds a rule using the same pattern syntax as {@link #parse(String)}, including optional
     * {@code re:} prefix for regex rules.
     */
    public Builder rule(Effect effect, String pattern) {
      Objects.requireNonNull(effect, "effect");
      Objects.requireNonNull(pattern, "pattern");
      if (pattern.startsWith(REGEX_PREFIX)) {
        compiledRules.add(compileRegexRule(effect, pattern.substring(REGEX_PREFIX.length()), -1));
      } else {
        compiledRules.add(compileGlobRule(effect, pattern, -1));
      }
      return this;
    }

    /** Controls whether {@code parse(...)} accepts {@code re:} regex rules (defaults to {@code true}). */
    public Builder allowRegexInConfig(boolean allow) {
      this.allowRegexInConfig = allow;
      return this;
    }

    /**
     * Controls whether {@code parse(...)} accepts {@code let_script_catch_denials true|false}
     * directives (defaults to {@code true}).
     */
    public Builder allowLetScriptCatchDenialsDirectiveInConfig(boolean allow) {
      this.allowLetScriptCatchDenialsDirectiveInConfig = allow;
      return this;
    }

    /** Appends rules parsed from text (may be called repeatedly to layer configs). */
    public Builder parse(String text) {
      Objects.requireNonNull(text, "text");
      return parse(text.lines());
    }

    /** Appends rules parsed from a {@link Reader}. */
    public Builder parse(Reader reader) throws IOException {
      Objects.requireNonNull(reader, "reader");
      var buffered = reader instanceof BufferedReader br ? br : new BufferedReader(reader);
      int lineNumber = 0;
      String line;
      while ((line = buffered.readLine()) != null) {
        parseLine(line, ++lineNumber);
      }
      return this;
    }

    /** Appends rules parsed from a stream of lines. */
    public Builder parse(Stream<String> lines) {
      Objects.requireNonNull(lines, "lines");
      int[] lineNumber = {0};
      lines.forEach(line -> parseLine(line, ++lineNumber[0]));
      return this;
    }

    /**
     * Appends all rules from an existing {@link JavaAccessRules} instance (does not change {@code
     * onDeniedAction}).
     */
    public Builder addAll(JavaAccessRules other) {
      Objects.requireNonNull(other, "other");
      compiledRules.addAll(other.compiledRules);
      return this;
    }

    public JavaAccessRules build() {
      return new JavaAccessRules(onDeniedAction, compiledRules);
    }

    private void parseLine(String rawLine, int lineNumber) {
      if (rawLine == null) {
        return;
      }
      int commentStart = rawLine.indexOf('#');
      String line = (commentStart >= 0 ? rawLine.substring(0, commentStart) : rawLine).trim();
      if (line.isEmpty()) {
        return;
      }

      int sep = indexOfWhitespace(line);
      if (sep < 0) {
        throw new RuleParseException(
            lineNumber, "Expected '<directive> <argument>' but got: " + line);
      }
      String directive = line.substring(0, sep).toLowerCase(Locale.ROOT);
      String argument = line.substring(sep).trim();
      if (argument.isEmpty()) {
        throw new RuleParseException(lineNumber, "Missing argument for directive: " + directive);
      }
      if (indexOfWhitespace(argument) >= 0) {
        throw new RuleParseException(
            lineNumber, "Unexpected whitespace in argument: " + argument);
      }

      switch (directive) {
        case "let_script_catch_denials" -> {
          if (!allowLetScriptCatchDenialsDirectiveInConfig) {
            throw new RuleParseException(
                lineNumber, "'let_script_catch_denials' directive is not permitted");
          }
          switch (argument.toLowerCase(Locale.ROOT)) {
            case "true" -> onDeniedAction = JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT;
            case "false" -> onDeniedAction = JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT;
            default ->
                throw new RuleParseException(
                    lineNumber,
                    "Expected 'let_script_catch_denials true' or 'let_script_catch_denials false'"
                        + " but got: let_script_catch_denials "
                        + argument);
          }
        }
        case "allow" -> addConfigRule(Effect.ALLOW, argument, lineNumber);
        case "deny" -> addConfigRule(Effect.DENY, argument, lineNumber);
        default -> throw new RuleParseException(lineNumber, "Unknown directive: " + directive);
      }
    }

    private void addConfigRule(Effect effect, String pattern, int lineNumber) {
      if (pattern.startsWith(REGEX_PREFIX)) {
        if (!allowRegexInConfig) {
          throw new RuleParseException(lineNumber, "Regex rules are not permitted: " + pattern);
        }
        compiledRules.add(
            compileRegexRule(effect, pattern.substring(REGEX_PREFIX.length()), lineNumber));
      } else {
        compiledRules.add(compileGlobRule(effect, pattern, lineNumber));
      }
    }
  }

  private static int indexOfWhitespace(String s) {
    for (int i = 0; i < s.length(); ++i) {
      if (Character.isWhitespace(s.charAt(i))) {
        return i;
      }
    }
    return -1;
  }

  private static CompiledRule compileGlobRule(Effect effect, String globPattern, int lineNumber) {
    Objects.requireNonNull(globPattern, "globPattern");
    String trimmed = globPattern.trim();
    if (trimmed.isEmpty()) {
      throw new RuleParseException(lineNumber, "Pattern must not be empty");
    }
    if (indexOfWhitespace(trimmed) >= 0) {
      throw new RuleParseException(
          lineNumber, "Glob pattern must not contain whitespace: " + trimmed);
    }
    if (trimmed.equals("all")) {
      trimmed = "**";
    }

    int memberSep = trimmed.indexOf(MEMBER_SEPARATOR);
    if (memberSep < 0) {
      Pattern classPattern = compileGlobToPattern(trimmed, /* isClassPattern= */ true);
      return new CompiledRule(new Rule(effect, trimmed, false), classPattern, null);
    }

    if (trimmed.indexOf(MEMBER_SEPARATOR, memberSep + MEMBER_SEPARATOR.length()) >= 0) {
      throw new RuleParseException(
          lineNumber, "Pattern contains multiple '::' separators: " + trimmed);
    }
    String classGlob = trimmed.substring(0, memberSep);
    String memberGlob = trimmed.substring(memberSep + MEMBER_SEPARATOR.length());
    if (classGlob.isEmpty() || memberGlob.isEmpty()) {
      throw new RuleParseException(
          lineNumber, "Both class and member patterns must be non-empty: " + trimmed);
    }
    String normalizedMemberGlob = memberGlob.equals("new") ? CTOR_MEMBER_NAME : memberGlob;
    Pattern classPattern = compileGlobToPattern(classGlob, /* isClassPattern= */ true);
    Pattern memberPattern =
        compileGlobToPattern(normalizedMemberGlob, /* isClassPattern= */ false);
    return new CompiledRule(new Rule(effect, trimmed, false), classPattern, memberPattern);
  }

  private static CompiledRule compileRegexRule(Effect effect, String regexPattern, int lineNumber) {
    Objects.requireNonNull(regexPattern, "regexPattern");
    if (regexPattern.isEmpty()) {
      throw new RuleParseException(lineNumber, "Regex pattern must not be empty");
    }

    int memberSep = regexPattern.indexOf(MEMBER_SEPARATOR);
    try {
      if (memberSep < 0) {
        Pattern classPattern = Pattern.compile(regexPattern);
        return new CompiledRule(new Rule(effect, regexPattern, true), classPattern, null);
      }
      String classRegex = regexPattern.substring(0, memberSep);
      String memberRegex = regexPattern.substring(memberSep + MEMBER_SEPARATOR.length());
      if (classRegex.isEmpty() || memberRegex.isEmpty()) {
        throw new RuleParseException(
            lineNumber, "Both class and member regexes must be non-empty: " + regexPattern);
      }
      Pattern classPattern = Pattern.compile(classRegex);
      Pattern memberPattern = Pattern.compile(memberRegex);
      return new CompiledRule(new Rule(effect, regexPattern, true), classPattern, memberPattern);
    } catch (PatternSyntaxException e) {
      throw new RuleParseException(lineNumber, "Invalid regex pattern: " + regexPattern, e);
    }
  }

  private static Pattern compileGlobToPattern(String glob, boolean isClassPattern) {
    var regex = new StringBuilder(glob.length() * 2);
    for (int i = 0; i < glob.length(); ++i) {
      char c = glob.charAt(i);
      if (c == '*') {
        if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
          regex.append(".*");
          ++i;
        } else {
          regex.append(isClassPattern ? "[^.]*" : ".*");
        }
      } else if (c == '?') {
        regex.append(isClassPattern ? "[^.]" : ".");
      } else {
        if ("\\.[]{}()+-^$|".indexOf(c) >= 0) {
          regex.append('\\');
        }
        regex.append(c);
      }
    }
    return Pattern.compile(regex.toString());
  }
}
