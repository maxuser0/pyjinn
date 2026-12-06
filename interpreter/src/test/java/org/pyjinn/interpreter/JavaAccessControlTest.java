// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static org.junit.jupiter.api.Assertions.*;

import java.io.StringReader;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.pyjinn.interpreter.JavaAccessPolicy.AccessKind;
import org.pyjinn.interpreter.JavaAccessPolicy.AccessRequest;
import org.pyjinn.interpreter.JavaAccessRules.Effect;
import org.pyjinn.interpreter.JavaAccessRules.RuleParseException;
import org.pyjinn.parser.PyjinnParser;

public class JavaAccessControlTest {

  @Retention(RetentionPolicy.RUNTIME)
  @interface ScriptAllowed {}

  @ScriptAllowed
  public static class SampleTarget {
    public static final int PUBLIC_CONST = 42;
    public static final int SECRET_CONST = 99;
    public int value = 7;
    public int secret = 123;

    public SampleTarget() {}

    public SampleTarget(int value) {
      this.value = value;
    }

    public int getValue() {
      return value;
    }

    public int getSecret() {
      return secret;
    }

    public static String greet(String name) {
      return "hello " + name;
    }

    public static class AllowedNested {
      public final String label;

      public AllowedNested(String label) {
        this.label = label;
      }
    }

    public static class DeniedNested {
      public final String label;

      public DeniedNested(String label) {
        this.label = label;
      }
    }
  }

  public static class UnannotatedTarget {
    public static int ping() {
      return 1;
    }
  }

  private static Script runScript(JavaAccessPolicy policy, String code) throws Exception {
    return runScript(Script.builder().accessPolicy(policy).build(), code);
  }

  private static Script runScript(Script script, String code) throws Exception {
    script.compile(PyjinnParser.parse("<test>", code), "<test>");
    script.exec();
    return script;
  }

  // ---- JavaAccessRules unit tests ----

  @Test
  public void rulesDefaultToDenyAndSupportNestedAllowDeny() {
    var rules =
        JavaAccessRules.parse(
            """
            # Nested allow/deny via last-match wins
            allow java.lang.**
            deny  java.lang.reflect.**
            allow java.lang.reflect.Array
            deny  java.lang.System
            allow java.lang.System::currentTimeMillis  # trailing comment
            """);

    assertTrue(rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.lang.Math", null, null)));
    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.METHOD, "java.lang.Math", "abs", Math.class)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.lang.reflect.Method", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.lang.reflect.Array", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.METHOD, "java.lang.reflect.Array", "getLength", null)));

    // Member-level allow permits CLASS reference + that member, while denying other members.
    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.lang.System", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(
                AccessKind.METHOD, "java.lang.System", "currentTimeMillis", System.class)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.METHOD, "java.lang.System", "exit", System.class)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.FIELD, "java.lang.System", "out", System.class)));

    // Unmatched package falls back to default deny.
    assertFalse(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.util.ArrayList", null, null)));
  }

  @Test
  public void reverseNestingDenyBroadAllowNarrow() {
    var rules =
        JavaAccessRules.parse(
            """
            allow all
            deny java.**
            allow java.util.**
            deny java.util.concurrent.**
            """);

    assertFalse(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.io.File", null, null)));
    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.util.ArrayList", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.util.stream.Stream", null, null)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.util.concurrent.Future", null, null)));
    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "com.example.App", null, null)));
  }

  @Test
  public void allowAllAndDenyAllAliasesAndCaseSensitivity() {
    var resetRules =
        JavaAccessRules.parse(
            """
            allow java.lang.Math
            deny all
            allow java.util.List
            """);
    assertFalse(
        resetRules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.lang.Math", null, null)));
    assertTrue(
        resetRules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.util.List", null, null)));
    assertEquals("**", resetRules.rules().get(1).pattern());

    // Only exact lowercase "all" is an alias for "**"; "All" matches a class literally named All.
    var capitalAll = JavaAccessRules.parse("allow All\n");
    assertTrue(capitalAll.isAllowed(new AccessRequest(AccessKind.CLASS, "All", null, null)));
    assertFalse(
        capitalAll.isAllowed(new AccessRequest(AccessKind.CLASS, "java.lang.Math", null, null)));
  }

  @Test
  public void singleStarDoesNotCrossPackageBoundaries() {
    var rules = JavaAccessRules.builder().allow("java.util.*").build();

    assertTrue(rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.util.List", null, null)));
    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.util.Map$Entry", null, null)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.util.stream.Stream", null, null)));
  }

  @Test
  public void memberLevelDenyDoesNotDenyClassLoad() {
    var rules =
        JavaAccessRules.builder()
            .allow("java.lang.System")
            .deny("java.lang.System::exit")
            .build();

    assertTrue(
        rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.lang.System", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.METHOD, "java.lang.System", "nanoTime", System.class)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(AccessKind.METHOD, "java.lang.System", "exit", System.class)));
  }

  @Test
  public void constructorAliasesNewAndInit() {
    var rules =
        JavaAccessRules.builder()
            .allow("java.lang.StringBuilder")
            .deny("java.lang.StringBuilder::new")
            .allow("java.io.File::<init>")
            .build();

    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.CLASS, "java.lang.StringBuilder", null, null)));
    assertFalse(
        rules.isAllowed(
            new AccessRequest(
                AccessKind.CONSTRUCTOR,
                "java.lang.StringBuilder",
                "<init>",
                StringBuilder.class)));
    assertTrue(rules.isAllowed(new AccessRequest(AccessKind.CLASS, "java.io.File", null, null)));
    assertTrue(
        rules.isAllowed(
            new AccessRequest(AccessKind.CONSTRUCTOR, "java.io.File", "<init>", null)));
    assertFalse(
        rules.isAllowed(new AccessRequest(AccessKind.METHOD, "java.io.File", "delete", null)));
  }

  @Test
  public void regexRulesAndReaderAndStreamParsing() throws Exception {
    String config =
        """
        allow re:^com\\.myapp\\.model\\.[A-Z]\\w*::(get|is)\\w+$
        deny  re:^com\\.myapp\\.model\\.Secret.*
        """;

    var fromReader = JavaAccessRules.parse(new StringReader(config));
    var fromStream = JavaAccessRules.parse(Stream.of(config.split("\n")));

    for (var rules : List.of(fromReader, fromStream)) {
      assertTrue(
          rules.isAllowed(
              new AccessRequest(AccessKind.CLASS, "com.myapp.model.User", null, null)));
      assertTrue(
          rules.isAllowed(
              new AccessRequest(AccessKind.METHOD, "com.myapp.model.User", "getName", null)));
      assertTrue(
          rules.isAllowed(
              new AccessRequest(AccessKind.METHOD, "com.myapp.model.User", "isActive", null)));
      assertFalse(
          rules.isAllowed(
              new AccessRequest(AccessKind.METHOD, "com.myapp.model.User", "setName", null)));
      assertFalse(
          rules.isAllowed(
              new AccessRequest(AccessKind.CLASS, "com.myapp.model.SecretKey", null, null)));
      assertFalse(
          rules.isAllowed(
              new AccessRequest(AccessKind.METHOD, "com.myapp.model.SecretKey", "getRaw", null)));
    }
  }

  @Test
  public void matchingRuleAndPolicyCombinators() {
    var ceiling = JavaAccessRules.builder().allowAll().deny("java.lang.Runtime").build();
    var user = JavaAccessRules.builder().allow("java.lang.**").build();

    var runtimeReq = new AccessRequest(AccessKind.CLASS, "java.lang.Runtime", null, null);
    var mathReq = new AccessRequest(AccessKind.CLASS, "java.lang.Math", null, null);
    var ioReq = new AccessRequest(AccessKind.CLASS, "java.io.File", null, null);

    assertEquals(Effect.DENY, ceiling.matchingRule(runtimeReq).orElseThrow().effect());
    assertEquals(Effect.ALLOW, ceiling.matchingRule(mathReq).orElseThrow().effect());
    assertEquals("**", ceiling.matchingRule(mathReq).orElseThrow().pattern());
    assertTrue(user.matchingRule(ioReq).isEmpty());

    var combined = ceiling.and(user);
    assertFalse(combined.isAllowed(runtimeReq));
    assertTrue(combined.isAllowed(mathReq));

    var union = JavaAccessPolicy.denyAll().or(user);
    assertTrue(union.isAllowed(mathReq));
  }

  @Test
  public void parseRejectsInvalidConfigAndDisabledFeatures() {
    var badDirective =
        assertThrows(RuleParseException.class, () -> JavaAccessRules.parse("grant java.lang.*"));
    assertEquals(1, badDirective.lineNumber());

    var badDirectiveOnLine3 =
        assertThrows(
            RuleParseException.class,
            () -> JavaAccessRules.parse("\n# comment\ndefault allow\n"));
    assertEquals(3, badDirectiveOnLine3.lineNumber());

    var regexDisallowed =
        assertThrows(
            RuleParseException.class,
            () ->
                JavaAccessRules.builder()
                    .allowRegexInConfig(false)
                    .parse("allow re:^java\\..*")
                    .build());
    assertEquals(1, regexDisallowed.lineNumber());

    assertThrows(RuleParseException.class, () -> JavaAccessRules.builder().allow("foo::"));
    assertThrows(RuleParseException.class, () -> JavaAccessRules.builder().allow("::bar"));
    assertThrows(RuleParseException.class, () -> JavaAccessRules.builder().allow("a::b::c"));
    assertThrows(
        RuleParseException.class, () -> JavaAccessRules.builder().allowRegex("[unclosed"));
  }

  // ---- End-to-end Script integration tests ----

  @Test
  public void denyAllAllowsPurePyjinnButDeniesJavaReflection() throws Exception {
    Script script =
        runScript(
            JavaAccessPolicy.denyAll(),
            """
            s = "hello,world".upper().split(",")
            nums = [x * 2 for x in range(4)]
            res = str(len(s)) + ":" + ",".join([str(n) for n in nums])
            """);
    assertEquals("2:0,2,4,6", script.get("res"));

    var ex =
        assertThrows(
            JavaAccessDeniedException.class,
            () -> runScript(JavaAccessPolicy.denyAll(), "Math = JavaClass('java.lang.Math')"));
    assertEquals(AccessKind.CLASS, ex.request().kind());
    assertEquals("java.lang.Math", ex.request().prettyClassName());
  }

  @Test
  public void deniedClassIsNotLoadedByClassLoader() {
    var loaderCalled = new AtomicBoolean(false);
    ClassLoader trackingLoader =
        new ClassLoader(getClass().getClassLoader()) {
          @Override
          public Class<?> loadClass(String name) throws ClassNotFoundException {
            loaderCalled.set(true);
            return super.loadClass(name);
          }
        };

    Script script =
        Script.builder()
            .classLoader(trackingLoader)
            .accessPolicy(JavaAccessRules.builder().allow("java.lang.Math").build())
            .build();

    assertThrows(
        JavaAccessDeniedException.class,
        () -> runScript(script, "Runtime = JavaClass('java.lang.Runtime')"));
    assertFalse(loaderCalled.get(), "Denied class must not be passed to ClassLoader.loadClass");
  }

  @Test
  public void memberLevelMethodAndConstructorControls() throws Exception {
    String targetName = SampleTarget.class.getName();
    var policy =
        JavaAccessRules.builder()
            .allow(targetName + "::greet")
            .allow(targetName + "::getValue")
            .build();

    // Allowed static method works (and JavaClass load is implicitly allowed).
    Script s1 =
        runScript(
            policy,
            """
            Target = JavaClass('%s')
            out = Target.greet('Pyjinn')
            """.formatted(targetName));
    assertEquals("hello Pyjinn", s1.get("out"));

    // Constructor is denied even though CLASS load succeeded.
    var ctorEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    policy,
                    """
                    Target = JavaClass('%s')
                    t = Target(5)
                    """.formatted(targetName)));
    assertEquals(AccessKind.CONSTRUCTOR, ctorEx.request().kind());
    assertEquals("<init>", ctorEx.request().memberName());

    // Instance method getValue() is allowed, getSecret() is denied.
    Script s2 = Script.builder().accessPolicy(policy).build();
    s2.set("obj", new SampleTarget(12));
    runScript(s2, "v = obj.getValue()");
    assertEquals(12, s2.get("v"));

    Script s3 = Script.builder().accessPolicy(policy).build();
    s3.set("obj", new SampleTarget(12));
    var methodEx =
        assertThrows(JavaAccessDeniedException.class, () -> runScript(s3, "v = obj.getSecret()"));
    assertEquals(AccessKind.METHOD, methodEx.request().kind());
    assertEquals("getSecret", methodEx.request().memberName());
  }

  @Test
  public void denyingObjectGetClassPreventsEscapeFromAllowedSubclass() {
    var policy =
        JavaAccessRules.parse(
            """
            allow java.lang.**
            deny  java.lang.Object::getClass
            """);

    var ex =
        assertThrows(
            JavaAccessDeniedException.class,
            () -> runScript(policy, "c = 'hello'.getClass()"));
    assertEquals(AccessKind.METHOD, ex.request().kind());
    assertEquals("java.lang.Object", ex.request().prettyClassName());
    assertEquals("getClass", ex.request().memberName());
  }

  @Test
  public void superclassAndInterfaceTraversalAllowsInterfaceWhenConcreteClassNotAllowed()
      throws Exception {
    var policy = JavaAccessRules.builder().allow("java.util.List").build();

    Script script = Script.builder().accessPolicy(policy).build();
    script.set("xs", new ArrayList<>(List.of("a", "b", "c")));
    runScript(script, "n = xs.size()\nfirst = xs.get(0)");
    assertEquals(3, script.get("n"));
    assertEquals("a", script.get("first"));

    // ArrayList-only method (not declared on java.util.List) is denied.
    Script script2 = Script.builder().accessPolicy(policy).build();
    script2.set("xs", new ArrayList<>(List.of("a")));
    assertThrows(JavaAccessDeniedException.class, () -> runScript(script2, "xs.trimToSize()"));

    // Genuine non-existent method throws InterpreterException, not JavaAccessDeniedException.
    Script script3 = Script.builder().accessPolicy(policy).build();
    script3.set("xs", new ArrayList<>(List.of("a")));
    assertThrows(
        Script.InterpreterException.class, () -> runScript(script3, "xs.doesNotExist()"));
  }

  @Test
  public void jpmsModuleExportCheckSkipsUnexportedJdkImplAndResolvesPublicInterface()
      throws Exception {
    // Path.of(...) returns a sun.nio.fs.UnixPath (or WindowsPath) whose package is unexported in
    // java.base. With default allowAll() (and no hardcoded sun.* check), traversal should skip the
    // unexported impl class and invoke java.nio.file.Path::getFileName cleanly.
    Script script = new Script();
    script.set("p", Path.of("foo/bar.txt"));
    runScript(script, "name = str(p.getFileName())");
    assertEquals("bar.txt", script.get("name"));

    // Same works under a strict allowlist granting only java.nio.file.Path.
    var policy = JavaAccessRules.builder().allow("java.nio.file.Path").build();
    Script restricted = Script.builder().accessPolicy(policy).build();
    restricted.set("p", Path.of("foo/bar.txt"));
    runScript(restricted, "name = str(p.getFileName())");
    assertEquals("bar.txt", restricted.get("name"));
  }

  @Test
  public void fieldReadAndNestedClassAccessAreEnforced() throws Exception {
    String targetName = SampleTarget.class.getName();
    var policy =
        JavaAccessRules.builder()
            .allow(targetName)
            .deny(targetName + "::SECRET_CONST")
            .deny(targetName + "::secret")
            .allow(targetName + "$AllowedNested")
            .deny(targetName + "$DeniedNested")
            .build();

    Script script = Script.builder().accessPolicy(policy).build();
    script.set("obj", new SampleTarget(10));
    runScript(
        script,
        """
        Target = JavaClass('%s')
        c = Target.PUBLIC_CONST
        v = obj.value
        nested = Target.AllowedNested('ok').label
        """.formatted(targetName));
    assertEquals(42, script.get("c"));
    assertEquals(10, script.get("v"));
    assertEquals("ok", script.get("nested"));

    // Denied static field
    var staticFieldEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    policy,
                    """
                    Target = JavaClass('%s')
                    x = Target.SECRET_CONST
                    """.formatted(targetName)));
    assertEquals(AccessKind.FIELD, staticFieldEx.request().kind());
    assertEquals("SECRET_CONST", staticFieldEx.request().memberName());

    // Denied instance field (also enforced via str.format attribute lookup)
    Script sField = Script.builder().accessPolicy(policy).build();
    sField.set("obj", new SampleTarget(10));
    var instFieldEx =
        assertThrows(JavaAccessDeniedException.class, () -> runScript(sField, "x = obj.secret"));
    assertEquals(AccessKind.FIELD, instFieldEx.request().kind());
    assertEquals("secret", instFieldEx.request().memberName());

    Script sFormat = Script.builder().accessPolicy(policy).build();
    sFormat.set("obj", new SampleTarget(10));
    assertThrows(
        JavaAccessDeniedException.class,
        () -> runScript(sFormat, "x = '{o.secret}'.format(o=obj)"));

    // Denied nested class (both attribute access and constructor call)
    var nestedAttrEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    policy,
                    """
                    Target = JavaClass('%s')
                    cls = Target.DeniedNested
                    """.formatted(targetName)));
    assertEquals(AccessKind.CLASS, nestedAttrEx.request().kind());
    assertEquals(targetName + "$DeniedNested", nestedAttrEx.request().prettyClassName());

    var nestedCtorEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    policy,
                    """
                    Target = JavaClass('%s')
                    n = Target.DeniedNested('no')
                    """.formatted(targetName)));
    assertEquals(AccessKind.CLASS, nestedCtorEx.request().kind());
    assertEquals(targetName + "$DeniedNested", nestedCtorEx.request().prettyClassName());
  }

  @Test
  public void proxyAccessIsEnforcedForExplicitAndImplicitPromotion() throws Exception {
    // Explicit interface proxy: Runnable(fn)
    var allowRunnable =
        JavaAccessRules.builder().allow("java.lang.Runnable").build();
    Script s1 =
        runScript(
            allowRunnable,
            """
            Runnable = JavaClass('java.lang.Runnable')
            ran = False
            def work():
              global ran
              ran = True
            r = Runnable(work)
            r.run()
            """);
    assertEquals(true, s1.get("ran"));

    // Member-level allow on Runnable::run allows CLASS and METHOD, but NOT PROXY creation.
    var noProxy =
        JavaAccessRules.builder().allow("java.lang.Runnable::run").build();
    var proxyEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    noProxy,
                    """
                    Runnable = JavaClass('java.lang.Runnable')
                    r = Runnable(lambda: None)
                    """));
    assertEquals(AccessKind.PROXY, proxyEx.request().kind());
    assertEquals("java.lang.Runnable", proxyEx.request().prettyClassName());

    // Implicit parameter promotion: Stream.filter(lambda ...) needs PROXY for Predicate.
    var denyPredicate =
        JavaAccessRules.builder()
            .allow("java.util.Collection")
            .allow("java.util.stream.Stream")
            .build();
    var implicitProxyEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    denyPredicate,
                    """
                    xs = JavaList([1, 2, 3])
                    out = xs.stream().filter(lambda x: x > 1).toList()
                    """));
    assertEquals(AccessKind.PROXY, implicitProxyEx.request().kind());
    assertEquals("java.util.function.Predicate", implicitProxyEx.request().prettyClassName());
  }

  @Test
  public void obfuscatedNameMappingUsesPrettyNamesForPolicyChecks() throws Exception {
    String runtimeClass = SampleTarget.class.getName();
    String prettyClass = "com.pretty.Target";

    // Policy is authored strictly in terms of pretty (unobfuscated) names.
    var policy =
        JavaAccessRules.builder()
            .allow(prettyClass + "::prettyGreet")
            .build();

    Script script =
        Script.builder()
            .toRuntimeClassName(name -> name.equals(prettyClass) ? runtimeClass : name)
            .toPrettyClassName(name -> name.equals(runtimeClass) ? prettyClass : name)
            .toRuntimeMethodNames(
                (cls, name) ->
                    cls == SampleTarget.class && name.equals("prettyGreet")
                        ? Set.of("greet")
                        : Set.of(name))
            .accessPolicy(policy)
            .build();

    runScript(
        script,
        """
        Target = JavaClass('com.pretty.Target')
        out = Target.prettyGreet('world')
        """);
    assertEquals("hello world", script.get("out"));

    // Trying to bypass by passing the raw runtime class name is also caught.
    var bypassPolicy =
        JavaAccessRules.builder().allowAll().deny(prettyClass).build();
    Script bypassScript =
        Script.builder()
            .toRuntimeClassName(name -> name.equals(prettyClass) ? runtimeClass : name)
            .toPrettyClassName(name -> name.equals(runtimeClass) ? prettyClass : name)
            .accessPolicy(bypassPolicy)
            .build();
    assertThrows(
        JavaAccessDeniedException.class,
        () -> runScript(bypassScript, "T = JavaClass('%s')".formatted(runtimeClass)));
  }

  @Test
  public void customAnnotationBasedPolicyAndPyjinnTryExcept() throws Exception {
    JavaAccessPolicy annotationPolicy =
        req ->
            req.runtimeClass() == null
                || req.runtimeClass().isAnnotationPresent(ScriptAllowed.class);

    Script s1 =
        runScript(
            annotationPolicy,
            """
            T = JavaClass('%s')
            out = T.greet('annotated')
            """.formatted(SampleTarget.class.getName()));
    assertEquals("hello annotated", s1.get("out"));

    // Unannotated class fails at JavaClass(...) load via post-load runtimeClass check, and can be
    // caught in Pyjinn via 'except Exception'.
    Script s2 =
        runScript(
            annotationPolicy,
            """
            caught = None
            try:
              U = JavaClass('%s')
            except Exception as e:
              caught = str(e)
            """.formatted(UnannotatedTarget.class.getName()));
    assertNotNull(s2.get("caught"));
    assertTrue(((String) s2.get("caught")).contains("access denied"));
  }

  @Test
  public void throwOutOfScriptHandlerBypassesTryExceptAndFinally() throws Exception {
    Script script =
        Script.builder()
            .filename("untrusted.py")
            .accessPolicy(JavaAccessPolicy.denyAll())
            .accessDeniedHandler(JavaAccessDeniedHandler.throwOutOfScript())
            .build();

    var ex =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    script,
                    """
                    ran_except = False
                    ran_finally = False
                    try:
                      Runtime = JavaClass('java.lang.Runtime')
                    except Exception:
                      ran_except = True
                    finally:
                      ran_finally = True
                    """));
    assertEquals(AccessKind.CLASS, ex.request().kind());
    assertEquals("java.lang.Runtime", ex.request().prettyClassName());
    assertEquals(false, script.get("ran_except"));
    assertEquals(false, script.get("ran_finally"));
  }

  @Test
  public void throwOutOfScriptHandlerEscapesNestedFunctionsAndJavaCallbacksOnce() throws Exception {
    var policy =
        JavaAccessRules.builder()
            .allow("java.lang.Iterable")
            .allow("java.util.function.Consumer")
            .build();

    // Nested Pyjinn function try/except cannot swallow the denial.
    Script nested =
        Script.builder()
            .accessPolicy(policy)
            .accessDeniedHandler(JavaAccessDeniedHandler.throwOutOfScript())
            .build();
    var nestedEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    nested,
                    """
                    def probe():
                      try:
                        return JavaClass('java.lang.Runtime')
                      except Exception:
                        return None
                    try:
                      probe()
                    except Exception:
                      pass
                    """));
    assertEquals("java.lang.Runtime", nestedEx.request().prettyClassName());

    // Denial thrown inside a Java callback (wrapped in InvocationTargetException -> PyjException)
    // unwraps, escapes to the caller, and invokes the handler exactly once.
    var callCount = new AtomicInteger(0);
    Script callback =
        Script.builder()
            .accessPolicy(policy)
            .accessDeniedHandler(
                e -> {
                  callCount.incrementAndGet();
                  return JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT;
                })
            .build();
    callback.set("xs", List.of(1));
    var cbEx =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    callback,
                    """
                    swallowed = False
                    try:
                      xs.forEach(lambda x: JavaClass('java.lang.Runtime'))
                    except Exception:
                      swallowed = True
                    """));
    assertEquals("java.lang.Runtime", cbEx.request().prettyClassName());
    assertEquals(false, callback.get("swallowed"));
    assertEquals(1, callCount.get());

    // Regular (non-access-control) exceptions are still catchable with throwOutOfScript().
    Script normalEx =
        Script.builder()
            .accessPolicy(JavaAccessPolicy.denyAll())
            .accessDeniedHandler(JavaAccessDeniedHandler.throwOutOfScript())
            .build();
    runScript(
        normalEx,
        """
        caught = False
        try:
          x = [][0]
        except Exception:
          caught = True
        """);
    assertEquals(true, normalEx.get("caught"));
  }

  @Test
  public void customAccessDeniedHandlerCanDecidePerRequest() throws Exception {
    var seen = new ArrayList<String>();
    JavaAccessDeniedHandler selectiveHandler =
        ex -> {
          seen.add(ex.request().prettyClassName());
          if (ex.request().prettyClassName().equals("java.lang.Runtime")) {
            return JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT;
          }
          return JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT;
        };

    Script script =
        Script.builder()
            .accessPolicy(JavaAccessPolicy.denyAll())
            .accessDeniedHandler(selectiveHandler)
            .build();

    var ex =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    script,
                    """
                    math_caught = False
                    try:
                      JavaClass('java.lang.Math')
                    except Exception:
                      math_caught = True
                    try:
                      JavaClass('java.lang.Runtime')
                    except Exception:
                      math_caught = False
                    """));
    assertEquals("java.lang.Runtime", ex.request().prettyClassName());
    assertEquals(true, script.get("math_caught"));
    assertEquals(List.of("java.lang.Math", "java.lang.Runtime"), seen);
  }

  @Test
  public void letScriptCatchDenialsDirectiveInRulesConfigControlsExceptionDelivery()
      throws Exception {
    // Default is THROW_INTO_SCRIPT when let_script_catch_denials is omitted.
    var defaultRules = JavaAccessRules.parse("allow java.lang.Math\n");
    assertEquals(JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT, defaultRules.onDeniedAction());

    // let_script_catch_denials false in text config takes effect automatically on Script.Builder.
    var throwOutRules =
        JavaAccessRules.parse(
            """
            let_script_catch_denials false
            allow java.lang.Math
            """);
    assertEquals(
        JavaAccessDeniedHandler.Action.THROW_OUT_OF_SCRIPT, throwOutRules.onDeniedAction());

    Script throwOutScript = Script.builder().accessPolicy(throwOutRules).build();
    var ex =
        assertThrows(
            JavaAccessDeniedException.class,
            () ->
                runScript(
                    throwOutScript,
                    """
                    caught = False
                    try:
                      JavaClass('java.lang.Runtime')
                    except Exception:
                      caught = True
                    """));
    assertEquals("java.lang.Runtime", ex.request().prettyClassName());
    assertEquals(false, throwOutScript.get("caught"));

    // let_script_catch_denials true lets script catch the denial.
    var throwInRules =
        JavaAccessRules.parse(
            """
            deny all
            let_script_catch_denials TRUE
            """);
    assertEquals(JavaAccessDeniedHandler.Action.THROW_INTO_SCRIPT, throwInRules.onDeniedAction());
    Script throwInScript = Script.builder().accessPolicy(throwInRules).build();
    runScript(
        throwInScript,
        """
        caught = False
        try:
          JavaClass('java.lang.Runtime')
        except Exception:
          caught = True
        """);
    assertEquals(true, throwInScript.get("caught"));

    // Explicit accessDeniedHandler on Script.Builder overrides policy's let_script_catch_denials.
    Script overridden =
        Script.builder()
            .accessPolicy(throwOutRules)
            .accessDeniedHandler(JavaAccessDeniedHandler.throwIntoScript())
            .build();
    runScript(
        overridden,
        """
        caught = False
        try:
          JavaClass('java.lang.Runtime')
        except Exception:
          caught = True
        """);
    assertEquals(true, overridden.get("caught"));

    // Policy composition via and() / or() preserves THROW_OUT_OF_SCRIPT if either side specifies it.
    var combined = defaultRules.and(throwOutRules);
    Script combinedScript = Script.builder().accessPolicy(combined).build();
    assertThrows(
        JavaAccessDeniedException.class,
        () ->
            runScript(
                combinedScript,
                """
                try:
                  JavaClass('java.lang.Runtime')
                except Exception:
                  pass
                """));

    // Invalid let_script_catch_denials value and disabled directive throw RuleParseException.
    var badArg =
        assertThrows(
            RuleParseException.class,
            () -> JavaAccessRules.parse("deny all\nlet_script_catch_denials maybe\n"));
    assertEquals(2, badArg.lineNumber());

    var disallowed =
        assertThrows(
            RuleParseException.class,
            () ->
                JavaAccessRules.builder()
                    .allowLetScriptCatchDenialsDirectiveInConfig(false)
                    .parse("let_script_catch_denials false")
                    .build());
    assertEquals(1, disallowed.lineNumber());
  }
}
