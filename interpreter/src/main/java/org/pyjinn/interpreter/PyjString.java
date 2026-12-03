// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static java.util.stream.Collectors.joining;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Stand-in dispatcher for Python {@code str} methods invoked on {@link String} objects in Pyjinn.
 */
public final class PyjString {

  public static Optional<MethodInvoker> translateStringMethod(
      boolean isStaticMethod, String methodName, Class<?>[] paramTypes) {
    if (isStaticMethod) {
      if (methodName.equals("maketrans")) {
        return Optional.of(maketrans(paramTypes));
      }
      return Optional.empty();
    }
    switch (methodName) {
      case "startswith":
        return Optional.of(startswith(paramTypes));

      case "endswith":
        return Optional.of(endswith(paramTypes));

      case "upper":
        return Optional.of(upper(paramTypes));

      case "lower":
        return Optional.of(lower(paramTypes));

      case "capitalize":
        return Optional.of(capitalize(paramTypes));

      case "title":
        return Optional.of(title(paramTypes));

      case "swapcase":
        return Optional.of(swapcase(paramTypes));

      case "expandtabs":
        return Optional.of(expandtabs(paramTypes));

      case "join":
        return Optional.of(join(paramTypes));

      case "split":
        return Optional.of(split(paramTypes));

      case "rsplit":
        return Optional.of(rsplit(paramTypes));

      case "splitlines":
        return Optional.of(splitlines(paramTypes));

      case "partition":
        return Optional.of(partition(paramTypes, /* fromRight= */ false));

      case "rpartition":
        return Optional.of(partition(paramTypes, /* fromRight= */ true));

      case "strip":
        return Optional.of(strip(paramTypes, /* stripLeft= */ true, /* stripRight= */ true));

      case "lstrip":
        return Optional.of(strip(paramTypes, /* stripLeft= */ true, /* stripRight= */ false));

      case "rstrip":
        return Optional.of(strip(paramTypes, /* stripLeft= */ false, /* stripRight= */ true));

      case "removeprefix":
        return Optional.of(removeAffix(paramTypes, /* isPrefix= */ true));

      case "removesuffix":
        return Optional.of(removeAffix(paramTypes, /* isPrefix= */ false));

      case "find":
        return Optional.of(find(paramTypes, /* fromRight= */ false, /* throwOnNotFound= */ false));

      case "rfind":
        return Optional.of(find(paramTypes, /* fromRight= */ true, /* throwOnNotFound= */ false));

      case "index":
        return Optional.of(find(paramTypes, /* fromRight= */ false, /* throwOnNotFound= */ true));

      case "rindex":
        return Optional.of(find(paramTypes, /* fromRight= */ true, /* throwOnNotFound= */ true));

      case "count":
        return Optional.of(count(paramTypes));

      case "replace":
        return Optional.of(replace(paramTypes));

      case "ljust":
        return Optional.of(justify(paramTypes, JustifyMode.LEFT));

      case "rjust":
        return Optional.of(justify(paramTypes, JustifyMode.RIGHT));

      case "center":
        return Optional.of(justify(paramTypes, JustifyMode.CENTER));

      case "zfill":
        return Optional.of(zfill(paramTypes));

      case "isdigit":
        return Optional.of(charPredicate(paramTypes, "isdigit", PyjString::isDigitImpl));

      case "isalpha":
        return Optional.of(charPredicate(paramTypes, "isalpha", PyjString::isAlphaImpl));

      case "isalnum":
        return Optional.of(charPredicate(paramTypes, "isalnum", PyjString::isAlnumImpl));

      case "isspace":
        return Optional.of(charPredicate(paramTypes, "isspace", PyjString::isSpaceImpl));

      case "islower":
        return Optional.of(charPredicate(paramTypes, "islower", PyjString::isLowerImpl));

      case "isupper":
        return Optional.of(charPredicate(paramTypes, "isupper", PyjString::isUpperImpl));

      case "isascii":
        return Optional.of(charPredicate(paramTypes, "isascii", PyjString::isAsciiImpl));

      case "isdecimal":
        return Optional.of(charPredicate(paramTypes, "isdecimal", PyjString::isDecimalImpl));

      case "isnumeric":
        return Optional.of(charPredicate(paramTypes, "isnumeric", PyjString::isNumericImpl));

      case "istitle":
        return Optional.of(charPredicate(paramTypes, "istitle", PyjString::isTitleImpl));

      case "isprintable":
        return Optional.of(charPredicate(paramTypes, "isprintable", PyjString::isPrintableImpl));

      case "maketrans":
        return Optional.of(maketrans(paramTypes));

      case "translate":
        return Optional.of(translate(paramTypes));

      case "format":
        return Optional.of(format(paramTypes));

      case "format_map":
        return Optional.of(formatMap(paramTypes));
    }
    return Optional.empty();
  }

  private enum JustifyMode {
    LEFT("ljust"),
    RIGHT("rjust"),
    CENTER("center");

    final String methodName;

    JustifyMode(String methodName) {
      this.methodName = methodName;
    }
  }

  private static boolean isStringType(Class<?> clazz) {
    return clazz == String.class || clazz == JavaString.class;
  }

  private static String unwrapString(Object obj) {
    return (String) Script.TypeChecker.unwrapJavaString(obj);
  }

  private static boolean hasValidSliceSearchParams(Class<?>[] paramTypes) {
    return paramTypes.length >= 1
        && paramTypes.length <= 3
        && isStringType(paramTypes[0])
        && (paramTypes.length < 2 || paramTypes[1] == null || paramTypes[1] == Integer.class)
        && (paramTypes.length < 3 || paramTypes[2] == null || paramTypes[2] == Integer.class);
  }

  /**
   * Resolves Python slice start index against {@code len}, clamping negative values to 0 but
   * preserving values {@code > len} so callers can distinguish out-of-range starts for empty
   * needles.
   */
  private static int resolveStartIndex(Integer start, int len) {
    if (start == null) {
      return 0;
    }
    return start < 0 ? Math.max(0, len + start) : start;
  }

  private static int resolveEndIndex(Integer end, int len) {
    if (end == null) {
      return len;
    }
    return end < 0 ? Math.max(0, len + end) : Math.min(len, end);
  }

  private static MethodInvoker startswith(Class<?>[] paramTypes) {
    if (hasValidSliceSearchParams(paramTypes)) {
      return (env, object, params) -> {
        String str = (String) object;
        String prefix = unwrapString(params[0]);
        int len = str.length();
        int start = resolveStartIndex(params.length >= 2 ? (Integer) params[1] : null, len);
        int end = resolveEndIndex(params.length >= 3 ? (Integer) params[2] : null, len);
        if (start > len || start > end) {
          return false;
        }
        if (end - start < prefix.length()) {
          return false;
        }
        return str.startsWith(prefix, start);
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.startswith(prefix:str, start:int=None, end:int=None) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker endswith(Class<?>[] paramTypes) {
    if (hasValidSliceSearchParams(paramTypes)) {
      return (env, object, params) -> {
        String str = (String) object;
        String suffix = unwrapString(params[0]);
        int len = str.length();
        int start = resolveStartIndex(params.length >= 2 ? (Integer) params[1] : null, len);
        int end = resolveEndIndex(params.length >= 3 ? (Integer) params[2] : null, len);
        if (start > len || start > end) {
          return false;
        }
        int suffixLen = suffix.length();
        if (end - start < suffixLen) {
          return false;
        }
        return str.startsWith(suffix, end - suffixLen);
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.endswith(suffix:str, start:int=None, end:int=None) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker upper(Class<?>[] paramTypes) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> ((String) object).toUpperCase();
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.upper() but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker lower(Class<?>[] paramTypes) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> ((String) object).toLowerCase();
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.lower() but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker capitalize(Class<?>[] paramTypes) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> {
        String str = (String) object;
        if (str.isEmpty()) {
          return str;
        }
        int firstLen = Character.charCount(str.codePointAt(0));
        return str.substring(0, firstLen).toUpperCase(Locale.ROOT)
            + str.substring(firstLen).toLowerCase(Locale.ROOT);
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.capitalize() but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker title(Class<?>[] paramTypes) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> {
        String str = (String) object;
        var out = new StringBuilder(str.length());
        boolean previousIsCased = false;
        for (int i = 0; i < str.length(); ) {
          int cp = str.codePointAt(i);
          if (isCased(cp)) {
            out.appendCodePoint(
                previousIsCased ? Character.toLowerCase(cp) : Character.toTitleCase(cp));
            previousIsCased = true;
          } else {
            out.appendCodePoint(cp);
            previousIsCased = false;
          }
          i += Character.charCount(cp);
        }
        return out.toString();
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.title() but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker swapcase(Class<?>[] paramTypes) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> {
        String str = (String) object;
        var out = new StringBuilder(str.length());
        for (int i = 0; i < str.length(); ) {
          int cp = str.codePointAt(i);
          if (Character.isUpperCase(cp) || Character.isTitleCase(cp)) {
            out.appendCodePoint(Character.toLowerCase(cp));
          } else if (Character.isLowerCase(cp)) {
            out.appendCodePoint(Character.toUpperCase(cp));
          } else {
            out.appendCodePoint(cp);
          }
          i += Character.charCount(cp);
        }
        return out.toString();
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.swapcase() but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker expandtabs(Class<?>[] paramTypes) {
    boolean valid =
        paramTypes.length == 0
            || (paramTypes.length == 1
                && (paramTypes[0] == Integer.class || paramTypes[0] == Script.KeywordArgs.class));
    if (valid) {
      return (env, object, params) -> {
        String str = (String) object;
        int tabsize = 8;
        if (params.length == 1) {
          if (params[0] instanceof Script.KeywordArgs kwargs) {
            for (String key : kwargs.keySet()) {
              if (!key.equals("tabsize")) {
                throw new IllegalArgumentException(
                    "'%s' is an invalid keyword argument for str.expandtabs()".formatted(key));
              }
            }
            Object value = kwargs.get("tabsize");
            if (value instanceof Integer i) {
              tabsize = i;
            } else if (value != null) {
              throw new IllegalArgumentException(
                  "Expected tabsize:int in str.expandtabs() but got %s"
                      .formatted(value.getClass().getName()));
            }
          } else {
            tabsize = (Integer) params[0];
          }
        }

        var out = new StringBuilder(str.length());
        int col = 0;
        for (int i = 0; i < str.length(); ) {
          int cp = str.codePointAt(i);
          i += Character.charCount(cp);
          if (cp == '\t') {
            if (tabsize > 0) {
              int spaces = tabsize - (col % tabsize);
              out.append(" ".repeat(spaces));
              col += spaces;
            }
          } else {
            out.appendCodePoint(cp);
            if (cp == '\n' || cp == '\r') {
              col = 0;
            } else {
              col++;
            }
          }
        }
        return out.toString();
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.expandtabs(tabsize:int=8) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker join(Class<?>[] paramTypes) {
    if (paramTypes.length == 1
        && paramTypes[0] != null
        && Iterable.class.isAssignableFrom(paramTypes[0])) {
      return (env, object, params) -> {
        String delimiter = (String) object;
        Iterable<?> sequence = (Iterable<?>) params[0];
        var out = new StringBuilder();
        int i = 0;
        for (var element : sequence) {
          if (i > 0) {
            out.append(delimiter);
          }
          if (Script.TypeChecker.unwrapJavaString(element) instanceof String str) {
            out.append(str);
          } else {
            throw new IllegalArgumentException(
                "sequence item %d: expected str instance, %s found"
                    .formatted(i, element == null ? "NoneType" : element.getClass().getName()));
          }
          ++i;
        }
        return out.toString();
      };
    }

    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.join(iterable) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker split(Class<?>[] paramTypes) {
    if (paramTypes.length <= 2
        && (paramTypes.length < 1 || paramTypes[0] == null || isStringType(paramTypes[0]))
        && (paramTypes.length < 2 || paramTypes[1] == null || paramTypes[1] == Integer.class)) {
      return (env, object, params) -> {
        String str = (String) object;
        String sep = params.length > 0 ? unwrapString(params[0]) : null;
        int maxsplit = (params.length > 1 && params[1] != null) ? (Integer) params[1] : -1;
        if (sep != null && sep.isEmpty()) {
          throw new IllegalArgumentException("empty separator in str.split()");
        }

        List<Object> parts = new ArrayList<>();
        if (sep == null) {
          int len = str.length();
          int start = skipLeadingWhitespace(str, 0);
          if (start == len) {
            return new Script.PyjList(parts);
          }
          int splits = 0;
          while (start < len && (maxsplit < 0 || splits < maxsplit)) {
            int i = start;
            while (i < len) {
              int cp = str.codePointAt(i);
              if (isPythonWhitespace(cp)) {
                break;
              }
              i += Character.charCount(cp);
            }
            parts.add(str.substring(start, i));
            if (i == len) {
              start = len;
              break;
            }
            splits++;
            start = skipLeadingWhitespace(str, i);
          }
          if (start < len) {
            parts.add(str.substring(start));
          }
        } else {
          int sepLen = sep.length();
          int start = 0;
          int splits = 0;
          while (maxsplit < 0 || splits < maxsplit) {
            int idx = str.indexOf(sep, start);
            if (idx == -1) {
              break;
            }
            parts.add(str.substring(start, idx));
            start = idx + sepLen;
            splits++;
          }
          parts.add(str.substring(start));
        }

        return new Script.PyjList(parts);
      };
    }

    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.split(sep:str=None, maxsplit:int=-1) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker rsplit(Class<?>[] paramTypes) {
    if (paramTypes.length <= 2
        && (paramTypes.length < 1 || paramTypes[0] == null || isStringType(paramTypes[0]))
        && (paramTypes.length < 2 || paramTypes[1] == null || paramTypes[1] == Integer.class)) {
      return (env, object, params) -> {
        String str = (String) object;
        String sep = params.length > 0 ? unwrapString(params[0]) : null;
        int maxsplit = (params.length > 1 && params[1] != null) ? (Integer) params[1] : -1;
        if (sep != null && sep.isEmpty()) {
          throw new IllegalArgumentException("empty separator in str.rsplit()");
        }

        List<Object> parts = new ArrayList<>();
        if (sep == null) {
          int end = skipTrailingWhitespace(str, str.length());
          if (end == 0) {
            return new Script.PyjList(parts);
          }
          int splits = 0;
          while (end > 0 && (maxsplit < 0 || splits < maxsplit)) {
            int i = end;
            while (i > 0) {
              int cp = str.codePointBefore(i);
              if (isPythonWhitespace(cp)) {
                break;
              }
              i -= Character.charCount(cp);
            }
            parts.add(str.substring(i, end));
            if (i == 0) {
              end = 0;
              break;
            }
            splits++;
            end = skipTrailingWhitespace(str, i);
          }
          if (end > 0) {
            parts.add(str.substring(0, end));
          }
        } else {
          int sepLen = sep.length();
          int end = str.length();
          int splits = 0;
          while (maxsplit < 0 || splits < maxsplit) {
            if (end < sepLen) {
              break;
            }
            int idx = str.lastIndexOf(sep, end - sepLen);
            if (idx == -1) {
              break;
            }
            parts.add(str.substring(idx + sepLen, end));
            end = idx;
            splits++;
          }
          parts.add(str.substring(0, end));
        }

        Collections.reverse(parts);
        return new Script.PyjList(parts);
      };
    }

    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.rsplit(sep:str=None, maxsplit:int=-1) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static int skipLeadingWhitespace(String str, int start) {
    int len = str.length();
    int i = start;
    while (i < len) {
      int cp = str.codePointAt(i);
      if (!isPythonWhitespace(cp)) {
        break;
      }
      i += Character.charCount(cp);
    }
    return i;
  }

  private static int skipTrailingWhitespace(String str, int end) {
    int i = end;
    while (i > 0) {
      int cp = str.codePointBefore(i);
      if (!isPythonWhitespace(cp)) {
        break;
      }
      i -= Character.charCount(cp);
    }
    return i;
  }

  private static MethodInvoker splitlines(Class<?>[] paramTypes) {
    boolean validPositional =
        paramTypes.length == 0
            || (paramTypes.length == 1
                && (paramTypes[0] == Boolean.class
                    || paramTypes[0] == Integer.class
                    || paramTypes[0] == Script.KeywordArgs.class));
    if (validPositional) {
      return (env, object, params) -> {
        String str = (String) object;
        boolean keepends = false;
        if (params.length == 1) {
          if (params[0] instanceof Script.KeywordArgs kwargs) {
            for (String key : kwargs.keySet()) {
              if (!key.equals("keepends")) {
                throw new IllegalArgumentException(
                    "'%s' is an invalid keyword argument for str.splitlines()".formatted(key));
              }
            }
            Object value = kwargs.get("keepends");
            if (value instanceof Boolean b) {
              keepends = b;
            } else if (value instanceof Integer i) {
              keepends = i != 0;
            } else if (value != null) {
              throw new IllegalArgumentException(
                  "Expected keepends:bool in str.splitlines() but got %s"
                      .formatted(value.getClass().getName()));
            }
          } else if (params[0] instanceof Boolean b) {
            keepends = b;
          } else {
            keepends = ((Integer) params[0]) != 0;
          }
        }

        List<Object> lines = new ArrayList<>();
        int len = str.length();
        int i = 0;
        while (i < len) {
          int lineStart = i;
          while (i < len && !isLineBreak(str.charAt(i))) {
            i++;
          }
          int lineEnd = i;
          if (i < len) {
            if (str.charAt(i) == '\r' && i + 1 < len && str.charAt(i + 1) == '\n') {
              i += 2;
            } else {
              i += 1;
            }
          }
          lines.add(str.substring(lineStart, keepends ? i : lineEnd));
        }
        return new Script.PyjList(lines);
      };
    }

    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.splitlines(keepends:bool=False) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static boolean isLineBreak(char c) {
    return c == '\n'
        || c == '\r'
        || c == '\u000B' // vertical tab \v
        || c == '\u000C' // form feed \f
        || c == '\u001C' // file separator
        || c == '\u001D' // group separator
        || c == '\u001E' // record separator
        || c == '\u0085' // next line (NEL)
        || c == '\u2028' // line separator
        || c == '\u2029'; // paragraph separator
  }

  private static MethodInvoker partition(Class<?>[] paramTypes, boolean fromRight) {
    String methodName = fromRight ? "rpartition" : "partition";
    if (paramTypes.length == 1 && isStringType(paramTypes[0])) {
      return (env, object, params) -> {
        String str = (String) object;
        String sep = unwrapString(params[0]);
        if (sep.isEmpty()) {
          throw new IllegalArgumentException("empty separator in str.%s()".formatted(methodName));
        }
        int idx = fromRight ? str.lastIndexOf(sep) : str.indexOf(sep);
        if (idx == -1) {
          return fromRight
              ? new Script.PyjTuple(new Object[] {"", "", str})
              : new Script.PyjTuple(new Object[] {str, "", ""});
        }
        return new Script.PyjTuple(
            new Object[] {str.substring(0, idx), sep, str.substring(idx + sep.length())});
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.%s(sep:str) but got (%s)".formatted(methodName, formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker strip(Class<?>[] paramTypes, boolean stripLeft, boolean stripRight) {
    if (paramTypes.length <= 1
        && (paramTypes.length < 1 || paramTypes[0] == null || isStringType(paramTypes[0]))) {
      return (env, object, params) -> {
        String str = (String) object;
        String chars = params.length > 0 ? unwrapString(params[0]) : null;
        if (chars == null) {
          if (stripLeft && stripRight) {
            return str.strip();
          } else if (stripLeft) {
            return str.stripLeading();
          } else {
            return str.stripTrailing();
          }
        }

        if (chars.isEmpty()) {
          return str;
        }

        Set<Character> charSet = new HashSet<>();
        for (char c : chars.toCharArray()) {
          charSet.add(c);
        }

        int start = 0;
        int end = str.length();
        if (stripLeft) {
          while (start < end && charSet.contains(str.charAt(start))) {
            start++;
          }
        }
        if (stripRight) {
          while (end > start && charSet.contains(str.charAt(end - 1))) {
            end--;
          }
        }
        return str.substring(start, end);
      };
    }

    return (env, object, params) -> {
      final String methodName;
      if (stripLeft && stripRight) {
        methodName = "strip";
      } else if (stripLeft) {
        methodName = "lstrip";
      } else {
        methodName = "rstrip";
      }
      throw new IllegalArgumentException(
          "Expected str.%s(chars:str=None) but got (%s)"
              .formatted(methodName, formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker removeAffix(Class<?>[] paramTypes, boolean isPrefix) {
    String methodName = isPrefix ? "removeprefix" : "removesuffix";
    String argName = isPrefix ? "prefix" : "suffix";
    if (paramTypes.length == 1 && isStringType(paramTypes[0])) {
      return (env, object, params) -> {
        String str = (String) object;
        String affix = unwrapString(params[0]);
        if (affix.isEmpty()) {
          return str;
        }
        if (isPrefix) {
          return str.startsWith(affix) ? str.substring(affix.length()) : str;
        } else {
          return str.endsWith(affix) ? str.substring(0, str.length() - affix.length()) : str;
        }
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.%s(%s:str) but got (%s)"
              .formatted(methodName, argName, formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker find(
      Class<?>[] paramTypes, boolean fromRight, boolean throwOnNotFound) {
    String methodName =
        throwOnNotFound ? (fromRight ? "rindex" : "index") : (fromRight ? "rfind" : "find");
    if (hasValidSliceSearchParams(paramTypes)) {
      return (env, object, params) -> {
        String str = (String) object;
        String sub = unwrapString(params[0]);
        int len = str.length();
        int start = resolveStartIndex(params.length >= 2 ? (Integer) params[1] : null, len);
        int end = resolveEndIndex(params.length >= 3 ? (Integer) params[2] : null, len);
        int result = findImpl(str, sub, start, end, fromRight);
        if (result == -1 && throwOnNotFound) {
          throw new NoSuchElementException("substring not found");
        }
        return result;
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.%s(sub:str, start:int=None, end:int=None) but got (%s)"
              .formatted(methodName, formatTypes(paramTypes)));
    };
  }

  private static int findImpl(String str, String sub, int start, int end, boolean fromRight) {
    int len = str.length();
    if (start > len || start > end) {
      return -1;
    }
    if (sub.isEmpty()) {
      return fromRight ? end : start;
    }
    if (end - start < sub.length()) {
      return -1;
    }
    if (fromRight) {
      int idx = str.lastIndexOf(sub, end - sub.length());
      return idx >= start ? idx : -1;
    } else {
      return str.indexOf(sub, start, end);
    }
  }

  private static MethodInvoker count(Class<?>[] paramTypes) {
    if (hasValidSliceSearchParams(paramTypes)) {
      return (env, object, params) -> {
        String str = (String) object;
        String sub = unwrapString(params[0]);
        int len = str.length();
        int start = resolveStartIndex(params.length >= 2 ? (Integer) params[1] : null, len);
        int end = resolveEndIndex(params.length >= 3 ? (Integer) params[2] : null, len);
        if (start > len || start > end) {
          return 0;
        }
        if (sub.isEmpty()) {
          return end - start + 1;
        }
        int subLen = sub.length();
        int count = 0;
        int pos = start;
        while ((pos = str.indexOf(sub, pos, end)) != -1) {
          count++;
          pos += subLen;
        }
        return count;
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.count(sub:str, start:int=None, end:int=None) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker replace(Class<?>[] paramTypes) {
    if (paramTypes.length >= 2
        && paramTypes.length <= 3
        && isStringType(paramTypes[0])
        && isStringType(paramTypes[1])
        && (paramTypes.length < 3 || paramTypes[2] == Integer.class)) {
      return (env, object, params) -> {
        if (params.length == 2 || ((Integer) params[2] < 0)) {
          return ((String) object).replace(unwrapString(params[0]), unwrapString(params[1]));
        } else {
          return String.join(
              unwrapString(params[1]),
              ((String) object)
                  .split(Pattern.quote(unwrapString(params[0])), (Integer) params[2] + 1));
        }
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.replace(old:str, new:str, count:int=-1) but got (%s)"
              .formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker justify(Class<?>[] paramTypes, JustifyMode mode) {
    if (paramTypes.length >= 1
        && paramTypes.length <= 2
        && paramTypes[0] == Integer.class
        && (paramTypes.length < 2 || isStringType(paramTypes[1]))) {
      return (env, object, params) -> {
        String str = (String) object;
        int width = (Integer) params[0];
        String fillchar = params.length == 2 ? unwrapString(params[1]) : " ";
        if (fillchar.codePointCount(0, fillchar.length()) != 1) {
          throw new IllegalArgumentException(
              "The fill character must be exactly one character long");
        }
        int strLen = str.codePointCount(0, str.length());
        int pad = width - strLen;
        if (pad <= 0) {
          return str;
        }
        return switch (mode) {
          case LEFT -> str + fillchar.repeat(pad);
          case RIGHT -> fillchar.repeat(pad) + str;
          case CENTER -> {
            // Matches CPython's padding split: extra char goes on the left when width is odd and
            // pad is odd, and on the right when width is even and pad is odd.
            int left = pad / 2 + (pad & width & 1);
            int right = pad - left;
            yield fillchar.repeat(left) + str + fillchar.repeat(right);
          }
        };
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.%s(width:int, fillchar:str=' ') but got (%s)"
              .formatted(mode.methodName, formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker zfill(Class<?>[] paramTypes) {
    if (paramTypes.length == 1 && paramTypes[0] == Integer.class) {
      return (env, object, params) -> {
        String str = (String) object;
        int width = (Integer) params[0];
        int strLen = str.codePointCount(0, str.length());
        int pad = width - strLen;
        if (pad <= 0) {
          return str;
        }
        if (!str.isEmpty() && (str.charAt(0) == '+' || str.charAt(0) == '-')) {
          return str.charAt(0) + "0".repeat(pad) + str.substring(1);
        }
        return "0".repeat(pad) + str;
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.zfill(width:int) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  @FunctionalInterface
  private interface StringPredicate {
    boolean test(String str);
  }

  private static MethodInvoker charPredicate(
      Class<?>[] paramTypes, String methodName, StringPredicate predicate) {
    if (paramTypes.length == 0) {
      return (env, object, params) -> predicate.test((String) object);
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.%s() but got (%s)".formatted(methodName, formatTypes(paramTypes)));
    };
  }

  private static boolean isDigitImpl(String str) {
    return !str.isEmpty() && str.codePoints().allMatch(Character::isDigit);
  }

  private static boolean isAlphaImpl(String str) {
    return !str.isEmpty() && str.codePoints().allMatch(Character::isLetter);
  }

  private static boolean isAlnumImpl(String str) {
    return !str.isEmpty() && str.codePoints().allMatch(Character::isLetterOrDigit);
  }

  private static boolean isSpaceImpl(String str) {
    return !str.isEmpty() && str.codePoints().allMatch(PyjString::isPythonWhitespace);
  }

  private static boolean isLowerImpl(String str) {
    boolean hasCased = false;
    for (int i = 0; i < str.length(); ) {
      int cp = str.codePointAt(i);
      if (Character.isUpperCase(cp) || Character.isTitleCase(cp)) {
        return false;
      }
      if (Character.isLowerCase(cp)) {
        hasCased = true;
      }
      i += Character.charCount(cp);
    }
    return hasCased;
  }

  private static boolean isUpperImpl(String str) {
    boolean hasCased = false;
    for (int i = 0; i < str.length(); ) {
      int cp = str.codePointAt(i);
      if (Character.isLowerCase(cp) || Character.isTitleCase(cp)) {
        return false;
      }
      if (Character.isUpperCase(cp)) {
        hasCased = true;
      }
      i += Character.charCount(cp);
    }
    return hasCased;
  }

  private static boolean isAsciiImpl(String str) {
    return str.codePoints().allMatch(cp -> cp <= 0x7F);
  }

  private static boolean isDecimalImpl(String str) {
    return !str.isEmpty()
        && str.codePoints().allMatch(cp -> Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER);
  }

  private static boolean isNumericImpl(String str) {
    return !str.isEmpty()
        && str.codePoints()
            .allMatch(
                cp -> {
                  int type = Character.getType(cp);
                  return type == Character.DECIMAL_DIGIT_NUMBER
                      || type == Character.LETTER_NUMBER
                      || type == Character.OTHER_NUMBER;
                });
  }

  private static boolean isTitleImpl(String str) {
    boolean hasCased = false;
    boolean previousIsCased = false;
    for (int i = 0; i < str.length(); ) {
      int cp = str.codePointAt(i);
      if (Character.isUpperCase(cp) || Character.isTitleCase(cp)) {
        if (previousIsCased) {
          return false;
        }
        hasCased = true;
        previousIsCased = true;
      } else if (Character.isLowerCase(cp)) {
        if (!previousIsCased) {
          return false;
        }
        hasCased = true;
        previousIsCased = true;
      } else {
        previousIsCased = false;
      }
      i += Character.charCount(cp);
    }
    return hasCased;
  }

  private static boolean isPrintableImpl(String str) {
    return str.codePoints()
        .allMatch(
            cp -> {
              if (cp == ' ') {
                return true;
              }
              return switch (Character.getType(cp)) {
                case Character.CONTROL,
                    Character.FORMAT,
                    Character.SURROGATE,
                    Character.PRIVATE_USE,
                    Character.UNASSIGNED,
                    Character.SPACE_SEPARATOR,
                    Character.LINE_SEPARATOR,
                    Character.PARAGRAPH_SEPARATOR ->
                    false;
                default -> true;
              };
            });
  }

  private static MethodInvoker maketrans(Class<?>[] paramTypes) {
    if (paramTypes.length == 1
        && paramTypes[0] != null
        && (paramTypes[0] == Script.PyjDict.class || Map.class.isAssignableFrom(paramTypes[0]))) {
      return (env, object, params) -> {
        Map<?, ?> sourceMap =
            params[0] instanceof Script.PyjDict dict
                ? dict.getJavaMap()
                : (Map<?, ?>) params[0];
        Map<Object, Object> result = new HashMap<>();
        for (var entry : sourceMap.entrySet()) {
          Object key = Script.TypeChecker.unwrapJavaString(entry.getKey());
          int codePoint;
          if (key instanceof Integer cp) {
            codePoint = cp;
          } else if (key instanceof String strKey) {
            if (strKey.codePointCount(0, strKey.length()) != 1) {
              throw new IllegalArgumentException(
                  "string keys in translate table must be of length 1");
            }
            codePoint = strKey.codePointAt(0);
          } else {
            throw new IllegalArgumentException(
                "keys in translate table must be strings or integers");
          }
          result.put(codePoint, Script.TypeChecker.unwrapJavaString(entry.getValue()));
        }
        return new Script.PyjDict(result);
      };
    }

    if ((paramTypes.length == 2 || paramTypes.length == 3)
        && isStringType(paramTypes[0])
        && isStringType(paramTypes[1])
        && (paramTypes.length < 3 || isStringType(paramTypes[2]))) {
      return (env, object, params) -> {
        String x = unwrapString(params[0]);
        String y = unwrapString(params[1]);
        int[] xPoints = x.codePoints().toArray();
        int[] yPoints = y.codePoints().toArray();
        if (xPoints.length != yPoints.length) {
          throw new IllegalArgumentException(
              "the first two maketrans arguments must have equal length");
        }
        Map<Object, Object> result = new HashMap<>();
        for (int i = 0; i < xPoints.length; i++) {
          result.put(xPoints[i], yPoints[i]);
        }
        if (params.length == 3) {
          String z = unwrapString(params[2]);
          z.codePoints().forEach(cp -> result.put(cp, null));
        }
        return new Script.PyjDict(result);
      };
    }

    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.maketrans(x[, y[, z]]) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker translate(Class<?>[] paramTypes) {
    if (paramTypes.length == 1 && paramTypes[0] != null) {
      return (env, object, params) -> {
        String str = (String) object;
        Object table = params[0];
        Map<?, ?> map = null;
        Script.PyjObject pyjTable = null;
        if (table instanceof Script.PyjDict dict) {
          map = dict.getJavaMap();
        } else if (table instanceof Map<?, ?> javaMap) {
          map = javaMap;
        } else if (table instanceof Script.PyjObject pyjObj) {
          pyjTable = pyjObj;
        } else {
          throw new IllegalArgumentException(
              "'%s' object is not subscriptable".formatted(Script.getSimpleTypeName(table)));
        }

        var out = new StringBuilder(str.length());
        for (int i = 0; i < str.length(); ) {
          int cp = str.codePointAt(i);
          i += Character.charCount(cp);

          boolean found = false;
          Object replacement = null;
          if (map != null) {
            if (map.containsKey(cp)) {
              found = true;
              replacement = map.get(cp);
            }
          } else {
            try {
              Object result = pyjTable.callMethod(env, "__getitem__", cp);
              if (result == Script.PyjObject.UNDEFINED_RESULT) {
                throw new IllegalArgumentException(
                    "'%s' object is not subscriptable"
                        .formatted(Script.getSimpleTypeName(table)));
              }
              found = true;
              replacement = result;
            } catch (NoSuchElementException | IndexOutOfBoundsException ignored) {
              // Unmapped code point stays unchanged.
            }
          }

          if (!found) {
            out.appendCodePoint(cp);
          } else if (replacement == null) {
            // Mapped to None: delete this character.
          } else {
            Object unwrapped = Script.TypeChecker.unwrapJavaString(replacement);
            if (unwrapped instanceof Integer replCp) {
              if (replCp < 0 || replCp > Character.MAX_CODE_POINT) {
                throw new IllegalArgumentException(
                    "character mapping must be in range(0x110000)");
              }
              out.appendCodePoint(replCp);
            } else if (unwrapped instanceof String replStr) {
              out.append(replStr);
            } else {
              throw new IllegalArgumentException(
                  "character mapping must return integer, None or str");
            }
          }
        }
        return out.toString();
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.translate(table) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  private static MethodInvoker format(Class<?>[] paramTypes) {
    return (env, object, params) -> {
      String template = (String) object;
      int positionalCount = params.length;
      Map<String, Object> kwargs = Collections.emptyMap();
      if (positionalCount > 0 && params[positionalCount - 1] instanceof Script.KeywordArgs kw) {
        kwargs = kw;
        positionalCount--;
      }
      final int argCount = positionalCount;
      final Map<String, Object> namedArgs = kwargs;
      return formatTemplate(
          template,
          env,
          /* allowPositional= */ true,
          index -> {
            if (index < 0 || index >= argCount) {
              throw new IndexOutOfBoundsException(
                  "Replacement index %d out of range for positional args tuple".formatted(index));
            }
            return params[index];
          },
          name -> {
            if (!namedArgs.containsKey(name)) {
              throw new NoSuchElementException("Key not found: " + name);
            }
            return namedArgs.get(name);
          });
    };
  }

  private static MethodInvoker formatMap(Class<?>[] paramTypes) {
    if (paramTypes.length == 1 && paramTypes[0] != null) {
      return (env, object, params) -> {
        String template = (String) object;
        Object mapping = params[0];
        Map<?, ?> map = null;
        Script.PyjObject pyjMapping = null;
        if (mapping instanceof Script.PyjDict dict) {
          map = dict.getJavaMap();
        } else if (mapping instanceof Map<?, ?> javaMap) {
          map = javaMap;
        } else if (mapping instanceof Script.PyjObject pyjObj) {
          pyjMapping = pyjObj;
        } else {
          throw new IllegalArgumentException(
              "Expected mapping in str.format_map(mapping) but got %s"
                  .formatted(Script.getSimpleTypeName(mapping)));
        }

        final Map<?, ?> finalMap = map;
        final Script.PyjObject finalPyjMapping = pyjMapping;
        return formatTemplate(
            template,
            env,
            /* allowPositional= */ false,
            index -> {
              throw new IllegalArgumentException("Format string contains positional fields");
            },
            name -> {
              if (finalMap != null) {
                if (!finalMap.containsKey(name)) {
                  throw new NoSuchElementException("Key not found: " + name);
                }
                return finalMap.get(name);
              } else {
                Object result = finalPyjMapping.callMethod(env, "__getitem__", name);
                if (result == Script.PyjObject.UNDEFINED_RESULT) {
                  throw new IllegalArgumentException(
                      "'%s' object is not subscriptable"
                          .formatted(Script.getSimpleTypeName(mapping)));
                }
                return result;
              }
            });
      };
    }
    return (env, object, params) -> {
      throw new IllegalArgumentException(
          "Expected str.format_map(mapping) but got (%s)".formatted(formatTypes(paramTypes)));
    };
  }

  @FunctionalInterface
  private interface PositionalLookup {
    Object get(int index);
  }

  @FunctionalInterface
  private interface NamedLookup {
    Object get(String name);
  }

  private static final class AutoIndexState {
    int nextIndex = 0;
    boolean usedAuto = false;
    boolean usedManual = false;
  }

  private static String formatTemplate(
      String template,
      Script.Environment env,
      boolean allowPositional,
      PositionalLookup positionalLookup,
      NamedLookup namedLookup) {
    return formatTemplateInternal(
        template, env, allowPositional, positionalLookup, namedLookup, new AutoIndexState());
  }

  private static String formatTemplateInternal(
      String template,
      Script.Environment env,
      boolean allowPositional,
      PositionalLookup positionalLookup,
      NamedLookup namedLookup,
      AutoIndexState state) {
    var out = new StringBuilder(template.length());
    int len = template.length();
    int i = 0;
    while (i < len) {
      char c = template.charAt(i);
      if (c == '{') {
        if (i + 1 < len && template.charAt(i + 1) == '{') {
          out.append('{');
          i += 2;
          continue;
        }
        int end = findMatchingClosingBrace(template, i);
        if (end == -1) {
          throw new IllegalArgumentException("Single '{' encountered in format string");
        }
        String field = template.substring(i + 1, end);
        out.append(
            evaluateFormatField(field, env, allowPositional, positionalLookup, namedLookup, state));
        i = end + 1;
      } else if (c == '}') {
        if (i + 1 < len && template.charAt(i + 1) == '}') {
          out.append('}');
          i += 2;
          continue;
        }
        throw new IllegalArgumentException("Single '}' encountered in format string");
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  private static int findMatchingClosingBrace(String template, int openIndex) {
    int depth = 0;
    for (int i = openIndex; i < template.length(); i++) {
      char c = template.charAt(i);
      if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return -1;
  }

  private static String evaluateFormatField(
      String field,
      Script.Environment env,
      boolean allowPositional,
      PositionalLookup positionalLookup,
      NamedLookup namedLookup,
      AutoIndexState state) {
    // Split top-level field into: fieldName [!conversion] [:formatSpec]
    int colonIdx = -1;
    int bangIdx = -1;
    int bracketDepth = 0;
    int braceDepth = 0;
    for (int i = 0; i < field.length(); i++) {
      char c = field.charAt(i);
      if (c == '[') {
        bracketDepth++;
      } else if (c == ']') {
        bracketDepth--;
      } else if (c == '{') {
        braceDepth++;
      } else if (c == '}') {
        braceDepth--;
      } else if (bracketDepth == 0 && braceDepth == 0) {
        if (c == ':' && colonIdx == -1) {
          colonIdx = i;
          break;
        } else if (c == '!' && bangIdx == -1) {
          bangIdx = i;
        }
      }
    }

    String fieldName;
    char conversion = 0;
    String rawFormatSpec = "";
    if (colonIdx != -1) {
      rawFormatSpec = field.substring(colonIdx + 1);
      String beforeColon = field.substring(0, colonIdx);
      if (bangIdx != -1 && bangIdx < colonIdx) {
        fieldName = beforeColon.substring(0, bangIdx);
        conversion = parseConversion(beforeColon.substring(bangIdx + 1));
      } else {
        fieldName = beforeColon;
      }
    } else if (bangIdx != -1) {
      fieldName = field.substring(0, bangIdx);
      conversion = parseConversion(field.substring(bangIdx + 1));
    } else {
      fieldName = field;
    }

    Object value =
        resolveFieldName(fieldName, env, allowPositional, positionalLookup, namedLookup, state);
    value = Script.TypeChecker.unwrapJavaString(value);

    if (conversion != 0) {
      value = applyConversion(value, conversion);
    }

    String formatSpec =
        rawFormatSpec.indexOf('{') != -1 || rawFormatSpec.indexOf('}') != -1
            ? formatTemplateInternal(
                rawFormatSpec, env, allowPositional, positionalLookup, namedLookup, state)
            : rawFormatSpec;

    return applyFormatSpec(value, formatSpec);
  }

  private static char parseConversion(String conv) {
    if (conv.length() == 1) {
      char c = conv.charAt(0);
      if (c == 's' || c == 'r' || c == 'a') {
        return c;
      }
    }
    throw new IllegalArgumentException("Unknown conversion specifier %s".formatted(conv));
  }

  private static String applyConversion(Object value, char conversion) {
    return switch (conversion) {
      case 's' -> Script.PyjObjects.toString(value);
      case 'r' -> Script.PyjObjects.toRepr(value);
      case 'a' -> toAscii(Script.PyjObjects.toRepr(value));
      default -> throw new IllegalArgumentException("Unknown conversion specifier " + conversion);
    };
  }

  private static String toAscii(String str) {
    var out = new StringBuilder(str.length());
    for (int i = 0; i < str.length(); ) {
      int cp = str.codePointAt(i);
      i += Character.charCount(cp);
      if (cp <= 0x7F) {
        out.append((char) cp);
      } else if (cp <= 0xFF) {
        out.append("\\x%02x".formatted(cp));
      } else if (cp <= 0xFFFF) {
        out.append("\\u%04x".formatted(cp));
      } else {
        out.append("\\U%08x".formatted(cp));
      }
    }
    return out.toString();
  }

  private static Object resolveFieldName(
      String fieldName,
      Script.Environment env,
      boolean allowPositional,
      PositionalLookup positionalLookup,
      NamedLookup namedLookup,
      AutoIndexState state) {
    // Parse root name before first '.' or '['.
    int len = fieldName.length();
    int pos = 0;
    while (pos < len && fieldName.charAt(pos) != '.' && fieldName.charAt(pos) != '[') {
      pos++;
    }
    String root = fieldName.substring(0, pos);
    Object current;
    if (root.isEmpty()) {
      if (!allowPositional) {
        throw new IllegalArgumentException("Format string contains positional fields");
      }
      if (state.usedManual) {
        throw new IllegalArgumentException(
            "cannot switch from manual field specification to automatic field numbering");
      }
      state.usedAuto = true;
      current = positionalLookup.get(state.nextIndex++);
    } else if (isAllAsciiDigits(root)) {
      if (!allowPositional) {
        throw new IllegalArgumentException("Format string contains positional fields");
      }
      if (state.usedAuto) {
        throw new IllegalArgumentException(
            "cannot switch from automatic field numbering to manual field specification");
      }
      state.usedManual = true;
      current = positionalLookup.get(Integer.parseInt(root));
    } else {
      current = namedLookup.get(root);
    }

    // Traverse any chained .attr and [index] accesses.
    while (pos < len) {
      char sep = fieldName.charAt(pos);
      if (sep == '.') {
        pos++;
        int attrStart = pos;
        while (pos < len && fieldName.charAt(pos) != '.' && fieldName.charAt(pos) != '[') {
          pos++;
        }
        String attr = fieldName.substring(attrStart, pos);
        if (attr.isEmpty()) {
          throw new IllegalArgumentException("Empty attribute in format string");
        }
        current = getFormatAttribute(current, attr, env);
      } else if (sep == '[') {
        int closeBracket = fieldName.indexOf(']', pos + 1);
        if (closeBracket == -1) {
          throw new IllegalArgumentException("Missing ']' in format string");
        }
        String indexText = fieldName.substring(pos + 1, closeBracket);
        Object key = isAllAsciiDigits(indexText) ? Integer.parseInt(indexText) : indexText;
        current = Script.ArrayIndex.getItem(current, key);
        pos = closeBracket + 1;
      } else {
        throw new IllegalArgumentException(
            "Unexpected character '%c' in format field '%s'".formatted(sep, fieldName));
      }
    }

    return current;
  }

  private static Object getFormatAttribute(Object target, String attr, Script.Environment env) {
    if (env instanceof Script.GlobalContext gc) {
      return new Script.FieldAccess(null, new Script.Identifier(attr), gc.symbolCache)
          .getField(target);
    }
    if (target instanceof Script.PyjObject pyjObj) {
      if (!pyjObj.__dict__.isEmpty() && pyjObj.__dict__.__contains__(attr)) {
        return pyjObj.__dict__.__getitem__(attr);
      }
      var member = pyjObj.__class__.lookupMember(attr);
      if (member instanceof Script.PyjClass.MemberLookup.ClassAttr(var val)) {
        return val;
      }
    }
    throw new NoSuchElementException(
        "'%s' object has no attribute '%s'".formatted(Script.getSimpleTypeName(target), attr));
  }

  private static boolean isAllAsciiDigits(String str) {
    if (str.isEmpty()) {
      return false;
    }
    for (int i = 0; i < str.length(); i++) {
      char c = str.charAt(i);
      if (c < '0' || c > '9') {
        return false;
      }
    }
    return true;
  }

  static String applyFormatSpec(Object value, String spec) {
    value = Script.TypeChecker.unwrapJavaString(value);
    if (spec.isEmpty()) {
      return Script.PyjObjects.toString(value);
    }

    int len = spec.length();
    int pos = 0;

    String fill = " ";
    char align = 0;
    if (pos < len) {
      int firstCp = spec.codePointAt(pos);
      int firstLen = Character.charCount(firstCp);
      if (pos + firstLen < len && isAlignChar(spec.charAt(pos + firstLen))) {
        fill = spec.substring(pos, pos + firstLen);
        align = spec.charAt(pos + firstLen);
        pos += firstLen + 1;
      } else if (isAlignChar(spec.charAt(pos))) {
        align = spec.charAt(pos);
        pos++;
      }
    }

    char sign = 0;
    if (pos < len && (spec.charAt(pos) == '+' || spec.charAt(pos) == '-' || spec.charAt(pos) == ' ')) {
      sign = spec.charAt(pos);
      pos++;
    }

    boolean alternateForm = false;
    if (pos < len && spec.charAt(pos) == '#') {
      alternateForm = true;
      pos++;
    }

    boolean zeroPad = false;
    if (pos < len && spec.charAt(pos) == '0') {
      zeroPad = true;
      pos++;
    }

    int width = -1;
    int widthStart = pos;
    while (pos < len && spec.charAt(pos) >= '0' && spec.charAt(pos) <= '9') {
      pos++;
    }
    if (pos > widthStart) {
      width = Integer.parseInt(spec.substring(widthStart, pos));
    }

    char grouping = 0;
    if (pos < len && (spec.charAt(pos) == ',' || spec.charAt(pos) == '_')) {
      grouping = spec.charAt(pos);
      pos++;
    }

    int precision = -1;
    if (pos < len && spec.charAt(pos) == '.') {
      pos++;
      int precStart = pos;
      while (pos < len && spec.charAt(pos) >= '0' && spec.charAt(pos) <= '9') {
        pos++;
      }
      if (pos == precStart) {
        throw new IllegalArgumentException(
            "Format specifier missing precision in '%s'".formatted(spec));
      }
      precision = Integer.parseInt(spec.substring(precStart, pos));
    }

    char type = 0;
    if (pos < len) {
      type = spec.charAt(pos);
      pos++;
    }
    if (pos != len) {
      throw new IllegalArgumentException("Invalid format specifier '%s'".formatted(spec));
    }

    if (zeroPad && align == 0) {
      fill = "0";
      align = '=';
    }

    boolean isNumericValue = value instanceof Number && !(value instanceof Boolean);
    boolean isIntegralValue =
        value instanceof Integer
            || value instanceof Long
            || value instanceof Short
            || value instanceof Byte;

    String prefix = "";
    String body;
    char defaultAlign;

    if (type == 's' || (type == 0 && !isNumericValue)) {
      if (sign != 0 || alternateForm || grouping != 0) {
        throw new IllegalArgumentException(
            "Format code '%s' not allowed for string value".formatted(spec));
      }
      if (type == 's' && !(value instanceof String)) {
        throw new IllegalArgumentException(
            "Unknown format code 's' for object of type '%s'"
                .formatted(Script.getSimpleTypeName(value)));
      }
      String text = Script.PyjObjects.toString(value);
      if (precision >= 0 && text.codePointCount(0, text.length()) > precision) {
        text = text.substring(0, text.offsetByCodePoints(0, precision));
      }
      body = text;
      defaultAlign = '<';
    } else if (type == 'd'
        || type == 'b'
        || type == 'o'
        || type == 'x'
        || type == 'X'
        || type == 'c'
        || (type == 0 && isIntegralValue)) {
      if (!isIntegralValue) {
        throw new IllegalArgumentException(
            "Unknown format code '%c' for object of type '%s'"
                .formatted(type == 0 ? 'd' : type, Script.getSimpleTypeName(value)));
      }
      long num = ((Number) value).longValue();
      if (type == 'c') {
        if (sign != 0 || alternateForm || grouping != 0 || precision >= 0) {
          throw new IllegalArgumentException(
              "Format specifier '%s' not allowed with 'c' format code".formatted(spec));
        }
        int cp = (int) num;
        if (num < 0 || num > Character.MAX_CODE_POINT) {
          throw new IllegalArgumentException("%c arg not in range(0x110000)");
        }
        body = new String(Character.toChars(cp));
        defaultAlign = '<';
      } else {
        if (precision >= 0) {
          throw new IllegalArgumentException(
              "Precision not allowed in integer format specifier '%s'".formatted(spec));
        }
        if (num < 0) {
          prefix = "-";
        } else if (sign == '+') {
          prefix = "+";
        } else if (sign == ' ') {
          prefix = " ";
        }
        long magnitude = num < 0 ? -num : num;
        char effectiveType = type == 0 ? 'd' : type;
        int groupSize;
        switch (effectiveType) {
          case 'b' -> {
            if (alternateForm) {
              prefix += "0b";
            }
            body = Long.toUnsignedString(magnitude, 2);
            groupSize = 4;
          }
          case 'o' -> {
            if (alternateForm) {
              prefix += "0o";
            }
            body = Long.toUnsignedString(magnitude, 8);
            groupSize = 4;
          }
          case 'x' -> {
            if (alternateForm) {
              prefix += "0x";
            }
            body = Long.toUnsignedString(magnitude, 16);
            groupSize = 4;
          }
          case 'X' -> {
            if (alternateForm) {
              prefix += "0X";
            }
            body = Long.toUnsignedString(magnitude, 16).toUpperCase(Locale.ROOT);
            groupSize = 4;
          }
          default -> {
            body = Long.toUnsignedString(magnitude, 10);
            groupSize = 3;
          }
        }
        if (grouping != 0) {
          if (grouping == ',' && effectiveType != 'd') {
            throw new IllegalArgumentException(
                "Cannot specify ',' with '%c'".formatted(effectiveType));
          }
          body = insertGrouping(body, groupSize, grouping);
        }
        defaultAlign = '>';
      }
    } else if (type == 'f'
        || type == 'F'
        || type == 'e'
        || type == 'E'
        || type == 'g'
        || type == 'G'
        || type == '%'
        || (type == 0 && isNumericValue)) {
      if (!isNumericValue) {
        throw new IllegalArgumentException(
            "Unknown format code '%c' for object of type '%s'"
                .formatted(type, Script.getSimpleTypeName(value)));
      }
      double num = ((Number) value).doubleValue();
      if (type == '%') {
        num *= 100.0;
      }
      boolean isNegative = Double.doubleToRawLongBits(num) < 0 && !Double.isNaN(num);
      if (isNegative) {
        prefix = "-";
      } else if (sign == '+') {
        prefix = "+";
      } else if (sign == ' ') {
        prefix = " ";
      }
      double absNum = Math.abs(num);

      if (type == 0 && precision < 0 && !alternateForm && grouping == 0) {
        body = Double.toString(absNum);
      } else {
        char printfType = (type == 0) ? 'g' : (type == '%' || type == 'F') ? 'f' : type;
        var fmt = new StringBuilder("%");
        if (alternateForm) {
          fmt.append('#');
        }
        if (precision >= 0) {
          fmt.append('.').append(precision);
        } else if (type == '%' || type == 'f' || type == 'F' || type == 'e' || type == 'E') {
          fmt.append(".6");
        }
        fmt.append(printfType);
        body = String.format(Locale.ROOT, fmt.toString(), absNum);
        if (type == 'F') {
          body = body.toUpperCase(Locale.ROOT);
        }
        if (grouping != 0 && Double.isFinite(absNum)) {
          body = insertFloatGrouping(body, grouping);
        }
        if (type == '%') {
          body += "%";
        }
      }
      defaultAlign = '>';
    } else {
      throw new IllegalArgumentException(
          "Unknown format code '%c' for object of type '%s'"
              .formatted(type, Script.getSimpleTypeName(value)));
    }

    char effectiveAlign = align == 0 ? defaultAlign : align;
    if (effectiveAlign == '=' && !isNumericValue) {
      throw new IllegalArgumentException("'=' alignment not allowed in string format specifier");
    }

    if (width <= 0) {
      return prefix + body;
    }
    int totalLen =
        prefix.codePointCount(0, prefix.length()) + body.codePointCount(0, body.length());
    int pad = width - totalLen;
    if (pad <= 0) {
      return prefix + body;
    }
    return switch (effectiveAlign) {
      case '<' -> prefix + body + fill.repeat(pad);
      case '>' -> fill.repeat(pad) + prefix + body;
      case '=' -> prefix + fill.repeat(pad) + body;
      case '^' -> {
        int left = pad / 2;
        int right = pad - left;
        yield fill.repeat(left) + prefix + body + fill.repeat(right);
      }
      default -> prefix + body;
    };
  }

  private static boolean isAlignChar(char c) {
    return c == '<' || c == '>' || c == '^' || c == '=';
  }

  private static String insertGrouping(String digits, int groupSize, char sep) {
    int len = digits.length();
    if (len <= groupSize) {
      return digits;
    }
    var out = new StringBuilder(len + len / groupSize);
    int firstGroup = len % groupSize;
    if (firstGroup == 0) {
      firstGroup = groupSize;
    }
    out.append(digits, 0, firstGroup);
    for (int i = firstGroup; i < len; i += groupSize) {
      out.append(sep).append(digits, i, i + groupSize);
    }
    return out.toString();
  }

  private static String insertFloatGrouping(String formatted, char sep) {
    int split = formatted.length();
    for (int i = 0; i < formatted.length(); i++) {
      char c = formatted.charAt(i);
      if (c < '0' || c > '9') {
        split = i;
        break;
      }
    }
    return insertGrouping(formatted.substring(0, split), 3, sep) + formatted.substring(split);
  }

  private static boolean isCased(int cp) {
    return Character.isUpperCase(cp) || Character.isLowerCase(cp) || Character.isTitleCase(cp);
  }

  private static boolean isPythonWhitespace(int cp) {
    return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
  }

  private static String formatTypes(Class<?>[] types) {
    return Arrays.stream(types)
        .map(t -> t == null ? "NoneType" : t.getName())
        .collect(joining(", "));
  }

  private PyjString() {}
}
