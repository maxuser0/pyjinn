// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static java.util.stream.Collectors.joining;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
