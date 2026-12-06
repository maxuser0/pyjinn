// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toSet;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.RandomAccess;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.pyjinn.parser.NumberParser;
import org.pyjinn.parser.PyjinnParser;

public class Script {

  static {
    // Install JavaClass subclasses with custom constructors. These need to be installed before
    // JavaClass.of(...) is called with the associated types, e.g. String.class, Integer.class, etc.
    JavaClass.install(new BoolClass());
    JavaClass.install(new FloatClass());
    JavaClass.install(new IntClass());
    JavaClass.install(new JavaFloatClass());
    JavaClass.install(new JavaIntClass());
    JavaClass.install(new JavaStringClass());
    JavaClass.install(new StrClass());
  }

  record ClassMethodName(String type, String method) {
    @Override
    public String toString() {
      return "%s.%s".formatted(type, method);
    }
  }

  private record CallSite(ClassMethodName classMethodName, String filename, int lineno) {
    @Override
    public String toString() {
      return "%s.%s(%s:%d)"
          .formatted(classMethodName.type(), classMethodName.method(), filename, lineno);
    }
  }

  private final ThreadLocal<Deque<CallSite>> callStack =
      ThreadLocal.withInitial(ArrayDeque<CallSite>::new);

  /** Convenience method for reading main module's global variable with the given name. */
  public Object get(String name) {
    return mainModule().globals().get(name);
  }

  /** Convenience method for writing main module's global variable with the given name. */
  public void set(String name, Object value) {
    mainModule().globals().set(name, value);
  }

  /** Convenience method for undefining main module's global variable with the given name. */
  public void del(String name) {
    mainModule().globals().del(name);
  }

  /** Return the module with the given name, or null if no such module has been loaded. */
  public Module module(String name) {
    return modulesByName.get(name);
  }

  public static class Module {
    private final String name;
    private final GlobalContext globals;

    public Module(Script script, String filename, String name) {
      this.name = name;
      this.globals = GlobalContext.create(script, filename, script.symbolCache);
      globals.set("__script__", script);
      globals.set("__name__", name);
    }

    public String name() {
      return name;
    }

    public String filename() {
      return globals.moduleFilename;
    }

    public Environment globals() {
      return globals;
    }

    public void compile(JsonElement element, String scriptFilename) {
      var script = globals.script;
      var scopeParseStateStack = new ArrayDeque<ScopeParseState>();
      scopeParseStateStack.add(ScopeParseState.createGlobalScope(globals.globalVariableNames));
      var parser =
          new JsonAstParser(
              this,
              scriptFilename,
              script.moduleHandler,
              script.classLoader,
              globals.symbolCache,
              scopeParseStateStack);
      parser.parseGlobals(element, globals);
      globals.updateGlobalVariableMappings();
      globals.script.moduleHandler.onCompileModule(this);
      globals.compileGlobalStatements();
    }

    public void exec() {
      globals.script.moduleHandler.onExecModule(this);
      globals.execGlobalStatements();
    }
  }

  // If enabled, allow field access of attributes in JsonObject, array index into JsonArray, and
  // automatic unboxing of JsonPrimitive.
  private static boolean enableSimplifiedJsonSyntax = true;

  public interface DebugLogger {
    /** Formats `message` containing printf-style "%s", "%d", etc with values from `args`. */
    void log(String message, Object... args);
  }

  static DebugLogger logger = (message, args) -> {};

  static boolean debug = false;

  public static void setVerboseDebugging(boolean enable) {
    debug = enable;
  }

  // To enable debug logging to stderr:
  // Script.setDebugLogger((str, args) -> System.err.printf(str + "%n", args));
  public static void setDebugLogger(DebugLogger newLogger) {
    logger = newLogger;
  }

  private static VersionInfo versionInfo = null;

  public static VersionInfo versionInfo() throws Exception {
    if (versionInfo == null) {
      versionInfo = VersionInfo.load();
    }
    return versionInfo;
  }

  public interface ModuleHandler {
    default void onParseImport(Module module, Import importStatement) {}

    default void onParseImport(Module module, ImportFrom importFromStatement) {}

    default Path getModulePath(String name) {
      String platformSeparator = System.getProperty("file.separator");
      String filename = name.replace(".", platformSeparator) + ".py";
      Path path = Paths.get(filename);
      return path;
    }

    default void onCompileModule(Module module) {}

    default void onExecModule(Module module) {}
  }

  private final ClassLoader classLoader;
  private final ModuleHandler moduleHandler;
  private final SymbolCache symbolCache;
  private final JavaAccessDeniedHandler accessDeniedHandler;

  // Map from module filensame ("foo/bar/baz.py") to Module instance.
  // Every value in this map is unique.
  private final Map<String, Module> modulesByFilename = new ConcurrentHashMap<>();

  // Map from module (e.g. "foo.bar.baz") to Module instance.
  // Values in this map may be duplicates if the same module is referenced by distinct names.
  private final Map<String, Module> modulesByName = new ConcurrentHashMap<>();

  public interface ZombieCallbackHandler {
    void handle(String script, String callable, int count);
  }

  private ZombieCallbackHandler zombieCallbackHandler =
      (script, callable, count) -> {
        throw new IllegalStateException(
            "Illegal invocation of %s (count: %d) defined in script that already exited: %s"
                .formatted(callable, count, script));
      };

  public Consumer<String> stdout = System.out::println;
  public Consumer<String> stderr = System.err::println;

  // Listeners from outside the script that are called when the script exits.  Set to null once the
  // script has exited.
  private LinkedList<Consumer<Integer>> externalAtExitListeners = new LinkedList<>();

  // Listeners from inside the script that are called when the script exits.
  private LinkedList<AtExitCallback> internalAtExitListeners = new LinkedList<>();

  // For use by apps that need to share custom data across modules.
  public final PyjDict vars = new PyjDict();

  // If non-null, called with values of expression statements in global context. Used for
  // output within interactive REPL.
  private Consumer<Object> globalExpressionHandler = null;

  public static Builder builder() {
    return new Builder();
  }

  public static final class Builder {
    private String scriptFilename = "<stdin>";
    private ClassLoader classLoader = ClassLoader.getSystemClassLoader();
    private ModuleHandler moduleHandler = new ModuleHandler() {};
    private java.util.function.Function<String, String> toRuntimeClassName = className -> className;
    private java.util.function.Function<String, String> toPrettyClassName = className -> className;
    private BiFunction<Class<?>, String, String> toRuntimeFieldName =
        (clazz, fieldName) -> fieldName;
    private BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames =
        (clazz, methodName) -> Set.of(methodName);
    private JavaAccessPolicy accessPolicy = JavaAccessPolicy.allowAll();
    private JavaAccessDeniedHandler accessDeniedHandler = null;

    private Builder() {}

    public Builder filename(String scriptFilename) {
      this.scriptFilename = Objects.requireNonNull(scriptFilename, "scriptFilename");
      return this;
    }

    public Builder classLoader(ClassLoader classLoader) {
      this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
      return this;
    }

    public Builder moduleHandler(ModuleHandler moduleHandler) {
      this.moduleHandler = Objects.requireNonNull(moduleHandler, "moduleHandler");
      return this;
    }

    public Builder toRuntimeClassName(
        java.util.function.Function<String, String> toRuntimeClassName) {
      this.toRuntimeClassName = Objects.requireNonNull(toRuntimeClassName, "toRuntimeClassName");
      return this;
    }

    public Builder toPrettyClassName(
        java.util.function.Function<String, String> toPrettyClassName) {
      this.toPrettyClassName = Objects.requireNonNull(toPrettyClassName, "toPrettyClassName");
      return this;
    }

    public Builder toRuntimeFieldName(BiFunction<Class<?>, String, String> toRuntimeFieldName) {
      this.toRuntimeFieldName = Objects.requireNonNull(toRuntimeFieldName, "toRuntimeFieldName");
      return this;
    }

    public Builder toRuntimeMethodNames(
        BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames) {
      this.toRuntimeMethodNames =
          Objects.requireNonNull(toRuntimeMethodNames, "toRuntimeMethodNames");
      return this;
    }

    public Builder accessPolicy(JavaAccessPolicy accessPolicy) {
      this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
      return this;
    }

    /**
     * Configures the handler invoked when a script triggers a {@link JavaAccessDeniedException},
     * deciding whether the exception is thrown into the script or thrown out of the script.
     */
    public Builder accessDeniedHandler(JavaAccessDeniedHandler accessDeniedHandler) {
      this.accessDeniedHandler = Objects.requireNonNull(accessDeniedHandler, "accessDeniedHandler");
      return this;
    }

    public Script build() {
      JavaAccessDeniedHandler effectiveHandler =
          accessDeniedHandler != null ? accessDeniedHandler : accessPolicy::onAccessDenied;
      return new Script(
          scriptFilename,
          classLoader,
          moduleHandler,
          toRuntimeClassName,
          toPrettyClassName,
          toRuntimeFieldName,
          toRuntimeMethodNames,
          accessPolicy,
          effectiveHandler);
    }
  }

  public Script() {
    this(
        "<stdin>",
        ClassLoader.getSystemClassLoader(),
        new ModuleHandler() {},
        className -> className,
        className -> className,
        (clazz, fieldName) -> fieldName,
        (clazz, methodName) -> Set.of(methodName),
        JavaAccessPolicy.allowAll(),
        JavaAccessDeniedHandler.throwIntoScript());
  }

  private static final String MAIN_MODULE_NAME = "__main__";

  public Script(
      String scriptFilename,
      ClassLoader classLoader,
      ModuleHandler moduleHandler,
      java.util.function.Function<String, String> toRuntimeClassName,
      java.util.function.Function<String, String> toPrettyClassName,
      BiFunction<Class<?>, String, String> toRuntimeFieldName,
      BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames) {
    this(
        scriptFilename,
        classLoader,
        moduleHandler,
        toRuntimeClassName,
        toPrettyClassName,
        toRuntimeFieldName,
        toRuntimeMethodNames,
        JavaAccessPolicy.allowAll(),
        JavaAccessDeniedHandler.throwIntoScript());
  }

  private Script(
      String scriptFilename,
      ClassLoader classLoader,
      ModuleHandler moduleHandler,
      java.util.function.Function<String, String> toRuntimeClassName,
      java.util.function.Function<String, String> toPrettyClassName,
      BiFunction<Class<?>, String, String> toRuntimeFieldName,
      BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames,
      JavaAccessPolicy accessPolicy,
      JavaAccessDeniedHandler accessDeniedHandler) {
    this.classLoader = classLoader;
    this.moduleHandler = moduleHandler;
    this.accessDeniedHandler = Objects.requireNonNull(accessDeniedHandler, "accessDeniedHandler");
    this.symbolCache =
        new SymbolCache(
            toRuntimeClassName,
            toPrettyClassName,
            toRuntimeFieldName,
            toRuntimeMethodNames,
            accessPolicy);
    this.modulesByName.put(MAIN_MODULE_NAME, new Module(this, scriptFilename, MAIN_MODULE_NAME));
  }

  /** Returns the immutable {@link JavaAccessPolicy} configured for this script. */
  public JavaAccessPolicy accessPolicy() {
    return symbolCache.accessPolicy();
  }

  /** Returns the immutable {@link JavaAccessDeniedHandler} configured for this script. */
  public JavaAccessDeniedHandler accessDeniedHandler() {
    return accessDeniedHandler;
  }

  /** If non-null, called with values of expression statements in global context. Used in REPL. */
  public void setGlobalExpressionHandler(Consumer<Object> globalExpressionHandler) {
    this.globalExpressionHandler = globalExpressionHandler;
  }

  /**
   * Registers a listener outside the script to run when the script exits, passing the exit status.
   */
  public void atExit(Consumer<Integer> atExit) {
    if (externalAtExitListeners == null) {
      // Script has already exited.
      return;
    }
    externalAtExitListeners.add(atExit);
  }

  private record AtExitCallback(Function callback, Environment env, Object[] params) {
    public Object call() {
      return callback.call(env, params);
    }
  }

  // Registers a listener within the script to run when the script exits.
  void registerAtExit(AtExitCallback callback) {
    if (externalAtExitListeners == null) {
      // Script has already exited.
      return;
    }
    internalAtExitListeners.add(callback);
  }

  // Unregisters listeners previously registered with the same callback with registerAtExit.
  void unregisterAtExit(Function callback) {
    if (externalAtExitListeners == null) {
      // Script has already exited.
      return;
    }
    internalAtExitListeners.removeIf(cb -> cb.callback == callback);
  }

  /** Exits the script with a successful status (0). */
  public void exit() {
    exit(0);
  }

  /**
   * Exits the script with the given status.
   *
   * <p>Listeners registered from within the script via {@code __atexit_register__()} are run first
   * in reverse order from their registration, then all modules in the script are halted to prevent
   * them from executing further, then finally listeners registered from outside the script via
   * {@code Script::atExit} are run in reverse order from their registration.
   */
  public void exit(int status) {
    if (externalAtExitListeners == null) {
      // Script has already exited.
      return;
    }
    var atExitListenersReversed = externalAtExitListeners.reversed();
    externalAtExitListeners = null; // null indicates that the script has exited.

    for (var listener : internalAtExitListeners.reversed()) {
      try {
        listener.call();
      } catch (Exception e) {
        // TODO(maxuser): Log Pyjinn stacktrace, or at least the immediate caller.
        logger.log("Exception thrown in callback at exit: %s", e);
      }
    }

    try {
      // Don't iterate over modulesByFilename because it doesn't include __main__.
      for (var module : modulesByName.values()) {
        module.globals().halt();
      }
    } finally {
      for (var listener : atExitListenersReversed) {
        listener.accept(status);
      }
    }
  }

  public Module mainModule() {
    return modulesByName.get(MAIN_MODULE_NAME);
  }

  public void redirectStdout(Consumer<String> out) {
    this.stdout = out;
  }

  public void redirectStderr(Consumer<String> err) {
    this.stderr = err;
  }

  /** Sets a handler for when script functions are called after the enclosing script has exited. */
  public void setZombieCallbackHandler(ZombieCallbackHandler handler) {
    zombieCallbackHandler = handler;
  }

  public Script compile(JsonElement element) {
    compile(element, "<stdin>");
    return this;
  }

  public Script compile(JsonElement element, String scriptFilename) {
    mainModule().compile(element, scriptFilename);
    return this;
  }

  public Script exec() {
    mainModule().exec();
    return this;
  }

  public BoundFunction getFunction(String name) {
    return (BoundFunction) mainModule().globals.get(name);
  }

  private static class ScopeParseState {
    public static ScopeParseState createGlobalScope(LinkedHashSet<String> globalVariableNames) {
      return new ScopeParseState(globalVariableNames);
    }

    public static ScopeParseState createClassScope() {
      return new ScopeParseState(Type.CLASS);
    }

    public static ScopeParseState createFunctionScope() {
      return new ScopeParseState(Type.FUNCTION);
    }

    private ScopeParseState(LinkedHashSet<String> globalVariableNames) {
      type = Type.GLOBAL;
      variables = globalVariableNames;
    }

    private ScopeParseState(Type type) {
      this.type = type;
      variables = new LinkedHashSet<>();
    }

    enum Type {
      GLOBAL,
      FUNCTION,
      CLASS
    }

    public final Type type;

    public void defineVariable(String name) {
      if (type != Type.CLASS) {
        variables.add(name);
      }
    }

    // All variables encountered in this scope. Use computeInScopeVariableIndices to get the
    // indices of the variables that are specific to this scope.
    public final LinkedHashSet<String> variables;

    // The following fields are applicable only in function scope:
    public boolean hasYieldExpression = false;
    public final HashSet<String> globals = new HashSet<>();
    public final HashSet<String> nonlocals = new HashSet<>();

    /**
     * Returns a map of the variables that are specific to this scope to their indices.
     *
     * <p>Ignores global and nonlocal variables.
     */
    public Map<String, Integer> computeInScopeVariableIndices() {
      var map = new HashMap<String, Integer>();
      int nextIndex = 0;
      for (var variable : variables) {
        if (!globals.contains(variable) && !nonlocals.contains(variable)) {
          map.put(variable, nextIndex++);
        }
      }
      return map;
    }

    public List<String> computeInScopeVariableNames() {
      return new ArrayList<>(variables);
    }
  }

  public static class ParseException extends RuntimeException {
    public ParseException(String message) {
      super(message);
    }

    public ParseException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  public record JsonAstParser(
      Module module,
      String filename,
      ModuleHandler moduleHandler,
      ClassLoader classLoader,
      SymbolCache symbolCache,
      Deque<ScopeParseState> scopeParseStateStack) {

    public void parseGlobals(JsonElement element, GlobalContext globals) {
      String type = getType(element);
      switch (type) {
        case "Module":
          {
            for (var global : getBody(element)) {
              parseGlobals(global, globals);
            }
            return;
          }

        default:
          globals.addGlobalStatement(parseStatements(element));
          return;
      }
    }

    public Statement parseStatementBlock(JsonArray block) {
      if (block.size() == 1) {
        return parseStatements(block.get(0));
      } else {
        return new StatementBlock(
            getLineno(block),
            StreamSupport.stream(block.spliterator(), false)
                .map(elem -> parseStatements(elem))
                .toList());
      }
    }

    private Import parseImport(JsonElement element) {
      var importStatement =
          new Import(
              getLineno(element),
              StreamSupport.stream(getAttr(element, "names").getAsJsonArray().spliterator(), false)
                  .map(
                      e ->
                          new ImportName(
                              getAttr(e, "name").getAsString(),
                              Optional.ofNullable(getAttrOrJavaNull(e, "asname"))
                                  .map(a -> a.getAsString())))
                  .toList());
      moduleHandler.onParseImport(module, importStatement);
      return importStatement;
    }

    private ImportFrom parseImportFrom(JsonElement element) {
      var importStatement =
          new ImportFrom(
              getLineno(element),
              getAttr(element, "module").getAsString(),
              StreamSupport.stream(getAttr(element, "names").getAsJsonArray().spliterator(), false)
                  .map(
                      e ->
                          new ImportName(
                              getAttr(e, "name").getAsString(),
                              Optional.ofNullable(getAttrOrJavaNull(e, "asname"))
                                  .map(a -> a.getAsString())))
                  .toList());
      moduleHandler.onParseImport(module, importStatement);
      return importStatement;
    }

    private ClassDef parseClassDef(JsonElement element) {
      var identifier = new Identifier(getAttr(element, "name").getAsString());
      var basesAttr = getAttr(element, "bases");
      List<Expression> bases =
          (basesAttr == null || basesAttr.isJsonNull())
              ? List.of()
              : StreamSupport.stream(basesAttr.getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList();
      var keywordsAttr = getAttr(element, "keywords");
      if (keywordsAttr != null
          && !keywordsAttr.isJsonNull()
          && !keywordsAttr.getAsJsonArray().isEmpty()) {
        throw new IllegalArgumentException("Class definition keyword arguments are not supported");
      }
      scopeParseStateStack.push(ScopeParseState.createClassScope());
      try {
        var fields = new ArrayList<ClassFieldDef>();
        var methodDefs = new ArrayList<FunctionDef>();
        StreamSupport.stream(getBody(element).spliterator(), false)
            .forEach(
                elem -> {
                  var type = getType(elem);
                  switch (type) {
                    case "FunctionDef":
                      methodDefs.add(
                          parseFunctionDef(identifier.name(), elem, /* isAsync= */ false));
                      break;
                    case "AsyncFunctionDef":
                      methodDefs.add(
                          parseFunctionDef(identifier.name(), elem, /* isAsync= */ true));
                      break;
                    case "Assign":
                      fields.add(parseClassFieldDef(elem, true));
                      break;
                    case "AnnAssign":
                      fields.add(parseClassFieldDef(elem, false));
                      break;
                  }
                });
        return new ClassDef(
            getLineno(element), identifier, bases, getDecorators(element), fields, methodDefs);
      } finally {
        scopeParseStateStack.pop();
        defineVariables(identifier);
      }
    }

    private ClassFieldDef parseClassFieldDef(JsonElement element, boolean multipleTargets) {
      var target =
          multipleTargets
              ? getAttr(element, "targets").getAsJsonArray().get(0).getAsJsonObject()
              : getAttr(element, "target").getAsJsonObject();
      var value = getAttr(element, "value");
      return new ClassFieldDef(
          new Identifier(target.get("id").getAsString()),
          value == null || value.isJsonNull()
              ? Optional.empty()
              : Optional.of(parseExpression(value)));
    }

    private List<Decorator> getDecorators(JsonElement element) {
      var decorators = getAttr(element, "decorator_list");
      if (decorators == null || decorators.isJsonNull()) {
        return List.of();
      }
      return StreamSupport.stream(decorators.getAsJsonArray().spliterator(), false)
          .map(
              e -> {
                String type = getType(e);
                if ("Call".equals(type)) {
                  return Optional.of(
                      new Decorator(
                          getAttr(getAttr(e, "func"), "id").getAsString(),
                          getAttr(e, "keywords").getAsJsonArray().asList()));
                } else if ("Name".equals(type)) {
                  return Optional.of(new Decorator(getAttr(e, "id").getAsString(), List.of()));
                } else {
                  // TODO(maxuser): What other kinds of decorator expressions are there?
                  return Optional.<Decorator>empty();
                }
              })
          .filter(Optional::isPresent)
          .map(Optional::get)
          .toList();
    }

    private FunctionDef parseFunctionDef(
        String enclosingClassName, JsonElement element, boolean isAsync) {
      var functionName = getAttr(element, "name").getAsString();
      scopeParseStateStack.push(ScopeParseState.createFunctionScope());
      final FunctionDef functionDef;
      try {
        var body = parseStatementBlock(getBody(element));
        functionDef =
            parsePartialFunctionDef(enclosingClassName, functionName, element, body, isAsync);
      } finally {
        scopeParseStateStack.pop();
      }
      defineVariables(functionDef.identifier());
      return functionDef;
    }

    private FunctionDef parsePartialFunctionDef(
        String enclosingClassName,
        String functionName,
        JsonElement element,
        Statement body,
        boolean isAsync) {
      var decorators = getDecorators(element);
      var argsObject = getAttr(element, "args").getAsJsonObject();
      List<FunctionArg> args = parseFunctionArgs(getAttr(argsObject, "args").getAsJsonArray());

      var star = getAttr(argsObject, "vararg");
      Optional<FunctionArg> vararg =
          star == null || star.isJsonNull()
              ? Optional.empty()
              : Optional.of(
                  new FunctionArg(
                      new Identifier(getAttr(star.getAsJsonObject(), "arg").getAsString())));

      var doubleStar = getAttr(argsObject, "kwarg");
      Optional<FunctionArg> kwarg =
          doubleStar == null || doubleStar.isJsonNull()
              ? Optional.empty()
              : Optional.of(
                  new FunctionArg(
                      new Identifier(getAttr(doubleStar.getAsJsonObject(), "arg").getAsString())));

      List<Expression> defaults =
          Optional.ofNullable(getAttr(argsObject, "defaults"))
              .map(
                  d ->
                      StreamSupport.stream(d.getAsJsonArray().spliterator(), false)
                          .map(this::parseExpression)
                          .toList())
              .orElse(List.of());

      List<FunctionArg> keywordOnlyArgs =
          Optional.ofNullable(getAttr(argsObject, "kwonlyargs"))
              .map(
                  a ->
                      StreamSupport.stream(a.getAsJsonArray().spliterator(), false)
                          .map(
                              arg ->
                                  new FunctionArg(
                                      new Identifier(getAttr(arg, "arg").getAsString())))
                          .toList())
              .orElse(List.of());

      List<Expression> keywordDefaults =
          Optional.ofNullable(getAttr(argsObject, "kw_defaults"))
              .map(
                  d ->
                      StreamSupport.stream(d.getAsJsonArray().spliterator(), false)
                          .map(x -> x.isJsonNull() ? null : parseExpression(x))
                          .toList())
              .orElse(List.of());

      // TODO(maxuser): The function body was already parsed by the caller, so the body's local
      // variables have already been added to the scope parse state. The function args are added
      // now, giving them higher indices than the local variables in the body. That's unintuitive
      // and should be reversed by deferring the parsing of the function body until after the args
      // have been added to the scope parse state.
      var scopeParseState = scopeParseStateStack.peek();
      args.forEach(a -> scopeParseState.defineVariable(a.identifier().name()));
      vararg.ifPresent(a -> scopeParseState.defineVariable(a.identifier().name()));
      kwarg.ifPresent(a -> scopeParseState.defineVariable(a.identifier().name()));
      keywordOnlyArgs.forEach(a -> scopeParseState.defineVariable(a.identifier().name()));

      return new FunctionDef(
          getLineno(element),
          enclosingClassName,
          new Identifier(functionName),
          decorators,
          args,
          vararg,
          kwarg,
          defaults,
          keywordOnlyArgs,
          keywordDefaults,
          body,
          scopeParseState.globals,
          scopeParseState.nonlocals,
          scopeParseState.computeInScopeVariableIndices()::get,
          scopeParseState.computeInScopeVariableNames(),
          scopeParseState.hasYieldExpression,
          isAsync);
    }

    public Statement parseStatements(JsonElement element) {
      try {
        String type = getType(element);
        switch (type) {
          case "Import":
            return parseImport(element);

          case "ImportFrom":
            return parseImportFrom(element);

          case "ClassDef":
            return parseClassDef(element);

          case "FunctionDef":
            return parseFunctionDef("<>", element, /* isAsync= */ false);

          case "AsyncFunctionDef":
            return parseFunctionDef("<>", element, /* isAsync= */ true);

          case "AnnAssign":
            {
              Expression lhs = parseExpression(element.getAsJsonObject().get("target"));
              Expression rhs = parseExpression(getAttr(element, "value"));
              var assign = new Assignment(getLineno(element), lhs, rhs);
              defineVariables(assign.lhs());
              return assign;
            }

          case "Assign":
            {
              Expression lhs = parseExpression(getTargets(element).get(0));
              Expression rhs = parseExpression(getAttr(element, "value"));
              var assign = new Assignment(getLineno(element), lhs, rhs);
              defineVariables(assign.lhs());
              return assign;
            }

          case "AugAssign":
            {
              Expression lhs = parseExpression(getTarget(element));
              Expression rhs = parseExpression(getAttr(element, "value"));
              String opName = getType(getAttr(element, "op"));
              final AugmentedAssignment.Op op;
              switch (opName) {
                case "Add":
                  op = AugmentedAssignment.Op.ADD_EQ;
                  break;
                case "Sub":
                  op = AugmentedAssignment.Op.SUB_EQ;
                  break;
                case "Mult":
                  op = AugmentedAssignment.Op.MULT_EQ;
                  break;
                case "Div":
                  op = AugmentedAssignment.Op.DIV_EQ;
                  break;
                default:
                  throw new IllegalArgumentException(
                      "Unsupported type of augmented assignment: " + opName);
              }
              switch (lhs) {
                case Identifier id:
                  return new AugmentedAssignment(getLineno(element), lhs, op, rhs);
                case ArrayIndex index:
                  return new AugmentedAssignment(getLineno(element), lhs, op, rhs);
                case FieldAccess access:
                  return new AugmentedAssignment(getLineno(element), lhs, op, rhs);
                default:
                  throw new IllegalArgumentException(
                      String.format(
                          "Unsupported expression type for lhs of assignment: `%s` (%s)",
                          lhs, lhs.getClass().getSimpleName()));
              }
            }

          case "Delete":
            return new Deletion(
                getLineno(element),
                StreamSupport.stream(getTargets(element).spliterator(), false)
                    .map(this::parseExpression)
                    .toList());

          case "Global":
            {
              List<String> names =
                  StreamSupport.stream(
                          getAttr(element, "names").getAsJsonArray().spliterator(), false)
                      .map(name -> name.getAsString())
                      .toList();
              if (!scopeParseStateStack.isEmpty()) {
                scopeParseStateStack.peek().globals.addAll(names);
              }
              return new GlobalVarDecl(getLineno(element), names);
            }

          case "Nonlocal":
            {
              List<String> names =
                  StreamSupport.stream(
                          getAttr(element, "names").getAsJsonArray().spliterator(), false)
                      .map(name -> name.getAsString())
                      .toList();
              if (!scopeParseStateStack.isEmpty()) {
                scopeParseStateStack.peek().nonlocals.addAll(names);
              }
              return new NonlocalVarDecl(getLineno(element), names);
            }

          case "Expr":
            return parseExpression(getAttr(element, "value"));

          case "If":
            {
              var elseElement = getAttr(element, "orelse").getAsJsonArray();
              return new IfBlock(
                  getLineno(element),
                  parseExpression(getAttr(element, "test")),
                  parseStatementBlock(getBody(element)),
                  elseElement.isEmpty()
                      ? Optional.empty()
                      : Optional.of(parseStatementBlock(elseElement)));
            }

          case "For":
            {
              var elseElement = getAttr(element, "orelse").getAsJsonArray();
              var forBlock =
                  new ForBlock(
                      getLineno(element),
                      parseExpression(getAttr(element, "target")),
                      parseExpression(getAttr(element, "iter")),
                      parseStatementBlock(getBody(element)),
                      elseElement.isEmpty()
                          ? Optional.empty()
                          : Optional.of(parseStatementBlock(elseElement)));
              defineVariables(forBlock.vars());
              return forBlock;
            }

          case "While":
            {
              var elseElement = getAttr(element, "orelse").getAsJsonArray();
              return new WhileBlock(
                  getLineno(element),
                  parseExpression(getAttr(element, "test")),
                  parseStatementBlock(getBody(element)),
                  elseElement.isEmpty()
                      ? Optional.empty()
                      : Optional.of(parseStatementBlock(elseElement)));
            }

          case "Pass":
            return new Pass();

          case "Break":
            return new Break();

          case "Continue":
            return new Continue();

          case "Try":
            {
              JsonArray finalBody = getAttr(element, "finalbody").getAsJsonArray();
              return new TryBlock(
                  getLineno(element),
                  parseStatementBlock(getBody(element)),
                  StreamSupport.stream(
                          getAttr(element, "handlers").getAsJsonArray().spliterator(), false)
                      .map(this::parseExceptionHandler)
                      .toList(),
                  finalBody.isEmpty()
                      ? Optional.empty()
                      : Optional.of(parseStatementBlock(finalBody)));
            }

          case "With":
            {
              var itemsArray = getAttr(element, "items").getAsJsonArray();
              var items = new ArrayList<WithItem>(itemsArray.size());
              for (var itemElement : itemsArray) {
                var contextExpr = parseExpression(getAttr(itemElement, "context_expr"));
                var optionalVarsElement = getAttr(itemElement, "optional_vars");
                Optional<Expression> optionalVars;
                if (optionalVarsElement.isJsonNull()) {
                  optionalVars = Optional.empty();
                } else {
                  var target = parseExpression(optionalVarsElement);
                  defineVariables(target);
                  optionalVars = Optional.of(target);
                }
                items.add(new WithItem(contextExpr, optionalVars));
              }
              return new WithBlock(
                  filename, getLineno(element), items, parseStatementBlock(getBody(element)));
            }

          case "Match":
            {
              var subject = parseExpression(getAttr(element, "subject"));
              var casesArray = getAttr(element, "cases").getAsJsonArray();
              var cases = new ArrayList<MatchCase>(casesArray.size());
              for (var caseElement : casesArray) {
                cases.add(parseMatchCase(caseElement));
              }
              return new MatchBlock(getLineno(element), subject, cases);
            }

          case "Raise":
            return new RaiseStatement(getLineno(element), parseExpression(getAttr(element, "exc")));

          case "Return":
            {
              if (scopeParseStateStack.peek().type != ScopeParseState.Type.FUNCTION) {
                throw new ParseException(
                    "%s:%s: 'return' outside function".formatted(filename, getLineno(element)));
              }
              var returnValue = getAttr(element, "value");
              if (returnValue.isJsonNull()) {
                // No return value. This differs from `return None` in terms of the AST, but the two
                // evaluate the same.
                return new ReturnStatement(getLineno(element), null);
              } else {
                return new ReturnStatement(getLineno(element), parseExpression(returnValue));
              }
            }
        }
      } catch (ParseException e) {
        throw e;
      } catch (Exception e) {
        throw new ParseException(
            "Syntax error in %s, line %s:\n%s"
                .formatted(filename, getAttr(element, "lineno"), element),
            e);
      }
      throw new IllegalArgumentException("Unknown statement type: " + element.toString());
    }

    private void defineVariables(Expression variable) {
      var scopeParseState = scopeParseStateStack.peek();
      // Define variables only within global and function scopes, but not class scope.
      if (scopeParseState.type != ScopeParseState.Type.CLASS) {
        if (variable instanceof Identifier identifier) {
          scopeParseState.defineVariable(identifier.name());
        } else if (variable instanceof TupleLiteral tuple) {
          for (var elem : tuple.elements()) {
            // TODO(maxuser): Support destructuring assignment more than one level of identifiers
            // deep.
            if (elem instanceof Identifier identifier) {
              scopeParseState.defineVariable(identifier.name());
            }
          }
        }
      }
    }

    private int getLineno(JsonElement element) {
      if (element.isJsonObject()) {
        var obj = element.getAsJsonObject();
        final String LINENO = "lineno";
        if (obj.has(LINENO)) {
          return obj.get(LINENO).getAsNumber().intValue();
        }
      }
      return -1;
    }

    private ExceptionHandler parseExceptionHandler(JsonElement element) {
      var type = getAttr(element, "type");
      var name = getAttr(element, "name");
      var exceptionHandler =
          new ExceptionHandler(
              type.isJsonNull()
                  ? Optional.empty()
                  : Optional.of(parseExpression(getAttr(element, "type"))),
              name.isJsonNull()
                  ? Optional.empty()
                  : Optional.of(new Identifier(getAttr(element, "name").getAsString())),
              parseStatementBlock(getBody(element)));
      if (exceptionHandler.exceptionVariable.isPresent()) {
        scopeParseStateStack.peek().defineVariable(exceptionHandler.exceptionVariable.get().name());
      }
      return exceptionHandler;
    }

    private MatchCase parseMatchCase(JsonElement element) {
      var pattern = parsePattern(getAttr(element, "pattern"));
      var boundNames = validateAndCollectPatternBindings(pattern);
      var scopeParseState = scopeParseStateStack.peek();
      for (var name : boundNames) {
        scopeParseState.defineVariable(name);
      }
      var guardElem = getAttr(element, "guard");
      Optional<Expression> guard =
          (guardElem == null || guardElem.isJsonNull())
              ? Optional.empty()
              : Optional.of(parseExpression(guardElem));
      var body = parseStatementBlock(getBody(element));
      return new MatchCase(pattern, guard, body);
    }

    private MatchPattern parsePattern(JsonElement element) {
      String type = getType(element);
      int lineno = getLineno(element);
      switch (type) {
        case "MatchValue":
          {
            var value = parseExpression(getAttr(element, "value"));
            if (value instanceof FormattedString) {
              throw new ParseException(
                  "%s:%d: f-strings are not allowed in match patterns".formatted(filename, lineno));
            }
            return new MatchValue(lineno, value);
          }

        case "MatchSingleton":
          {
            var valueElem = getAttr(element, "value");
            final Object value;
            if (valueElem.isJsonNull()) {
              value = null;
            } else {
              value = valueElem.getAsBoolean();
            }
            return new MatchSingleton(lineno, value);
          }

        case "MatchAs":
          {
            var subElem = getAttr(element, "pattern");
            Optional<MatchPattern> subPattern =
                (subElem == null || subElem.isJsonNull())
                    ? Optional.empty()
                    : Optional.of(parsePattern(subElem));
            var nameElem = getAttr(element, "name");
            Optional<String> name =
                (nameElem == null || nameElem.isJsonNull())
                    ? Optional.empty()
                    : Optional.of(nameElem.getAsString());
            return new MatchAs(lineno, subPattern, name);
          }

        case "MatchOr":
          {
            var patternsArray = getAttr(element, "patterns").getAsJsonArray();
            var patterns = new ArrayList<MatchPattern>(patternsArray.size());
            for (var p : patternsArray) {
              patterns.add(parsePattern(p));
            }
            return new MatchOr(lineno, patterns);
          }

        default:
          throw new ParseException(
              "%s:%d: Pattern type not supported yet: %s".formatted(filename, lineno, type));
      }
    }

    private boolean isIrrefutablePattern(MatchPattern pattern) {
      return switch (pattern) {
        case MatchAs matchAs ->
            matchAs.pattern().isEmpty() || isIrrefutablePattern(matchAs.pattern().get());
        case MatchOr matchOr -> matchOr.patterns().stream().anyMatch(this::isIrrefutablePattern);
        case MatchValue ignored -> false;
        case MatchSingleton ignored -> false;
      };
    }

    private Set<String> validateAndCollectPatternBindings(MatchPattern pattern) {
      return switch (pattern) {
        case MatchValue ignored -> Set.of();
        case MatchSingleton ignored -> Set.of();
        case MatchAs matchAs -> {
          var names = new LinkedHashSet<String>();
          if (matchAs.pattern().isPresent()) {
            names.addAll(validateAndCollectPatternBindings(matchAs.pattern().get()));
          }
          if (matchAs.name().isPresent()) {
            String name = matchAs.name().get();
            if (!names.add(name)) {
              throw new ParseException(
                  "%s:%d: multiple assignments to name '%s' in pattern"
                      .formatted(filename, matchAs.lineno(), name));
            }
          }
          yield names;
        }
        case MatchOr matchOr -> {
          Set<String> expectedNames = null;
          var patterns = matchOr.patterns();
          for (int i = 0; i < patterns.size(); ++i) {
            var branch = patterns.get(i);
            if (i < patterns.size() - 1 && isIrrefutablePattern(branch)) {
              String kind =
                  (branch instanceof MatchAs ma && ma.name().isPresent())
                      ? "name capture '%s'".formatted(ma.name().get())
                      : "wildcard";
              throw new ParseException(
                  "%s:%d: %s makes remaining patterns unreachable"
                      .formatted(filename, branch.lineno(), kind));
            }
            var branchNames = validateAndCollectPatternBindings(branch);
            if (expectedNames == null) {
              expectedNames = branchNames;
            } else if (!expectedNames.equals(branchNames)) {
              throw new ParseException(
                  "%s:%d: alternative patterns bind different names"
                      .formatted(filename, matchOr.lineno()));
            }
          }
          yield expectedNames == null ? Set.of() : expectedNames;
        }
      };
    }

    private List<FunctionArg> parseFunctionArgs(JsonArray args) {
      return StreamSupport.stream(args.spliterator(), false)
          .map(
              arg ->
                  new FunctionArg(
                      new Identifier(getAttr(arg.getAsJsonObject(), "arg").getAsString())))
          .toList();
    }

    private enum ParseContext {
      // Default context. Attributes parsed within NONE context are field accesses: foo.member
      NONE,

      // Attributes parsed within CALLER context are method bindings: foo.method(...)
      CALLER,
    }

    public Expression parseExpression(JsonElement element) {
      return parseExpressionWithContext(element, ParseContext.NONE);
    }

    private Expression parseExpressionWithContext(JsonElement element, ParseContext parseContext) {
      String type = getType(element);
      switch (type) {
        case "UnaryOp":
          return new UnaryOp(
              UnaryOp.parse(getType(getAttr(element, "op"))),
              parseExpression(getAttr(element, "operand")));

        case "BinOp":
          return new BinaryOp(
              parseExpression(getAttr(element, "left")),
              BinaryOp.parse(getType(getAttr(element, "op"))),
              parseExpression(getAttr(element, "right")));

        case "Compare":
          return new Comparison(
              parseExpression(getAttr(element, "left")),
              Comparison.parse(getType(getAttr(element, "ops").getAsJsonArray().get(0))),
              parseExpression(getAttr(element, "comparators").getAsJsonArray().get(0)));

        case "BoolOp":
          return new BoolOp(
              BoolOp.parse(getType(getAttr(element, "op"))),
              StreamSupport.stream(getAttr(element, "values").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "Name":
          {
            Identifier id = getId(element);
            if (id.name().equals("JavaClass")) {
              return new JavaClassKeyword();
            } else if (id.name().equals("__context__")) {
              return new ContextIdentifier();
            } else {
              return id;
            }
          }

        case "Starred":
          return new StarredExpression(parseExpression(getAttr(element, "value")));

        case "Constant":
          return ConstantExpression.parse(
              getAttr(element, "typename").getAsString(), getAttr(element, "value"));

        case "Call":
          {
            var func = parseExpressionWithContext(getAttr(element, "func"), ParseContext.CALLER);
            var args = getAttr(element, "args").getAsJsonArray();
            Optional<JsonArray> keywords =
                Optional.ofNullable(getAttr(element, "keywords")).map(JsonElement::getAsJsonArray);
            if (func instanceof JavaClassKeyword) {
              if (args.size() != 1) {
                throw new IllegalArgumentException(
                    "Expected exactly one argument to JavaClass but got " + args.size());
              }
              var arg = parseExpression(args.get(0));
              if (arg instanceof ConstantExpression constExpr
                  && constExpr.value() instanceof String constString) {
                return new JavaClassCall(constString, symbolCache, classLoader);
              } else {
                throw new IllegalArgumentException(
                    String.format(
                        "Expected JavaClass argument to be a string literal but got %s (%s)",
                        arg, args.get(0)));
              }
            } else {
              return new FunctionCall(
                  filename,
                  getLineno(element),
                  func,
                  StreamSupport.stream(args.spliterator(), false)
                      .map(this::parseExpression)
                      .toList(),
                  keywords
                      .map(
                          k ->
                              StreamSupport.stream(k.spliterator(), false)
                                  .map(this::parseKeyword)
                                  .toList())
                      .orElse(List.of()));
            }
          }

        case "Attribute":
          {
            var object = parseExpression(getAttr(element, "value"));
            var attr = new Identifier(getAttr(element, "attr").getAsString());
            if (parseContext == ParseContext.CALLER) {
              return new BoundMethodExpression(object, attr, symbolCache);
            } else {
              return new FieldAccess(object, attr, symbolCache);
            }
          }

        case "Subscript":
          return new ArrayIndex(
              parseExpression(getAttr(element, "value")),
              parseSliceExpression(getAttr(element, "slice")));

        case "IfExp":
          return new IfExpression(
              parseExpression(getAttr(element, "test")),
              parseExpression(getAttr(element, "body")),
              parseExpression(getAttr(element, "orelse")));

        case "ListComp":
          {
            var generator = getAttr(element, "generators").getAsJsonArray().get(0);
            var generatorType = getType(generator);
            if (!generatorType.equals("comprehension")) {
              throw new IllegalArgumentException(
                  "Unsupported expression type in list comprehension: " + generatorType);
            }
            return new ListComprehension(
                parseExpression(getAttr(element, "elt")),
                parseExpression(getAttr(generator, "target")),
                parseExpression(getAttr(generator, "iter")),
                StreamSupport.stream(
                        getAttr(generator, "ifs").getAsJsonArray().spliterator(), false)
                    .map(this::parseExpression)
                    .toList());
          }

        case "Tuple":
          return new TupleLiteral(
              StreamSupport.stream(getAttr(element, "elts").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "List":
          return new ListLiteral(
              StreamSupport.stream(getAttr(element, "elts").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "Set":
          return new SetLiteral(
              StreamSupport.stream(getAttr(element, "elts").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "Dict":
          return new DictLiteral(
              StreamSupport.stream(getAttr(element, "keys").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList(),
              StreamSupport.stream(getAttr(element, "values").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "Lambda":
          {
            int lineno = getLineno(element);
            final Expression body;
            try {
              scopeParseStateStack.push(ScopeParseState.createFunctionScope());
              body = parseExpression(getAttr(element, "body"));
              return new Lambda(
                  parsePartialFunctionDef(
                      /* enclosingClassName= */ "<>",
                      /* functionName= */ "",
                      element,
                      new ReturnStatement(lineno, body),
                      /* isAsync= */ false));
            } finally {
              scopeParseStateStack.pop();
            }
          }

        case "JoinedStr":
          return new FormattedString(
              StreamSupport.stream(getAttr(element, "values").getAsJsonArray().spliterator(), false)
                  .map(this::parseExpression)
                  .toList());

        case "FormattedValue":
          {
            Optional<String> formatString = Optional.empty();
            var formatSpecJson = getAttr(element, "format_spec");
            if (formatSpecJson != null
                && !formatSpecJson.isJsonNull()
                && getType(formatSpecJson).equals("JoinedStr")) {
              var formatSpecValues = getAttr(formatSpecJson, "values");
              if (formatSpecValues != null && formatSpecValues.isJsonArray()) {
                var valuesArray = formatSpecValues.getAsJsonArray();
                if (!valuesArray.isEmpty()) {
                  var value = valuesArray.get(0);
                  if (getType(value).equals("Constant")
                      && getAttr(value, "typename").getAsString().equals("str")) {
                    formatString = Optional.of(getAttr(value, "value").getAsString());
                  }
                }
              }
            }
            return new FormattedValue(parseExpression(getAttr(element, "value")), formatString);
          }

        case "NamedExpr":
          {
            var identifier = getId(getAttr(element, "target"));
            defineVariables(identifier);
            return new WalrusExpression(identifier, parseExpression(getAttr(element, "value")));
          }

        case "Await":
          {
            return new AwaitExpression(parseExpression(getAttr(element, "value")));
          }

        case "Yield":
          {
            var scopeParseState = scopeParseStateStack.peek();
            if (scopeParseState.type != ScopeParseState.Type.FUNCTION) {
              throw new ParseException(
                  "%s:%s: 'yield' outside function".formatted(filename, getLineno(element)));
            }
            scopeParseState.hasYieldExpression = true;
            return new YieldExpression(parseExpression(getAttr(element, "value")));
          }

        case "YieldFrom":
          {
            var scopeParseState = scopeParseStateStack.peek();
            if (scopeParseState.type != ScopeParseState.Type.FUNCTION) {
              throw new ParseException(
                  "%s:%s: 'yield from' outside function".formatted(filename, getLineno(element)));
            }
            scopeParseState.hasYieldExpression = true;
            return new YieldFromExpression(parseExpression(getAttr(element, "value")));
          }
      }
      throw new IllegalArgumentException("Unknown expression type: " + element.toString());
    }

    private KeywordArg parseKeyword(JsonElement element) {
      String type = getType(element);
      if (!"keyword".equals(type)) {
        throw new IllegalArgumentException(
            "Expected function call arg of type \"keyword\" but got: " + type);
      }
      var arg = getAttr(element, "arg");
      var value = getAttr(element, "value");
      return new KeywordArg(arg.isJsonNull() ? null : arg.getAsString(), parseExpression(value));
    }

    private Expression parseSliceExpression(JsonElement element) {
      if ("Slice".equals(getType(element))) {
        var lower = getAttr(element, "lower");
        var upper = getAttr(element, "upper");
        var step = getAttr(element, "step");
        return new SliceExpression(
            lower.isJsonNull() ? Optional.empty() : Optional.of(parseExpression(lower)),
            upper.isJsonNull() ? Optional.empty() : Optional.of(parseExpression(upper)),
            step.isJsonNull() ? Optional.empty() : Optional.of(parseExpression(step)));
      } else {
        return parseExpression(element);
      }
    }

    private static String getType(JsonElement element) {
      return element.getAsJsonObject().get("type").getAsString();
    }

    private static JsonObject getTarget(JsonElement element) {
      return element.getAsJsonObject().get("target").getAsJsonObject();
    }

    private static JsonArray getTargets(JsonElement element) {
      return element.getAsJsonObject().get("targets").getAsJsonArray();
    }

    private static JsonElement getAttr(JsonElement element, String attr) {
      return element.getAsJsonObject().get(attr);
    }

    private static JsonElement getAttrOrJavaNull(JsonElement element, String attr) {
      var result = element.getAsJsonObject().get(attr);
      return result.isJsonNull() ? null : result;
    }

    private static Identifier getId(JsonElement element) {
      return new Identifier(element.getAsJsonObject().get("id").getAsString());
    }

    private static JsonArray getBody(JsonElement element) {
      return element.getAsJsonObject().get("body").getAsJsonArray();
    }
  }

  public interface Statement {
    default int lineno() {
      return -1;
    }
  }

  public static boolean convertToBool(Object value) {
    if (value == null) {
      return false;
    } else if (value instanceof Boolean bool) {
      return bool;
    } else if (value instanceof Optional<?> optional) {
      return optional.isPresent();
    } else if (value instanceof String str) {
      return !str.isEmpty() && !str.equals("False");
    } else if (value.getClass().isArray()) {
      return Array.getLength(value) > 0;
    } else if (value instanceof Lengthable lengthable) {
      return lengthable.__len__() != 0;
    } else if (value instanceof Collection<?> collection) {
      return !collection.isEmpty();
    } else if (value instanceof Map<?, ?> map) {
      return !map.isEmpty();
    } else if (value instanceof Number number) {
      return number.doubleValue() != 0.;
    } else {
      return true;
    }
  }

  public record Decorator(String name, List<JsonElement> keywords) {}

  public record BoundFunction(
      FunctionDef functionDef,
      Context enclosingContext,
      List<Object> defaults,
      List<Object> keywordDefaults,
      Code code,
      PyjClassContainer
          definingClass, // Non-null for methods defined in a class body (for super()).
      Integer superSelfIndex, // Precomputed index of first arg in code (for zero-arg super()).
      AtomicInteger zombieCounter)
      implements Function {
    public BoundFunction(
        FunctionDef function,
        Context enclosingContext,
        List<Object> defaults,
        List<Object> keywordDefaults,
        Code code) {
      this(
          function,
          enclosingContext,
          defaults,
          keywordDefaults,
          code,
          /* definingClass= */ null,
          /* superSelfIndex= */ null,
          new AtomicInteger());
    }

    public BoundFunction(
        FunctionDef function,
        Context enclosingContext,
        List<Object> defaults,
        List<Object> keywordDefaults,
        Code code,
        PyjClassContainer definingClass) {
      this(
          function,
          enclosingContext,
          defaults,
          keywordDefaults,
          code,
          definingClass,
          definingClass != null && !function.args().isEmpty()
              ? code.variableNameToIndex.apply(function.args().get(0).identifier().name())
              : null,
          new AtomicInteger());
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (isHalted()) {
        return null;
      }

      logger.log(
          "Starting executing function %s() in virtual machine loop",
          functionDef.identifier().name());

      // Virtual machine instruction execution.
      var callingContext = (Context) env;
      int savedIp = callingContext.ip;
      var context =
          Instruction.FunctionCall.executeCompiledFunction(
              functionDef.enclosingClassName(), functionDef.lineno(), callingContext, this, params);

      int numInstructions = 0;
      var vm = VirtualMachine.getInstance();
      while (context != callingContext && vm.hasMoreInstructions(context)) {
        context = vm.executeNextInstruction(context);
        ++numInstructions;
      }
      if (context == callingContext) {
        logger.log(
            "Finished executing function %s() in virtual machine loop for %d instructions",
            functionDef.identifier().name(), numInstructions);

        // Restore caller's IP since FunctionReturn (or executeCompiledFunction) incremented it,
        // whereas this nested call was invoked from Java rather than directly by a VM instruction.
        callingContext.ip = savedIp;

        // Return value was pushed onto the calling context's data stack by FunctionReturn
        // instruction executed within the local context created within executeCompiledFunction().
        return callingContext.popData();
      } else {
        throw new IllegalStateException("Unexpected context returning from function " + this);
      }
    }

    boolean isHalted() {
      if (enclosingContext.env().halted()) {
        // TODO(maxuser): Clear function's internal state to avoid memory leak of the entire script.
        var script = enclosingContext.env().script();
        script.zombieCallbackHandler.handle(
            script.mainModule().filename(),
            "function '%s'".formatted(functionDef.identifier().name()),
            zombieCounter.incrementAndGet());
        return true;
      } else {
        return false;
      }
    }

    Context initLocalContext(Context callingContext, Object[] params, boolean isCtor) {
      var localContext =
          enclosingContext.createLocalContext(
              callingContext,
              functionDef.enclosingClassName,
              functionDef.identifier.name(),
              code,
              /* isGenerator= */ functionDef.hasYieldExpression() || functionDef.isAsync());

      if (isCtor) {
        if (params.length == 0) {
          throw new IllegalArgumentException(
              "Constructor %s should take at least one parameter, but %d were given"
                  .formatted(functionDef.identifier().name(), params.length));
        }
        if (params[0] == null) {
          throw new IllegalArgumentException(
              "First param to %s (constructor) is None".formatted(functionDef.identifier().name()));
        }
        localContext.ctorResult = params[0];
      }

      final List<FunctionArg> args = functionDef.args;
      int numParams = params.length;
      KeywordArgs kwargs =
          (numParams > 0 && params[numParams - 1] instanceof KeywordArgs k) ? k : null;
      if (kwargs != null) {
        --numParams; // Ignore the final arg when it's kwargs.
      }

      if ((functionDef.vararg().isEmpty()
              || functionDef.vararg().get().identifier().name().isEmpty())
          && numParams > args.size()) {
        throw new IllegalArgumentException(
            "Too many positional args passed to %s(); expected %s but got %s"
                .formatted(functionDef.identifier, functionDef.args().size(), numParams));
      }

      Set<String> assignedArgs = new HashSet<String>();
      Set<String> unassignedArgs = args.stream().map(a -> a.identifier().name()).collect(toSet());
      unassignedArgs.addAll(
          functionDef.keywordOnlyArgs().stream().map(a -> a.identifier().name()).toList());

      // Assign additional args to vararg if there is one.
      if (functionDef.vararg().isPresent()) {
        if (numParams < args.size()) {
          throw new IllegalArgumentException(
              "%s() missing %d required positional argument%s"
                  .formatted(
                      functionDef.identifier,
                      args.size() - numParams,
                      (args.size() - numParams) == 1 ? "" : "s"));
        }
        var vararg = new Object[numParams - args.size()];
        for (int i = args.size(); i < numParams; ++i) {
          vararg[i - args.size()] = params[i];
        }
        localContext.set(functionDef.vararg().get().identifier().name(), new PyjTuple(vararg));
        numParams = args.size();
      }

      // Assign positional args.
      for (int i = 0; i < numParams; ++i) {
        var arg = args.get(i);
        var argValue = params[i];
        String name = arg.identifier().name();
        assignedArgs.add(name);
        unassignedArgs.remove(name);
        localContext.set(name, argValue);
      }

      PyjDict kwarg = null; // Populated if there's a **-prefixed arg.
      if (functionDef.kwarg().isPresent()) {
        kwarg = new PyjDict();
        String kwargName = functionDef.kwarg().get().identifier().name();
        localContext.set(kwargName, kwarg);
      }

      // Assign kwargs.
      if (kwargs != null) {
        for (var entry : kwargs.entrySet()) {
          var name = entry.getKey();
          if (assignedArgs.contains(name)) {
            throw new IllegalArgumentException(
                "%s() got multiple values for argument '%s'"
                    .formatted(functionDef.identifier.name(), name));
          }
          if (unassignedArgs.contains(name)) {
            assignedArgs.add(name);
            unassignedArgs.remove(name);
            localContext.set(name, entry.getValue());
          } else {
            if (kwarg != null) {
              kwarg.__setitem__(name, entry.getValue());
            } else {
              FunctionArg matchingArg = null;
              for (var arg : functionDef.keywordOnlyArgs()) {
                if (arg.identifier().name().equals(name)) {
                  matchingArg = arg;
                  localContext.set(name, entry.getValue());
                  assignedArgs.add(name);
                  unassignedArgs.remove(name);
                  break;
                }
              }
              if (matchingArg == null) {
                throw new IllegalArgumentException(
                    "%s() got an unexpected keyword argument '%s'"
                        .formatted(functionDef.identifier.name(), name));
              }
            }
          }
        }
      }

      // Assign default values to unassigned positional args.
      int defaultsOffset = args.size() - defaults.size();
      for (int i = 0; i < defaults.size(); ++i) {
        String name = args.get(i + defaultsOffset).identifier().name();
        if (unassignedArgs.contains(name)) {
          assignedArgs.add(name);
          unassignedArgs.remove(name);
          localContext.set(name, defaults.get(i));
        }
      }

      // Assign default values to unassigned keyword-only args.
      for (int i = 0; i < keywordDefaults.size(); ++i) {
        String name = functionDef.keywordOnlyArgs().get(i).identifier().name();
        Object value = keywordDefaults.get(i);
        if (value != FunctionDef.NO_KEYWORD_DEFAULT && unassignedArgs.contains(name)) {
          assignedArgs.add(name);
          unassignedArgs.remove(name);
          localContext.set(name, value);
        }
      }

      // Verify that all args are assigned.
      if (!unassignedArgs.isEmpty()) {
        throw new IllegalArgumentException(
            "%s() missing %d required argument(s): %s"
                .formatted(functionDef.identifier.name(), unassignedArgs.size(), unassignedArgs));
      }
      if (definingClass != null && superSelfIndex != null) {
        localContext.superThisClass = definingClass;
        localContext.superSelfContext = localContext;
        localContext.superSelfIndex = superSelfIndex;
      } else if ("<listcomp>".equals(functionDef.identifier().name())) {
        localContext.superThisClass = enclosingContext.superThisClass;
        localContext.superSelfContext = enclosingContext.superSelfContext;
        localContext.superSelfIndex = enclosingContext.superSelfIndex;
      }
      return localContext;
    }

    @Override
    public String toString() {
      return "<function %s at 0x%x>".formatted(functionDef.identifier().name(), hashCode());
    }
  }

  public record UserClassCtor(PyjClassContainer type) implements Function {
    @Override
    public Object call(Environment env, Object... params) {
      var pyjClass = type.get();
      var self = new PyjObject(pyjClass);
      var initMember = pyjClass.lookupMember("__init__");
      if (initMember == null) {
        Function.expectNumParams(params, 0, pyjClass.name + ".__init__");
        return self;
      }
      Object result = invokeInitMember(env, pyjClass, self, initMember, params);
      if (result != null) {
        throw new IllegalArgumentException(
            "%s.__init__() should return None, not '%s'"
                .formatted(pyjClass.name, getSimpleTypeName(result)));
      }
      return self;
    }

    static Object invokeInitMember(
        Environment env,
        PyjClass pyjClass,
        PyjObject self,
        PyjClass.MemberLookup initMember,
        Object[] params) {
      if (initMember instanceof PyjClass.MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
        Object[] ctorParams = new Object[params.length + 1];
        ctorParams[0] = self;
        System.arraycopy(params, 0, ctorParams, 1, params.length);
        return fn.call(env, ctorParams);
      } else if (initMember instanceof PyjClass.MemberLookup.ClassMethod(var fn, var unusedOwner)) {
        Object[] ctorParams = new Object[params.length + 1];
        ctorParams[0] = pyjClass;
        System.arraycopy(params, 0, ctorParams, 1, params.length);
        return fn.call(env, ctorParams);
      } else if (initMember
          instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
        return fn.call(env, params);
      } else if (initMember instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
        if (value instanceof Function fn) {
          return fn.call(env, params);
        }
        throw new IllegalArgumentException(
            "'%s' object is not callable".formatted(getSimpleTypeName(value)));
      }
      throw new IllegalStateException("Unexpected member lookup: " + initMember);
    }
  }

  private Module importModule(String name) throws Exception {
    Module module;

    // First try to find the module by the name in the import statement.
    module = modulesByName.get(name);
    if (module != null) {
      return module;
    }

    // Get the file location of the requested modile.
    Path modulePath = moduleHandler.getModulePath(name);
    if (!Files.exists(modulePath)) {
      throw new IllegalArgumentException("No module named '%s' at %s".formatted(name, modulePath));
    }

    // Next try to find the module by its filename.
    String moduleFilename = modulePath.toString();
    module = modulesByFilename.get(moduleFilename);
    if (module != null) {
      return module;
    }

    // Couldn't find the cached module, so create it.
    String scriptCode = Files.readString(modulePath);
    JsonElement scriptAst = PyjinnParser.parse(moduleFilename, scriptCode);
    module = new Module(this, moduleFilename, filenameToModuleName(moduleFilename));
    module.compile(scriptAst, moduleFilename);
    modulesByName.put(name, module);
    modulesByFilename.put(moduleFilename, module);

    module.exec();
    return module;
  }

  public static String filenameToModuleName(String filename) {
    // Remove the ".py" extension
    String moduleName = filename;
    if (moduleName.endsWith(".py")) {
      moduleName = moduleName.substring(0, moduleName.length() - 3); // -3 for ".py"
    }

    // Replace file separators ('/' or '\') with dots
    String platformSeparator = System.getProperty("file.separator");
    moduleName = moduleName.replace(platformSeparator, ".");

    return moduleName;
  }

  public record ImportName(String name, Optional<String> alias) {
    public String importedName() {
      return alias.orElse(name);
    }
  }

  public record Import(int lineno, List<ImportName> modules) implements Statement {
    public void exec(Context context) {
      try {
        var script = context.globals.script();
        for (var importModule : modules) {
          var module = script.importModule(importModule.name());

          // To support modules with dots in their name, e.g. `import foo.bar.baz`,
          // iterate the name parts in reverse order. For the last part (`baz`),
          // create a PyjObject whose __dict__ is the imported module's global vars
          // and wrap each previous name part in a PyjObject's __dict__. It's equivalent to:
          //
          // baz = imported_module.globals()
          // _bar = object()
          // _bar.__dict__["baz"] = _baz  # Note that Python doesn't create __dict__ for object().
          // foo = object()
          // foo.__dict__["bar"] = _bar
          String[] nameParts = importModule.importedName().split("\\.");
          var object = new PyjObject(PyjClass.MODULE_TYPE, module.globals().vars());
          for (int i = nameParts.length - 1; i > 0; --i) {
            var prevObject = object;
            object = new PyjObject(PyjClass.MODULE_TYPE);
            object.__dict__.__setitem__(nameParts[i], prevObject);
          }
          context.set(nameParts[0], object);
        }
      } catch (Exception e) {
        throw new PyjException(e);
      }
    }
  }

  public record ImportFrom(int lineno, String module, List<ImportName> names) implements Statement {
    public void exec(Context context) {
      try {
        var script = context.globals.script();
        var module = script.importModule(module());
        if (names().size() == 1 && names().get(0).name().equals("*")) {
          for (var entry : module.globals().vars().getJavaMap().entrySet()) {
            var name = (String) entry.getKey();
            if (name.startsWith("__")) {
              continue; // Skip special module variables like __name__.
            }
            var value = entry.getValue();
            context.set(name, value);
          }
        } else {
          for (var importName : names()) {
            var importedEntity = module.globals().get(importName.name());
            context.set(importName.importedName(), importedEntity);
          }
        }
      } catch (Exception e) {
        throw new PyjException(e);
      }
    }
  }

  public record ClassFieldDef(Identifier identifier, Optional<Expression> defaultValue) {}

  public record ResolvedDataclassField(String name, boolean hasDefault, Object defaultValue) {}

  public record DataclassInfo(List<ResolvedDataclassField> fields, boolean isFrozen) {}

  public static final class DataclassInitFunction implements Function {
    private final String className;
    private final String[] fieldNames;
    private final Object[] defaultValues;
    private final int requiredCount;
    private final Map<String, Integer> fieldIndex;

    public DataclassInitFunction(String className, List<ResolvedDataclassField> fields) {
      this.className = className;
      int n = fields.size();
      this.fieldNames = new String[n];
      this.fieldIndex = new HashMap<>(n * 2);
      int req = 0;
      var defaults = new ArrayList<Object>();
      for (int i = 0; i < n; ++i) {
        var f = fields.get(i);
        fieldNames[i] = f.name();
        fieldIndex.put(f.name(), i);
        if (f.hasDefault()) {
          defaults.add(f.defaultValue());
        } else {
          if (!defaults.isEmpty()) {
            throw new IllegalArgumentException(
                "non-default argument '%s' follows default argument".formatted(f.name()));
          }
          ++req;
        }
      }
      this.requiredCount = req;
      this.defaultValues = defaults.toArray();
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0 || !(params[0] instanceof PyjObject self)) {
        throw new IllegalArgumentException(
            "%s.__init__() requires a '%s' instance as first argument"
                .formatted(className, className));
      }
      initInstance(self, params, /* offset= */ 1, params.length - 1);
      return null;
    }

    void initInstance(PyjObject self, Object[] paramValues) {
      int count = paramValues.length;
      if (count == 0) {
        if (requiredCount > 0) {
          throwMissingArgs(0, null);
        }
        for (int i = 0; i < fieldNames.length; ++i) {
          self.__dict__.__setitem__(fieldNames[i], defaultValues[i]);
        }
        return;
      }
      Object last = paramValues[count - 1];
      if (!(last instanceof KeywordArgs)) {
        if (count > fieldNames.length) {
          throw new IllegalArgumentException(
              "Too many positional args passed to __init__(); expected %d but got %d"
                  .formatted(fieldNames.length + 1, count + 1));
        }
        if (count < requiredCount) {
          throwMissingArgs(count, null);
        }
        for (int i = 0; i < count; ++i) {
          self.__dict__.__setitem__(fieldNames[i], paramValues[i]);
        }
        for (int i = count; i < fieldNames.length; ++i) {
          self.__dict__.__setitem__(fieldNames[i], defaultValues[i - requiredCount]);
        }
        return;
      }
      initInstance(self, paramValues, /* offset= */ 0, count);
    }

    private void initInstance(PyjObject self, Object[] params, int offset, int count) {
      KeywordArgs kwargs =
          (count > 0 && params[offset + count - 1] instanceof KeywordArgs k) ? k : null;
      int numPositional = kwargs != null ? count - 1 : count;
      if (numPositional > fieldNames.length) {
        throw new IllegalArgumentException(
            "Too many positional args passed to __init__(); expected %d but got %d"
                .formatted(fieldNames.length + 1, numPositional + 1));
      }
      if (kwargs == null) {
        if (numPositional < requiredCount) {
          throwMissingArgs(numPositional, null);
        }
        for (int i = 0; i < numPositional; ++i) {
          self.__dict__.__setitem__(fieldNames[i], params[offset + i]);
        }
        for (int i = numPositional; i < fieldNames.length; ++i) {
          self.__dict__.__setitem__(fieldNames[i], defaultValues[i - requiredCount]);
        }
        return;
      }

      boolean[] assigned = new boolean[fieldNames.length];
      for (int i = 0; i < numPositional; ++i) {
        assigned[i] = true;
        self.__dict__.__setitem__(fieldNames[i], params[offset + i]);
      }
      for (var entry : kwargs.entrySet()) {
        String name = entry.getKey();
        Integer idx = fieldIndex.get(name);
        if (idx == null) {
          throw new IllegalArgumentException(
              "__init__() got an unexpected keyword argument '%s'".formatted(name));
        }
        if (assigned[idx]) {
          throw new IllegalArgumentException(
              "__init__() got multiple values for argument '%s'".formatted(name));
        }
        assigned[idx] = true;
        self.__dict__.__setitem__(name, entry.getValue());
      }
      for (int i = requiredCount; i < fieldNames.length; ++i) {
        if (!assigned[i]) {
          assigned[i] = true;
          self.__dict__.__setitem__(fieldNames[i], defaultValues[i - requiredCount]);
        }
      }
      for (int i = 0; i < requiredCount; ++i) {
        if (!assigned[i]) {
          throwMissingArgs(numPositional, assigned);
        }
      }
    }

    private void throwMissingArgs(int numPositional, boolean[] assigned) {
      var missing = new ArrayList<String>();
      for (int i = 0; i < requiredCount; ++i) {
        if (assigned == null ? i >= numPositional : !assigned[i]) {
          missing.add(fieldNames[i]);
        }
      }
      throw new IllegalArgumentException(
          "__init__() missing %d required argument(s): %s".formatted(missing.size(), missing));
    }
  }

  /** A container for a class type that is initialized lazily. */
  static class PyjClassContainer {
    private final String name;
    private PyjClass type;

    public PyjClassContainer(String name) {
      this.name = name;
    }

    public void init(PyjClass type) {
      if (this.type != null) {
        throw new IllegalStateException("Type already initialized for class '%s'".formatted(name));
      }
      this.type = type;
    }

    public PyjClass get() {
      if (type == null) {
        throw new IllegalStateException(
            "Invalid access to uninitialized class '%s'".formatted(name));
      }
      return type;
    }
  }

  public record ClassDef(
      int lineno,
      Identifier identifier,
      List<Expression> bases,
      List<Decorator> decorators,
      List<ClassFieldDef> fields,
      List<FunctionDef> methodDefs)
      implements Statement {

    public Optional<Decorator> getDataclassDecorator() {
      return decorators.stream().filter(d -> d.name().equals("dataclass")).findFirst();
    }

    public boolean shouldGenerateDataclassCtor() {
      return getDataclassDecorator().isPresent()
          && methodDefs.stream()
              .noneMatch(methodDef -> methodDef.identifier().name().equals("__init__"));
    }

    void validateStandaloneDataclassFields() {
      boolean seenDefault = false;
      for (var field : fields) {
        if (field.defaultValue().isPresent()) {
          seenDefault = true;
        } else if (seenDefault) {
          throw new IllegalArgumentException(
              "non-default argument '%s' follows default argument"
                  .formatted(field.identifier().name()));
        }
      }
    }

    private List<PyjClass> resolveBases(Object[] rawBases) {
      var expanded = new ArrayList<Object>();
      for (Object rawBase : rawBases) {
        if (rawBase instanceof Instruction.StarredValue starred) {
          Object value = starred.value();
          if (value == null) {
            throw new IllegalArgumentException(
                "argument after * in class bases must be an iterable, not None");
          }
          value = Script.promoteArrayToTuple(value);
          if (value instanceof Iterable<?> iterable) {
            for (Object element : iterable) {
              expanded.add(element);
            }
          } else {
            throw new IllegalArgumentException(
                "argument after * in class bases must be an iterable, not '%s'"
                    .formatted(getSimpleTypeName(value)));
          }
        } else {
          expanded.add(rawBase);
        }
      }
      if (expanded.isEmpty()) {
        return List.of(PyjClass.OBJECT_TYPE);
      }
      var resolvedBases = new ArrayList<PyjClass>(expanded.size());
      var seen = new HashSet<PyjClass>();
      for (Object baseObj : expanded) {
        if (!(baseObj instanceof PyjClass baseClass)) {
          throw new IllegalArgumentException(
              "class '%s' cannot inherit from '%s': base must be a Pyjinn class"
                  .formatted(identifier.name(), getSimpleTypeName(baseObj)));
        }
        if (!baseClass.isSubclassable) {
          throw new IllegalArgumentException(
              "type '%s' is not an acceptable base type".formatted(baseClass.name));
        }
        if (!seen.add(baseClass)) {
          throw new IllegalArgumentException("duplicate base class " + baseClass.name);
        }
        resolvedBases.add(baseClass);
      }
      return List.copyOf(resolvedBases);
    }

    PyjClass create(Context context, PyjClassContainer type, List<Code> compiledMethods) {
      // Pop method defaults in reverse order of how compileClassDef pushed them.
      var allMethodDefaults =
          new ArrayList<List<Object>>(Collections.nCopies(methodDefs.size(), null));
      var allMethodKeywordDefaults =
          new ArrayList<List<Object>>(Collections.nCopies(methodDefs.size(), null));
      for (int methodIndex = methodDefs.size() - 1; methodIndex >= 0; --methodIndex) {
        var methodDef = methodDefs.get(methodIndex);
        int kwCount = methodDef.keywordDefaults().size();
        var kwDefaults = new Object[kwCount];
        for (int i = kwCount - 1; i >= 0; --i) {
          kwDefaults[i] = context.popData();
        }
        int defCount = methodDef.defaults().size();
        var defList = new Object[defCount];
        for (int i = defCount - 1; i >= 0; --i) {
          defList[i] = context.popData();
        }
        allMethodDefaults.set(methodIndex, Arrays.asList(defList));
        allMethodKeywordDefaults.set(methodIndex, Arrays.asList(kwDefaults));
      }

      // Pop field default values in reverse order.
      var fieldDefaults = new Object[fields.size()];
      for (int i = fields.size() - 1; i >= 0; --i) {
        if (fields.get(i).defaultValue().isPresent()) {
          fieldDefaults[i] = context.popData();
        }
      }

      // Pop base class expressions in reverse order.
      var rawBases = new Object[bases.size()];
      for (int i = bases.size() - 1; i >= 0; --i) {
        rawBases[i] = context.popData();
      }

      List<PyjClass> resolvedBases = resolveBases(rawBases);
      List<PyjClass> mroTail = PyjClass.mergeMro(resolvedBases);

      Optional<Decorator> dataclass = getDataclassDecorator();
      var instanceMethods = new HashMap<String, Function>();
      var classLevelMethods = new HashMap<String, ClassLevelMethod>();
      for (int methodIndex = 0; methodIndex < methodDefs.size(); ++methodIndex) {
        var methodDef = methodDefs.get(methodIndex);
        String methodName = methodDef.identifier().name();
        var defaults = allMethodDefaults.get(methodIndex);
        var keywordDefaults = allMethodKeywordDefaults.get(methodIndex);
        var boundMethod =
            new BoundFunction(
                methodDef,
                context,
                defaults,
                keywordDefaults,
                compiledMethods.get(methodIndex),
                type);
        // TODO(maxuser): Support __str__/__rep__ methods for custom string output.
        if (methodDef.decorators().stream().anyMatch(d -> d.name().equals("classmethod"))) {
          classLevelMethods.put(methodName, new ClassLevelMethod(true, boundMethod));
        } else if (methodDef.decorators().stream().anyMatch(d -> d.name().equals("staticmethod"))) {
          classLevelMethods.put(methodName, new ClassLevelMethod(false, boundMethod));
        } else {
          instanceMethods.put(methodName, boundMethod);
        }
      }

      final boolean isFrozen;
      final Optional<java.util.function.Function<PyjObject, Integer>> hashMethod;
      final Optional<java.util.function.Function<PyjObject, String>> strMethod;
      final Optional<DataclassInfo> dataclassInfo;

      if (dataclass.isPresent()) {
        boolean thisFrozen = isFrozenDataclass(dataclass);
        for (var ancestor : mroTail) {
          if (ancestor.dataclassInfo.isPresent()) {
            boolean ancestorFrozen = ancestor.dataclassInfo.get().isFrozen();
            if (thisFrozen != ancestorFrozen) {
              throw new IllegalArgumentException(
                  thisFrozen
                      ? "cannot inherit frozen dataclass '%s' from a non-frozen one '%s'"
                          .formatted(identifier.name(), ancestor.name)
                      : "cannot inherit non-frozen dataclass '%s' from a frozen one '%s'"
                          .formatted(identifier.name(), ancestor.name));
            }
          }
        }

        var mergedFields = new LinkedHashMap<String, ResolvedDataclassField>();
        for (var ancestor : mroTail.reversed()) {
          if (ancestor.dataclassInfo.isPresent()) {
            for (var f : ancestor.dataclassInfo.get().fields()) {
              mergedFields.put(f.name(), f);
            }
          }
        }
        for (int i = 0; i < fields.size(); ++i) {
          var field = fields.get(i);
          boolean hasDefault = field.defaultValue().isPresent();
          mergedFields.put(
              field.identifier().name(),
              new ResolvedDataclassField(
                  field.identifier().name(), hasDefault, hasDefault ? fieldDefaults[i] : null));
        }

        List<ResolvedDataclassField> allFields = List.copyOf(mergedFields.values());
        List<String> allFieldNames = allFields.stream().map(ResolvedDataclassField::name).toList();

        if (!instanceMethods.containsKey("__init__")) {
          instanceMethods.put("__init__", new DataclassInitFunction(identifier.name(), allFields));
        }

        isFrozen = thisFrozen;
        hashMethod = Optional.of(dataclassHashCode(allFieldNames));
        strMethod = Optional.of(dataclassToString(allFieldNames));
        dataclassInfo = Optional.of(new DataclassInfo(allFields, thisFrozen));
      } else {
        isFrozen = mroTail.stream().anyMatch(c -> c.isFrozen);
        hashMethod =
            mroTail.stream()
                .map(c -> c.hashMethod)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();
        strMethod =
            mroTail.stream()
                .map(c -> c.strMethod)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();
        dataclassInfo = Optional.empty();
      }

      type.init(
          new PyjClass(
              identifier.name(),
              new UserClassCtor(type),
              isFrozen,
              /* isSubclassable= */ true,
              resolvedBases,
              mroTail,
              instanceMethods,
              classLevelMethods,
              hashMethod,
              strMethod,
              dataclassInfo));

      // Class fields that depend on each other are not supported.
      for (int i = 0; i < fields.size(); ++i) {
        if (fields.get(i).defaultValue().isPresent()) {
          type.get().__dict__.__setitem__(fields.get(i).identifier().name(), fieldDefaults[i]);
        }
      }
      return type.get();
    }

    // Example of "@dataclass(frozen=True)":
    // [{"type":"keyword","arg":"frozen","value":{"value":true}}]
    private static boolean isFrozenDataclass(Optional<Decorator> dataclass) {
      return dataclass
          .map(
              d ->
                  d.keywords().stream()
                      .anyMatch(
                          k ->
                              JsonAstParser.getType(k).equals("keyword")
                                  && JsonAstParser.getAttr(k, "arg").getAsString().equals("frozen")
                                  && JsonAstParser.getAttr(
                                          JsonAstParser.getAttr(k, "value"), "value")
                                      .getAsBoolean()))
          .orElse(false);
    }

    private static java.util.function.Function<PyjObject, Integer> dataclassHashCode(
        List<String> fieldNames) {
      return dataObject ->
          Objects.hash(
              fieldNames.stream().map(name -> dataObject.__dict__.__getitem__(name)).toArray());
    }

    private static java.util.function.Function<PyjObject, String> dataclassToString(
        List<String> fieldNames) {
      return dataObject ->
          fieldNames.stream()
              .map(
                  fieldName ->
                      "%s=%s".formatted(fieldName, dataObject.__dict__.__getitem__(fieldName)))
              .collect(joining(", ", dataObject.__class__.name + "(", ")"));
    }

    @Override
    public String toString() {
      // TODO(maxuser): Parse Decorator.keywords from JsonElement to list of record (name, value).
      String decoratorString =
          decorators.stream()
              .map(
                  d ->
                      "@"
                          + d.name()
                          + d.keywords().stream()
                              .map(
                                  k ->
                                      JsonAstParser.getType(k).equals("keyword")
                                              && JsonAstParser.getAttr(k, "arg")
                                                  .getAsString()
                                                  .equals("frozen")
                                              && JsonAstParser.getAttr(
                                                      JsonAstParser.getAttr(k, "value"), "value")
                                                  .getAsBoolean()
                                          ? "frozen=True"
                                          : "")
                              .collect(joining(", ", "(", ")"))
                          + "\n")
              .collect(joining("\n"));

      String basesString =
          bases.isEmpty()
              ? ""
              : bases.stream().map(Object::toString).collect(joining(", ", "(", ")"));

      var fieldsString =
          fields.stream()
              .map(
                  f ->
                      "\n  %s: any%s"
                          .formatted(
                              f.identifier(),
                              f.defaultValue().map(v -> " = " + v.toString()).orElse("")))
              .collect(joining());

      var methodsString =
          methodDefs.stream()
              .map(m -> "\n  " + m.toString().replaceAll("\n", "\n  "))
              .collect(joining());

      return "%sclass %s%s:%s%s"
          .formatted(decoratorString, identifier.name(), basesString, fieldsString, methodsString);
    }
  }

  public static class PyjObject implements Function {
    public final PyjClass __class__;
    public final PyjDict __dict__;

    // Special value that indicates that callMethod() has an undefined return value, distinct from
    // null/None.
    public static final Object UNDEFINED_RESULT = new Object();

    public PyjObject(PyjClass type) {
      this(type, new PyjDict());
    }

    public PyjObject(PyjClass type, PyjDict dict) {
      this.__class__ = type;
      this.__dict__ = dict;
    }

    /**
     * Calls PyjObject method named {@code methodName} with {@code params}.
     *
     * <p>Returns UNDEFINED_RESULT if no appropriate method could be found.
     *
     * @param methodName name of PyjObject method to call
     * @param params arguments passed to PyjObject method
     * @return return value from the method or UNDEFINED_RESULT if no matching method
     */
    public Object callMethod(Environment env, String methodName, Object... params) {
      if (__dict__ == null) {
        return UNDEFINED_RESULT;
      }

      if (!__dict__.isEmpty() && __dict__.__contains__(methodName)) {
        var field = __dict__.__getitem__(methodName);
        if (field instanceof Function function) {
          return function.call(env, params);
        }
        throw new IllegalArgumentException(
            "'%s' object is not callable".formatted(getSimpleTypeName(field)));
      }

      if (__class__ == null
          || (!__class__.hasNonObjectMethods
              && __class__.mro().size() <= 2
              && __class__.__dict__.isEmpty()
              && !methodName.equals("__init__"))) {
        return UNDEFINED_RESULT;
      }

      var member = __class__.lookupMember(methodName);
      if (member == null) {
        return UNDEFINED_RESULT;
      }
      if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
        if (value instanceof Function function) {
          return function.call(env, params);
        }
        throw new IllegalArgumentException(
            "'%s' object is not callable".formatted(getSimpleTypeName(value)));
      } else if (member instanceof PyjClass.MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
        Object[] methodParams = new Object[params.length + 1];
        methodParams[0] = this;
        System.arraycopy(params, 0, methodParams, 1, params.length);
        return fn.call(env, methodParams);
      } else if (member instanceof PyjClass.MemberLookup.ClassMethod(var fn, var unusedOwner)) {
        Object[] methodParams = new Object[params.length + 1];
        methodParams[0] = __class__;
        System.arraycopy(params, 0, methodParams, 1, params.length);
        return fn.call(env, methodParams);
      } else if (member instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
        return fn.call(env, params);
      }

      return UNDEFINED_RESULT;
    }

    @Override
    public Object call(Environment env, Object... params) {
      Object result = callMethod(env, "__call__", params);
      if (result == UNDEFINED_RESULT) {
        throw new IllegalArgumentException(
            "'%s' object is not callable"
                .formatted(__class__ != null ? __class__.name : "<unknown>"));
      }
      return result;
    }

    @Override
    public boolean equals(Object other) {
      if (other instanceof PyjObject pyOther
          && __class__ != null
          && __class__ == pyOther.__class__
          && __class__.isFrozen
          && __class__.hashMethod.isPresent()) {
        return hashCode() == other.hashCode();
      } else {
        return super.equals(other);
      }
    }

    @Override
    public int hashCode() {
      if (__class__ != null && __class__.hashMethod.isPresent()) {
        return __class__.hashMethod.get().apply(this);
      } else {
        return System.identityHashCode(this);
      }
    }

    @Override
    public String toString() {
      if (__class__ != null && __class__.strMethod.isPresent()) {
        return __class__.strMethod.get().apply(this);
      } else {
        return "<%s object at 0x%x>"
            .formatted(
                __class__ != null ? __class__.name : "<unknown>", System.identityHashCode(this));
      }
    }
  }

  public static class PyjObjects {
    public static String toString(Object value) {
      if (value == null) {
        return "None";
      } else if (value instanceof String str) {
        return str;
      } else if (value.getClass().isArray()) {
        var out = new StringBuilder("[");
        int length = Array.getLength(value);
        for (int i = 0; i < length; i++) {
          if (i != 0) {
            out.append(", ");
          }
          out.append(toRepr(Array.get(value, i)));
        }
        out.append("]");
        return out.toString();
      } else if (value instanceof PyjList pyList) {
        return pyList.getJavaList().stream()
            .map(PyjObjects::toRepr)
            .collect(joining(", ", "[", "]"));
      } else if (value instanceof List<?> list) {
        return list.stream().map(PyjObjects::toRepr).collect(joining(", ", "[", "]"));
      } else if (value instanceof Boolean bool) {
        return bool ? "True" : "False";
      } else {
        return value.toString();
      }
    }

    public static String toRepr(Object value) {
      if (value instanceof String string) {
        Gson gson =
            new GsonBuilder()
                .setPrettyPrinting() // Optional: for pretty printing
                .disableHtmlEscaping() // Important: to prevent double escaping
                .create();
        return gson.toJson(string);
      } else {
        return PyjObjects.toString(value);
      }
    }
  }

  public record ClassLevelMethod(boolean isClassmethod, Function function) {}

  public static class PyjClass extends PyjObject {
    public sealed interface MemberLookup {
      record ClassAttr(Object value) implements MemberLookup {}

      record InstanceMethod(Function function, PyjClass owner) implements MemberLookup {}

      record ClassMethod(Function function, PyjClass owner) implements MemberLookup {}

      record StaticMethod(Function function, PyjClass owner) implements MemberLookup {}
    }

    public final String name;
    public final Function ctor;
    public final boolean isFrozen;
    public final boolean isSubclassable;
    public final Map<String, Function> instanceMethods;
    public final Map<String, ClassLevelMethod> classLevelMethods;
    public final Optional<java.util.function.Function<PyjObject, Integer>> hashMethod;
    public final Optional<java.util.function.Function<PyjObject, String>> strMethod;
    public final Optional<DataclassInfo> dataclassInfo;
    private List<PyjClass> bases;
    private List<PyjClass> mro;
    final boolean hasDunderMethods;
    final boolean hasNonObjectMethods;
    final Function resolvedInitMethod;
    final boolean usesDefaultObjectInit;

    private static final Function OBJECT_INIT_METHOD =
        (Environment env, Object... params) -> {
          Function.expectNumParams(params, 1, "object.__init__");
          return null;
        };

    static final PyjClass TYPE =
        new PyjClass(
            "type",
            /* ctor= */ (Environment env, Object... params) -> {
              Function.expectNumParams(params, 1, "type");
              return typeOf(params[0]);
            },
            /* instanceMethods= */ Map.of(
                "mro",
                (Environment env, Object... params) -> {
                  Function.expectNumParams(params, 1, "type.mro");
                  if (!(params[0] instanceof PyjClass cls)) {
                    throw new IllegalArgumentException(
                        "descriptor 'mro' for 'type' objects doesn't apply to '%s'"
                            .formatted(getSimpleTypeName(params[0])));
                  }
                  return new PyjList(new ArrayList<>(cls.mro()));
                }));

    static final PyjClass OBJECT_TYPE =
        new PyjClass(
            "object",
            /* ctor= */ (Environment env, Object... params) -> {
              Function.expectNumParams(params, 0, "object");
              return new PyjObject(PyjClass.OBJECT_TYPE);
            },
            /* isFrozen= */ false,
            /* isSubclassable= */ true,
            /* bases= */ List.of(),
            /* mroTail= */ List.of(),
            /* instanceMethods= */ Map.of("__init__", OBJECT_INIT_METHOD),
            /* classLevelMethods= */ Map.of(),
            /* hashMethod= */ Optional.empty(),
            /* strMethod= */ Optional.empty(),
            /* dataclassInfo= */ Optional.empty());

    static {
      TYPE.bases = List.of(OBJECT_TYPE);
      TYPE.mro = List.of(TYPE, OBJECT_TYPE);
    }

    static Object typeOf(Object value) {
      if (value instanceof JavaClass classId) {
        return classId.type();
      } else if (value instanceof PyjObject pyObject) {
        return pyObject == PyjClass.TYPE ? PyjClass.TYPE : pyObject.__class__;
      } else if (value == null) {
        return PyjClass.NONE_TYPE;
      } else {
        return JavaClass.of(value.getClass());
      }
    }

    private static final PyjClass NONE_TYPE =
        new PyjClass(
            "NoneType",
            (env, params) -> {
              Function.expectNumParams(params, 0, "NoneType()");
              return null;
            });

    private static final PyjClass MODULE_TYPE =
        new PyjClass(
            "module",
            (env, params) -> {
              throw new UnsupportedOperationException();
            });

    public PyjClass(String name, Function ctor) {
      this(name, ctor, Map.of());
    }

    public PyjClass(String name, Function ctor, Map<String, Function> instanceMethods) {
      this(
          name,
          ctor,
          /* isFrozen= */ false,
          /* isSubclassable= */ false,
          /* bases= */ OBJECT_TYPE == null ? List.of() : List.of(OBJECT_TYPE),
          /* mroTail= */ OBJECT_TYPE == null ? List.of() : List.of(OBJECT_TYPE),
          instanceMethods,
          /* classLevelMethods= */ Map.of(),
          /* hashMethod= */ Optional.empty(),
          /* strMethod= */ Optional.empty(),
          /* dataclassInfo= */ Optional.empty());
    }

    public PyjClass(
        String name,
        Function ctor,
        boolean isFrozen,
        boolean isSubclassable,
        List<PyjClass> bases,
        List<PyjClass> mroTail,
        Map<String, Function> instanceMethods,
        Map<String, ClassLevelMethod> classLevelMethods,
        Optional<java.util.function.Function<PyjObject, Integer>> hashMethod,
        Optional<java.util.function.Function<PyjObject, String>> strMethod,
        Optional<DataclassInfo> dataclassInfo) {
      super(TYPE);
      this.name = name;
      this.ctor = ctor;
      this.isFrozen = isFrozen;
      this.isSubclassable = isSubclassable;
      this.bases = List.copyOf(bases);
      var fullMro = new ArrayList<PyjClass>(mroTail.size() + 1);
      fullMro.add(this);
      fullMro.addAll(mroTail);
      this.mro = List.copyOf(fullMro);
      this.instanceMethods = instanceMethods;
      this.classLevelMethods = classLevelMethods;
      this.hashMethod = hashMethod;
      this.strMethod = strMethod;
      this.dataclassInfo = dataclassInfo;

      boolean dunder = false;
      boolean nonObjMethods = false;
      Function initMethod = null;
      boolean initBlockedByClassLevel = false;
      for (var cls : mro) {
        if (cls != OBJECT_TYPE) {
          if (!cls.instanceMethods.isEmpty() || !cls.classLevelMethods.isEmpty()) {
            nonObjMethods = true;
          }
          if (!dunder && !cls.instanceMethods.isEmpty()) {
            for (var key : cls.instanceMethods.keySet()) {
              if (key.startsWith("__") && !key.equals("__init__")) {
                dunder = true;
                break;
              }
            }
          }
        }
        if (initMethod == null && !initBlockedByClassLevel) {
          if (cls.classLevelMethods.containsKey("__init__")) {
            initBlockedByClassLevel = true;
          } else {
            var fn = cls.instanceMethods.get("__init__");
            if (fn != null) {
              initMethod = fn;
            }
          }
        }
      }
      this.hasDunderMethods = dunder;
      this.hasNonObjectMethods = nonObjMethods;
      this.resolvedInitMethod = initMethod;
      this.usesDefaultObjectInit = initMethod == OBJECT_INIT_METHOD;
    }

    static List<PyjClass> mergeMro(List<PyjClass> bases) {
      var seqs = new ArrayList<List<PyjClass>>(bases.size() + 1);
      for (var base : bases) {
        seqs.add(new ArrayList<>(base.mro));
      }
      seqs.add(new ArrayList<>(bases));
      seqs.removeIf(List::isEmpty);

      var result = new ArrayList<PyjClass>();
      while (!seqs.isEmpty()) {
        PyjClass candidate = null;
        for (var seq : seqs) {
          PyjClass head = seq.get(0);
          boolean inTail = false;
          for (var other : seqs) {
            for (int i = 1; i < other.size(); ++i) {
              if (other.get(i) == head) {
                inTail = true;
                break;
              }
            }
            if (inTail) {
              break;
            }
          }
          if (!inTail) {
            candidate = head;
            break;
          }
        }
        if (candidate == null) {
          String baseNames = bases.stream().map(b -> b.name).collect(joining(", "));
          throw new IllegalArgumentException(
              "Cannot create a consistent method resolution order (MRO) for bases " + baseNames);
        }
        result.add(candidate);
        for (var seq : seqs) {
          if (!seq.isEmpty() && seq.get(0) == candidate) {
            seq.remove(0);
          }
        }
        seqs.removeIf(List::isEmpty);
      }
      return List.copyOf(result);
    }

    public List<PyjClass> bases() {
      return bases;
    }

    public List<PyjClass> mro() {
      return mro;
    }

    public boolean isSubclassOf(PyjClass other) {
      return this == other || mro.contains(other);
    }

    boolean hasDictInitInMro() {
      for (int i = 0; i < mro.size(); ++i) {
        PyjClass cls = mro.get(i);
        if (!cls.__dict__.isEmpty() && cls.__dict__.__contains__("__init__")) {
          return true;
        }
      }
      return false;
    }

    public Function lookupSpecialMethod(String methodName) {
      if (!hasDunderMethods) {
        return null;
      }
      // Exclude OBJECT_TYPE at the tail since it only defines __init__.
      int limit = mro.size();
      if (limit > 0 && mro.get(limit - 1) == OBJECT_TYPE) {
        --limit;
      }
      for (int i = 0; i < limit; ++i) {
        PyjClass cls = mro.get(i);
        if (!cls.__dict__.isEmpty() && cls.__dict__.__contains__(methodName)) {
          return null;
        }
        if (!cls.classLevelMethods.isEmpty() && cls.classLevelMethods.containsKey(methodName)) {
          return null;
        }
        if (!cls.instanceMethods.isEmpty()) {
          var method = cls.instanceMethods.get(methodName);
          if (method != null) {
            return method;
          }
        }
      }
      return null;
    }

    public MemberLookup lookupMember(String memberName) {
      return lookupMember(memberName, 0);
    }

    public MemberLookup lookupMember(String memberName, int startIndex) {
      for (int i = startIndex; i < mro.size(); ++i) {
        PyjClass cls = mro.get(i);
        if (!cls.__dict__.isEmpty() && cls.__dict__.__contains__(memberName)) {
          return new MemberLookup.ClassAttr(cls.__dict__.__getitem__(memberName));
        }
        if (!cls.classLevelMethods.isEmpty()) {
          var classMethod = cls.classLevelMethods.get(memberName);
          if (classMethod != null) {
            return classMethod.isClassmethod()
                ? new MemberLookup.ClassMethod(classMethod.function(), cls)
                : new MemberLookup.StaticMethod(classMethod.function(), cls);
          }
        }
        if (!cls.instanceMethods.isEmpty()) {
          var instanceMethod = cls.instanceMethods.get(memberName);
          if (instanceMethod != null) {
            return new MemberLookup.InstanceMethod(instanceMethod, cls);
          }
        }
      }
      return null;
    }

    @Override
    public Object call(Environment env, Object... params) {
      return ctor.call(env, params);
    }

    @Override
    public Object callMethod(Environment env, String methodName, Object... params) {
      var member = lookupMember(methodName);
      if (member != null) {
        if (member instanceof MemberLookup.ClassAttr(var value)) {
          if (value instanceof Function function) {
            return function.call(env, params);
          }
          throw new IllegalArgumentException(
              "'%s' object is not callable".formatted(getSimpleTypeName(value)));
        } else if (member instanceof MemberLookup.ClassMethod(var fn, var unusedOwner)) {
          Object[] methodParams = new Object[params.length + 1];
          methodParams[0] = this;
          System.arraycopy(params, 0, methodParams, 1, params.length);
          return fn.call(env, methodParams);
        } else if (member instanceof MemberLookup.StaticMethod(var fn, var unusedOwner)) {
          return fn.call(env, params);
        } else if (member instanceof MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
          return fn.call(env, params);
        }
      }

      var typeMember = PyjClass.TYPE.lookupMember(methodName);
      if (typeMember instanceof MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
        Object[] methodParams = new Object[params.length + 1];
        methodParams[0] = this;
        System.arraycopy(params, 0, methodParams, 1, params.length);
        return fn.call(env, methodParams);
      }

      return UNDEFINED_RESULT;
    }

    @Override
    public String toString() {
      return "<class '%s'>".formatted(name);
    }
  }

  public static class PyjSuper extends PyjObject {
    public final PyjClass thisClass;
    public final PyjClass selfClass;
    public final PyjObject selfInstance;
    public final int startIndex;

    static final PyjClass TYPE =
        new PyjClass(
            "super",
            /* ctor= */ (IncrementalFunction)
                (Context context, Object[] params) -> {
                  final PyjClass thisClass;
                  final Object target;
                  if (params.length == 0) {
                    if (context.superThisClass == null
                        || context.superSelfContext == null
                        || context.superSelfIndex == null) {
                      throw new IllegalArgumentException("super(): no arguments");
                    }
                    thisClass = context.superThisClass.get();
                    target = context.superSelfContext.getLocalVarByIndex(context.superSelfIndex);
                  } else if (params.length == 2) {
                    if (!(params[0] instanceof PyjClass cls)) {
                      throw new IllegalArgumentException(
                          "super() argument 1 must be a type, not '%s'"
                              .formatted(getSimpleTypeName(params[0])));
                    }
                    thisClass = cls;
                    target = params[1];
                  } else {
                    throw new IllegalArgumentException(
                        "super() takes 0 or 2 arguments (%d given)".formatted(params.length));
                  }
                  context.pushData(new PyjSuper(thisClass, target));
                  ++context.ip;
                  return context;
                });

    public PyjSuper(PyjClass thisClass, Object target) {
      super(TYPE);
      this.thisClass = thisClass;
      if (target instanceof PyjClass targetClass) {
        if (!targetClass.isSubclassOf(thisClass)) {
          throw new IllegalArgumentException(
              "super(type, obj): obj (%s) is not a subtype of type (%s)"
                  .formatted(targetClass.name, thisClass.name));
        }
        this.selfClass = targetClass;
        this.selfInstance = null;
      } else if (target instanceof PyjObject targetObj) {
        if (!targetObj.__class__.isSubclassOf(thisClass)) {
          throw new IllegalArgumentException(
              "super(type, obj): obj (%s) is not an instance of type (%s)"
                  .formatted(targetObj.__class__.name, thisClass.name));
        }
        this.selfClass = targetObj.__class__;
        this.selfInstance = targetObj;
      } else {
        throw new IllegalArgumentException(
            "super(type, obj): obj (%s) must be an instance or subtype of type (%s)"
                .formatted(getSimpleTypeName(target), thisClass.name));
      }
      this.startIndex = selfClass.mro().indexOf(thisClass) + 1;
    }

    public PyjClass.MemberLookup lookupMember(String name) {
      return selfClass.lookupMember(name, startIndex);
    }

    @Override
    public Object callMethod(Environment env, String methodName, Object... params) {
      var member = lookupMember(methodName);
      if (member == null) {
        return UNDEFINED_RESULT;
      }
      if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
        if (value instanceof Function fn) {
          return fn.call(env, params);
        }
        throw new IllegalArgumentException(
            "'%s' object is not callable".formatted(getSimpleTypeName(value)));
      } else if (member instanceof PyjClass.MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
        if (selfInstance != null) {
          Object[] methodParams = new Object[params.length + 1];
          methodParams[0] = selfInstance;
          System.arraycopy(params, 0, methodParams, 1, params.length);
          return fn.call(env, methodParams);
        } else {
          return fn.call(env, params);
        }
      } else if (member instanceof PyjClass.MemberLookup.ClassMethod(var fn, var unusedOwner)) {
        Object[] methodParams = new Object[params.length + 1];
        methodParams[0] = selfClass;
        System.arraycopy(params, 0, methodParams, 1, params.length);
        return fn.call(env, methodParams);
      } else if (member instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
        return fn.call(env, params);
      }
      return UNDEFINED_RESULT;
    }

    @Override
    public String toString() {
      return "<super: <class '%s'>, <%s>>"
          .formatted(thisClass.name, selfInstance != null ? selfInstance : selfClass.name);
    }
  }

  public record FunctionDef(
      int lineno,
      String enclosingClassName,
      Identifier identifier,
      List<Decorator> decorators,
      List<FunctionArg> args,
      Optional<FunctionArg> vararg,
      Optional<FunctionArg> kwarg,
      List<Expression> defaults,
      List<FunctionArg> keywordOnlyArgs,
      List<Expression> keywordDefaults,
      Statement body,
      Set<String> globals,
      Set<String> nonlocals,
      java.util.function.Function<String, Integer> localVariableNameToIndex,
      List<String> localVariableNames,
      boolean hasYieldExpression,
      boolean isAsync)
      implements Statement {
    public FunctionDef {
      // Validate that there are no duplicate arg names.
      List<String> allArgs = new ArrayList<>();
      for (FunctionArg arg : args) {
        allArgs.add(arg.identifier().name());
      }
      if (vararg.isPresent() && !vararg.get().identifier().name().isEmpty()) {
        allArgs.add(vararg.get().identifier().name());
      }
      if (kwarg.isPresent()) {
        allArgs.add(kwarg.get().identifier().name());
      }
      for (FunctionArg arg : keywordOnlyArgs) {
        allArgs.add(arg.identifier().name());
      }
      Set<String> seen = new HashSet<>();
      for (String arg : allArgs) {
        if (!seen.add(arg)) {
          throw new ParseException(
              "Duplicate argument '%s' in definition of function %s()"
                  .formatted(arg, identifier.name()));
        }
      }
    }

    static final Object NO_KEYWORD_DEFAULT = new Object();
  }

  public record FunctionArg(Identifier identifier) {}

  public record IfBlock(
      int lineno, Expression condition, Statement thenBody, Optional<Statement> elseBody)
      implements Statement {
    @Override
    public String toString() {
      var out = new StringBuilder("if ");
      out.append(condition.toString());
      out.append(":\n  ");
      out.append(thenBody.toString().replaceAll("\n", "\n  "));
      elseBody.ifPresent(
          e -> {
            out.append("\nelse:\n  ");
            out.append(e.toString().replaceAll("\n", "\n  "));
          });
      return out.toString();
    }
  }

  public record ForBlock(
      int lineno, Expression vars, Expression iter, Statement body, Optional<Statement> elseBody)
      implements Statement {
    public ForBlock {
      validateTarget(vars);
    }

    public static void validateTarget(Expression vars) {
      if (!(vars instanceof Identifier
          || (vars instanceof TupleLiteral tuple
              && tuple.elements().stream().allMatch(Identifier.class::isInstance)))) {
        throw new IllegalArgumentException("Unexpected loop variable type: " + vars);
      }
    }

    @Override
    public String toString() {
      var out =
          new StringBuilder(
              "for %s in %s:\n%s"
                  .formatted(
                      vars, iter, body.toString().replaceAll("^", "  ").replaceAll("\n", "\n  ")));
      elseBody.ifPresent(
          e -> {
            out.append("\nelse:\n  ");
            out.append(e.toString().replaceAll("\n", "\n  "));
          });
      return out.toString();
    }
  }

  public record WhileBlock(
      int lineno, Expression condition, Statement body, Optional<Statement> elseBody)
      implements Statement {}

  public record Pass() implements Statement {}

  public record Break() implements Statement {}

  public record Continue() implements Statement {}

  public record Identifier(String name) implements Expression {
    @Override
    public String toString() {
      return name;
    }
  }

  public record ExceptionHandler(
      Optional<Expression> exceptionTypeSpec, // Evaluates to a type or tuple of types.
      Optional<Identifier> exceptionVariable,
      Statement body) {}

  public record TryBlock(
      int lineno,
      Statement tryBody,
      List<ExceptionHandler> exceptionHandlers,
      Optional<Statement> finallyBlock)
      implements Statement {
    public static boolean matchesExceptionSpec(
        Object exceptionSpec, Object exception, boolean allowTuple) {
      if (exceptionSpec instanceof PyjClass declaredType
          && exception instanceof PyjObject thrownObject
          && thrownObject.__class__.isSubclassOf(declaredType)) {
        return true;
      }
      if (exceptionSpec instanceof JavaClass javaClassId
          && javaClassId.type().isAssignableFrom(exception.getClass())) {
        return true;
      }
      if (allowTuple && exceptionSpec instanceof PyjTuple tuple) {
        for (var type : tuple) {
          // Allow tuple only at the top-level of the exception type(s), not recursively.
          if (matchesExceptionSpec(type, exception, /* allowTuple= */ false)) {
            return true;
          }
        }
      }
      return false;
    }

    @Override
    public String toString() {
      var out = new StringBuilder("try:\n");
      out.append("  " + tryBody.toString().replaceAll("\n", "\n  ") + "\n");
      for (var handler : exceptionHandlers) {
        out.append("except");
        boolean hasExceptionType = handler.exceptionTypeSpec().isPresent();
        boolean hasExceptionVariable = handler.exceptionVariable().isPresent();
        if (hasExceptionType && hasExceptionVariable) {
          out.append(
              " %s as %s"
                  .formatted(handler.exceptionTypeSpec.get(), handler.exceptionVariable.get()));
        } else if (!hasExceptionType && hasExceptionVariable) {
          out.append(" " + handler.exceptionVariable.get());
        } else if (hasExceptionType && !hasExceptionVariable) {
          out.append(" " + handler.exceptionTypeSpec.get());
        }
        out.append(":\n");
        out.append("  " + handler.body().toString().replaceAll("\n", "\n  ") + "\n");
      }
      finallyBlock.ifPresent(
          fb -> {
            out.append(" finally\n");
            out.append("  " + fb.toString().replaceAll("\n", "\n  ") + "\n");
          });
      return out.toString();
    }
  }

  public record WithItem(Expression contextExpr, Optional<Expression> optionalVars) {
    public WithItem {
      optionalVars.ifPresent(Assignment::validateTarget);
    }

    @Override
    public String toString() {
      return optionalVars
          .map(vars -> "%s as %s".formatted(contextExpr, vars))
          .orElseGet(contextExpr::toString);
    }
  }

  public record WithBlock(String filename, int lineno, List<WithItem> items, Statement body)
      implements Statement {
    @Override
    public String toString() {
      var itemsStr = items.stream().map(WithItem::toString).collect(joining(", "));
      return "with %s:\n  %s\n".formatted(itemsStr, body.toString().replaceAll("\n", "\n  "));
    }
  }

  public sealed interface MatchPattern {
    int lineno();
  }

  public record MatchValue(int lineno, Expression value) implements MatchPattern {
    @Override
    public String toString() {
      return value.toString();
    }
  }

  public record MatchSingleton(int lineno, Object value) implements MatchPattern {
    @Override
    public String toString() {
      if (value == null) {
        return "None";
      }
      return Boolean.TRUE.equals(value) ? "True" : "False";
    }
  }

  public record MatchAs(int lineno, Optional<MatchPattern> pattern, Optional<String> name)
      implements MatchPattern {
    @Override
    public String toString() {
      if (pattern.isEmpty() && name.isEmpty()) {
        return "_";
      }
      if (pattern.isEmpty()) {
        return name.get();
      }
      return "%s as %s".formatted(pattern.get(), name.get());
    }
  }

  public record MatchOr(int lineno, List<MatchPattern> patterns) implements MatchPattern {
    @Override
    public String toString() {
      return patterns.stream().map(Object::toString).collect(joining(" | "));
    }
  }

  public record MatchCase(MatchPattern pattern, Optional<Expression> guard, Statement body) {
    @Override
    public String toString() {
      String guardStr = guard.map(g -> " if " + g).orElse("");
      return "case %s%s:\n  %s"
          .formatted(pattern, guardStr, body.toString().replaceAll("\n", "\n  "));
    }
  }

  public record MatchBlock(int lineno, Expression subject, List<MatchCase> cases)
      implements Statement {
    @Override
    public String toString() {
      var out = new StringBuilder();
      out.append("match %s:\n".formatted(subject));
      for (var c : cases) {
        out.append("  %s\n".formatted(c.toString().replaceAll("\n", "\n  ")));
      }
      return out.toString();
    }
  }

  public record RaiseStatement(int lineno, Expression exception) implements Statement {
    @Override
    public String toString() {
      return String.format("raise %s", exception);
    }
  }

  public interface Expression extends Statement {}

  public record StatementBlock(int lineno, List<Statement> statements) implements Statement {
    @Override
    public String toString() {
      return statements.stream().map(Object::toString).collect(joining("\n"));
    }
  }

  public record ClassAliasAssignment(int lineno, Identifier identifier, Class<?> clss)
      implements Statement {
    @Override
    public String toString() {
      // TODO(maxuser): Format as Python assignment.
      return String.format("import %s as %s", clss.getName(), identifier);
    }
  }

  public static class FrozenInstanceError extends RuntimeException {
    public FrozenInstanceError(String message) {
      super(message);
    }
  }

  public record WalrusExpression(Identifier identifier, Expression rhs) implements Expression {}

  public record AwaitExpression(Expression operand) implements Expression {}

  public record YieldExpression(Expression operand) implements Expression {}

  public record YieldFromExpression(Expression operand) implements Expression {}

  public record Assignment(int lineno, Expression lhs, Expression rhs) implements Statement {
    public Assignment {
      validateTarget(lhs);
    }

    public static void validateTarget(Expression lhs) {
      // TODO(maxuser): Support destructuring assignment more than one level of identifiers deep.
      if (!(lhs instanceof Identifier
          || lhs instanceof FieldAccess
          || lhs instanceof ArrayIndex
          || (lhs instanceof TupleLiteral tuple
              && tuple.elements().stream().allMatch(Identifier.class::isInstance)))) {
        throw new IllegalArgumentException(
            "Unsupported expression type for lhs of assignment: `%s` (%s)"
                .formatted(lhs, lhs.getClass().getSimpleName()));
      }
    }

    public static void assignTuple(Context context, TupleLiteral lhsTuple, Object rhsValue) {
      List<Identifier> lhsVars = lhsTuple.elements().stream().map(Identifier.class::cast).toList();
      assignIdentifierTuple(context, lhsVars, rhsValue);
    }

    @SuppressWarnings("unchecked")
    public static void assignArray(Object array, Object index, Object rhsValue) {
      if (array.getClass().isArray()) {
        Array.set(array, ((Number) index).intValue(), rhsValue);
        return;
      } else if (array instanceof ItemSetter itemSetter) {
        itemSetter.__setitem__(index, rhsValue);
        return;
      } else if (array instanceof List list) {
        if (index instanceof Slice sliceValue) {
          PyjList.setSlice(list, sliceValue, rhsValue);
        } else {
          list.set(((Number) index).intValue(), rhsValue);
        }
        return;
      } else if (array instanceof Map map) {
        map.put(index, rhsValue);
        return;
      }
      throw new IllegalArgumentException(
          "'%s' object does not support item assignment".formatted(getSimpleTypeName(array)));
    }

    public static void assignIdentifierTupleByIndices(
        Context context, int[] lhsVarIndices, Object rhsValue) {
      var rhsIter = getIterable(rhsValue).iterator();
      int numToAssign = lhsVarIndices.length;
      for (int i = 0; i < numToAssign; ++i) {
        if (!rhsIter.hasNext()) {
          throw new IllegalArgumentException(
              "Not enough values to unpack (expected %d, got %d)".formatted(numToAssign, i));
        }
        context.setLocalVarByIndex(lhsVarIndices[i], rhsIter.next());
      }
      if (rhsIter.hasNext()) {
        throw new IllegalArgumentException(
            "Too many values to unpack (expected %d)".formatted(numToAssign));
      }
    }

    public static void assignIdentifierTuple(
        Context context, List<Identifier> lhsVars, Object rhsValue) {
      var rhsIter = getIterable(rhsValue).iterator();
      int numToAssign = lhsVars.size();
      for (int i = 0; i < numToAssign; ++i) {
        if (!rhsIter.hasNext()) {
          throw new IllegalArgumentException(
              "Not enough values to unpack (expected %d, got %d)".formatted(numToAssign, i));
        }
        context.set(lhsVars.get(i).name(), rhsIter.next());
      }
      if (rhsIter.hasNext()) {
        throw new IllegalArgumentException(
            "Too many values to unpack (expected %d)".formatted(numToAssign));
      }
    }

    public static boolean assignField(Object lhsObject, String fieldName, Object rhsValue) {
      if (lhsObject instanceof PyjSuper) {
        throw new IllegalArgumentException(
            "'super' object has no writable attribute '%s'".formatted(fieldName));
      }
      if (lhsObject instanceof PyjObject pyObject) {
        if (pyObject.__class__ != null && pyObject.__class__.isFrozen) {
          throw new FrozenInstanceError(
              "cannot assign to field '%s' of type '%s'"
                  .formatted(fieldName, pyObject.__class__.name));
        }
        pyObject.__dict__.__setitem__(fieldName, rhsValue);
        return true;
      }
      return false;
    }

    @Override
    public String toString() {
      if (lhs instanceof Identifier lhsId) {
        return String.format("%s = %s", lhsId.name(), rhs);
      } else if (lhs instanceof ArrayIndex arrayIndex) {
        return String.format("%s[%s] = %s", arrayIndex.array(), arrayIndex.index(), rhs);
      } else {
        return String.format("%s = %s", lhs, rhs);
      }
    }
  }

  public record AugmentedAssignment(int lineno, Expression lhs, Op op, Expression rhs)
      implements Statement {
    public enum Op {
      ADD_EQ("+="),
      SUB_EQ("-="),
      MULT_EQ("*="),
      DIV_EQ("/=");

      private final String symbol;

      Op(String symbol) {
        this.symbol = symbol;
      }

      public String symbol() {
        return symbol;
      }

      public Object apply(Object lhs, Object rhs) {
        switch (this) {
          case ADD_EQ:
            if (lhs instanceof Number lhsNum && rhs instanceof Number rhsNum) {
              return Numbers.add(lhsNum, rhsNum);
            } else if (lhs instanceof String lhsStr && rhs instanceof String rhsStr) {
              return lhsStr + rhsStr;
            }
            if (lhs instanceof PyjList pyList) {
              pyList.__iadd__(rhs);
              return null; // Return value unused because op has already been applied to the list.
            }
            break;

          case SUB_EQ:
            if (lhs instanceof Number lhsNum && rhs instanceof Number rhsNum) {
              return Numbers.subtract(lhsNum, rhsNum);
            }
            break;

          case MULT_EQ:
            if (lhs instanceof Number lhsNum && rhs instanceof Number rhsNum) {
              return Numbers.multiply(lhsNum, rhsNum);
            }
            break;

          case DIV_EQ:
            if (lhs instanceof Number lhsNum && rhs instanceof Number rhsNum) {
              return Numbers.divide(lhsNum, rhsNum);
            }
            break;
        }
        String lhsType = lhs == null ? "None" : lhs.getClass().getName();
        String rhsType = rhs == null ? "None" : rhs.getClass().getName();
        throw new IllegalArgumentException(
            String.format(
                "unsupported operand type(s) for %s: '%s' and '%s' ('%s %s %s')",
                symbol(), lhsType, rhsType, lhs, symbol(), rhs));
      }
    }

    public static void augmentVariableByName(Context context, String varName, Op op, Object rhs) {
      var oldValue = context.get(varName);
      var newValue = op.apply(oldValue, rhs);
      if (newValue != null) {
        context.set(varName, newValue);
      }
    }

    public static void augmentVariableByIndex(Context context, int varIndex, Op op, Object rhs) {
      var oldValue = context.variables.get(varIndex);
      var newValue = op.apply(oldValue, rhs);
      if (newValue != null) {
        context.variables.set(varIndex, newValue);
      }
    }

    @SuppressWarnings("unchecked")
    public static void augmentArrayIndex(Object array, Object index, Op op, Object rhsValue) {
      if (array.getClass().isArray()) {
        int intKey = ((Number) index).intValue();
        var oldValue = Array.get(array, intKey);
        Array.set(array, intKey, op.apply(oldValue, rhsValue));
      } else if (array instanceof ItemGetter itemGetter && array instanceof ItemSetter itemSetter) {
        var oldValue = itemGetter.__getitem__(index);
        itemSetter.__setitem__(index, op.apply(oldValue, rhsValue));
      } else if (array instanceof List list) {
        int intKey = ((Number) index).intValue();
        var oldValue = list.get(intKey);
        list.set(intKey, op.apply(oldValue, rhsValue));
      } else if (array instanceof Map map) {
        var oldValue = map.get(index);
        map.put(index, op.apply(oldValue, rhsValue));
      } else {
        throw new IllegalArgumentException(
            "Unsupported expression type for lhs of assignment: %s[%s]"
                .formatted(getSimpleTypeName(array), getSimpleTypeName(index)));
      }
    }

    public static void augmentField(Object lhsObject, String fieldName, Op op, Object rhsValue) {
      if (lhsObject instanceof PyjObject pyjObject) {
        if (pyjObject.__class__ != null && pyjObject.__class__.isFrozen) {
          throw new FrozenInstanceError(
              "cannot assign to field '%s' of type '%s'"
                  .formatted(fieldName, pyjObject.__class__.name));
        }
        final Object oldValue;
        if (pyjObject instanceof PyjClass pyjClass) {
          var member = pyjClass.lookupMember(fieldName);
          if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
            oldValue = value;
          } else {
            throw new NoSuchElementException(
                "Type %s has no field named `%s`".formatted(pyjClass.name, fieldName));
          }
        } else if (pyjObject.__dict__.__contains__(fieldName)) {
          oldValue = pyjObject.__dict__.__getitem__(fieldName);
        } else if (pyjObject.__class__ != null
            && pyjObject.__class__.lookupMember(fieldName)
                instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
          oldValue = value;
        } else {
          throw new NoSuchElementException(
              "Type %s has no field named `%s`"
                  .formatted(
                      pyjObject.__class__ != null ? pyjObject.__class__.name : "<unknown>",
                      fieldName));
        }
        var newValue = op.apply(oldValue, rhsValue);
        pyjObject.__dict__.__setitem__(fieldName, newValue == null ? oldValue : newValue);
        return;
      }
      throw new IllegalArgumentException(
          "Unsupported expression type for lhs of assignment: %s.%s"
              .formatted(getSimpleTypeName(lhsObject), fieldName));
    }

    @Override
    public String toString() {
      return String.format("%s %s %s", lhs, op.symbol(), rhs);
    }
  }

  public record Deletion(int lineno, List<Expression> targets) implements Statement {
    @Override
    public String toString() {
      return String.format("del %s", targets.stream().map(Object::toString).collect(joining(", ")));
    }
  }

  public record GlobalVarDecl(int lineno, List<String> globalVars) implements Statement {}

  public record NonlocalVarDecl(int lineno, List<String> nonlocalVars) implements Statement {}

  public record ReturnStatement(int lineno, Expression returnValue) implements Statement {
    @Override
    public String toString() {
      if (returnValue == null) {
        return "return";
      } else {
        return String.format("return %s", returnValue);
      }
    }
  }

  public static Number fitIntegralValue(Number value) {
    long l = value.longValue();
    int i = (int) l;
    if (l == i) {
      return i;
    } else {
      return l;
    }
  }

  public record ConstantExpression(Object value) implements Expression {
    public static ConstantExpression parse(String typename, JsonElement value) {
      switch (typename) {
        case "bool":
          return new ConstantExpression(value.getAsBoolean());
        case "int":
          return new ConstantExpression(fitIntegralValue(value.getAsNumber()));
        case "float":
          return new ConstantExpression(value.getAsNumber().doubleValue());
        case "str":
          return new ConstantExpression(value.getAsString());
        case "NoneType":
          return new ConstantExpression(null);
      }
      throw new IllegalArgumentException(
          String.format("Unsupported primitive type: %s (%s)", value, typename));
    }

    @Override
    public String toString() {
      return PyjObjects.toRepr(value);
    }
  }

  public record StarredExpression(Expression value) implements Expression {}

  private static int pyjCompare(Object lhsValue, Object rhsValue) {
    return pyjCompare(lhsValue, rhsValue, null);
  }

  private static boolean pyjEquals(Object lhs, Object rhs) {
    if (lhs == rhs) {
      return true;
    } else if (lhs == null || rhs == null) {
      return false;
    } else {
      return lhs.equals(rhs);
    }
  }

  @SuppressWarnings("unchecked")
  private static int pyjCompare(Object lhs, Object rhs, String op) {
    if (pyjEquals(lhs, rhs)) {
      return 0;
    }
    if (lhs instanceof Number lhsNumber && rhs instanceof Number rhsNumber) {
      return Numbers.compare(lhsNumber, rhsNumber);
    } else if (lhs instanceof Comparable lhsComp
        && rhs != null
        && lhs.getClass() == rhs.getClass()) {
      return lhsComp.compareTo(rhs);
    }
    throw new IllegalArgumentException(
        String.format(
            "Comparison op not supported for types: %s %s %s",
            getSimpleTypeName(lhs), op, getSimpleTypeName(rhs)));
  }

  public record Comparison(Expression lhs, Op op, Expression rhs) implements Expression {
    public enum Op {
      IS("is"),
      IS_NOT("is not"),
      EQ("=="),
      LT("<"),
      LT_EQ("<="),
      GT(">"),
      GT_EQ(">="),
      NOT_EQ("!="),
      IN("in"),
      NOT_IN("not in");

      private final String symbol;

      Op(String symbol) {
        this.symbol = symbol;
      }

      public String symbol() {
        return symbol;
      }
    }

    public static Op parse(String opName) {
      switch (opName) {
        case "Is":
          return Op.IS;
        case "IsNot":
          return Op.IS_NOT;
        case "Eq":
          return Op.EQ;
        case "Lt":
          return Op.LT;
        case "LtE":
          return Op.LT_EQ;
        case "Gt":
          return Op.GT;
        case "GtE":
          return Op.GT_EQ;
        case "NotEq":
          return Op.NOT_EQ;
        case "In":
          return Op.IN;
        case "NotIn":
          return Op.NOT_IN;
        default:
          throw new UnsupportedOperationException("Unsupported comparison op: " + opName);
      }
    }

    static Object doOp(Context context, Op op, Object lhsValue, Object rhsValue) {
      switch (op) {
        case IS:
          return lhsValue == rhsValue;
        case IS_NOT:
          return lhsValue != rhsValue;
        case EQ:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__eq__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return pyjEquals(lhsValue, rhsValue);
        case LT:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__lt__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return pyjCompare(lhsValue, rhsValue, op.symbol()) < 0;
        case LT_EQ:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__le__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return pyjCompare(lhsValue, rhsValue, op.symbol()) <= 0;
        case GT:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__gt__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return pyjCompare(lhsValue, rhsValue, op.symbol()) > 0;
        case GT_EQ:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__ge__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return pyjCompare(lhsValue, rhsValue, op.symbol()) >= 0;
        case NOT_EQ:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__ne__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          return !pyjEquals(lhsValue, rhsValue);
        case IN:
          {
            if (rhsValue instanceof PyjObject pyjObject) {
              var result = pyjObject.callMethod(context.globals, "__contains__", lhsValue);
              if (result != PyjObject.UNDEFINED_RESULT) {
                return result;
              }
            }
            var result = isIn(lhsValue, rhsValue);
            if (result.isPresent()) {
              return result.get();
            }
          }
        case NOT_IN:
          {
            if (rhsValue instanceof PyjObject pyjObject) {
              var result = pyjObject.callMethod(context.globals, "__contains__", lhsValue);
              if (result != PyjObject.UNDEFINED_RESULT && result instanceof Boolean contains) {
                return !contains;
              }
            }
            var result = isIn(lhsValue, rhsValue);
            if (result.isPresent()) {
              return !result.get();
            }
          }
      }
      throw new UnsupportedOperationException(
          String.format(
              "Comparison op not supported: %s %s %s",
              getSimpleTypeName(lhsValue), op.symbol(), getSimpleTypeName(rhsValue)));
    }

    private static final Optional<Boolean> isIn(Object lhsValue, Object rhsValue) {
      if (rhsValue instanceof Collection<?> collection) {
        return Optional.of(collection.contains(lhsValue));
      }
      if (rhsValue instanceof ItemContainer container) {
        return Optional.of(container.__contains__(lhsValue));
      }
      if (rhsValue instanceof List list) {
        return Optional.of(list.contains(lhsValue));
      }
      if (rhsValue instanceof Map map) {
        return Optional.of(map.containsKey(lhsValue));
      }
      if (lhsValue instanceof String lhsStr && rhsValue instanceof String rhsStr) {
        return Optional.of(rhsStr.contains(lhsStr));
      }
      var promotedRhs = promoteArrayToTuple(rhsValue);
      if (promotedRhs instanceof Iterable<?> iter) {
        for (var item : iter) {
          if (item.equals(lhsValue)) {
            return Optional.of(true);
          }
        }
        return Optional.of(false);
      }
      return Optional.empty();
    }

    @Override
    public String toString() {
      return String.format("%s %s %s", lhs, op.symbol(), rhs);
    }
  }

  public record BoolOp(Op op, List<Expression> values) implements Expression {
    public enum Op {
      AND("and"),
      OR("or");

      private final String symbol;

      Op(String symbol) {
        this.symbol = symbol;
      }

      public String symbol() {
        return symbol;
      }
    }

    public static Op parse(String opName) {
      switch (opName) {
        case "And":
          return Op.AND;
        case "Or":
          return Op.OR;
        default:
          throw new UnsupportedOperationException("Unsupported bool op: " + opName);
      }
    }

    @Override
    public String toString() {
      return values.stream().map(Object::toString).collect(joining(" " + op.symbol() + " "));
    }
  }

  public record UnaryOp(Op op, Expression operand) implements Expression {
    public enum Op {
      SUB("-"),
      NOT("not");

      private final String symbol;

      Op(String symbol) {
        this.symbol = symbol;
      }

      public String symbol() {
        return symbol;
      }
    }

    public static Op parse(String opName) {
      switch (opName) {
        // TODO(maxuser): Support "UAdd" (+) and "Invert" (~).
        case "USub":
          return Op.SUB;
        case "Not":
          return Op.NOT;
        default:
          throw new UnsupportedOperationException("Unsupported unary op: " + opName);
      }
    }

    static Object doOp(Context context, Op op, Object operand) {
      switch (op) {
        case SUB:
          if (operand instanceof Number number) {
            return Numbers.negate(number);
          }
          break;
        case NOT:
          return !convertToBool(operand);
      }
      throw new IllegalArgumentException(
          String.format(
              "bad operand type for unary %s: '%s' (%s)",
              op.symbol(), getSimpleTypeName(operand), operand));
    }

    @Override
    public String toString() {
      return String.format("%s%s%s", op, op == Op.NOT ? " " : "", op.symbol(), operand);
    }
  }

  public record BinaryOp(Expression lhs, Op op, Expression rhs) implements Expression {
    public enum Op {
      ADD("+"),
      SUB("-"),
      MUL("*"),
      DIV("/"),
      FLOOR_DIV("//"),
      POW("**"),
      MOD("%"),
      LSHIFT("<<"),
      RSHIFT(">>");

      private final String symbol;

      Op(String symbol) {
        this.symbol = symbol;
      }

      public String symbol() {
        return symbol;
      }
    }

    public static Op parse(String opName) {
      switch (opName) {
        case "Add":
          return Op.ADD;
        case "Sub":
          return Op.SUB;
        case "Mult":
          return Op.MUL;
        case "Div":
          return Op.DIV;
        case "FloorDiv":
          return Op.FLOOR_DIV;
        case "Pow":
          return Op.POW;
        case "Mod":
          return Op.MOD;
        case "LShift":
          return Op.LSHIFT;
        case "RShift":
          return Op.RSHIFT;
        default:
          throw new UnsupportedOperationException("Unsupported binary op: " + opName);
      }
    }

    static Object doOp(Context context, Op op, Object lhsValue, Object rhsValue) {
      switch (op) {
        case ADD:
          if (lhsValue instanceof Number lhsNum && rhsValue instanceof Number rhsNum) {
            return Numbers.add(lhsNum, rhsNum);
          } else if (lhsValue instanceof String lhsString && rhsValue instanceof String rhsString) {
            return lhsString + rhsString;
          }
          if (lhsValue instanceof PyjList pyList) {
            lhsValue = pyList.getJavaList();
          }
          if (rhsValue instanceof PyjList pyList) {
            rhsValue = pyList.getJavaList();
          }
          if (lhsValue instanceof List lhsList && rhsValue instanceof List rhsList) {
            @SuppressWarnings("unchecked")
            var newList = new PyjList(new ArrayList<Object>(lhsList));
            newList.__iadd__(rhsList);
            return newList;
          }
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__add__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          }
          if (lhsValue instanceof PyjTuple lhsTuple && rhsValue instanceof PyjTuple rhsTuple) {
            int lhsLen = lhsTuple.__len__();
            int rhsLen = rhsTuple.__len__();
            Object[] array = new Object[lhsLen + rhsLen];
            System.arraycopy(lhsTuple.getJavaArray(), 0, array, 0, lhsLen);
            System.arraycopy(rhsTuple.getJavaArray(), 0, array, lhsLen, rhsLen);
            return new PyjTuple(array);
          }
          break;
        case SUB:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__sub__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else {
            return Numbers.subtract((Number) lhsValue, (Number) rhsValue);
          }
        case MUL:
          if (lhsValue instanceof String lhsString && rhsValue instanceof Integer rhsInt) {
            return lhsString.repeat(rhsInt);
          } else if (lhsValue instanceof Integer lhsInt && rhsValue instanceof String rhsString) {
            return rhsString.repeat(lhsInt);
          } else if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__mul__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else {
            return Numbers.multiply((Number) lhsValue, (Number) rhsValue);
          }
        case DIV:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__truediv__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else if (lhsValue instanceof Number lhsNum && rhsValue instanceof Number rhsNum) {
            return Numbers.divide(lhsNum, rhsNum);
          }
          break;
        case FLOOR_DIV:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__floordiv__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else if (lhsValue instanceof Number lhsNum && rhsValue instanceof Number rhsNum) {
            return Numbers.floorDiv(lhsNum, rhsNum);
          }
          break;
        case POW:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__pow__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else if (lhsValue instanceof Number lhsNum && rhsValue instanceof Number rhsNum) {
            double d = Math.pow(lhsNum.doubleValue(), rhsNum.doubleValue());
            long l = (long) d;
            return l == d ? fitIntegralValue(l) : (Number) d;
          }
          break;
        case MOD:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__mod__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else if (lhsValue instanceof String lhsString) {
            if (rhsValue instanceof PyjTuple tuple) {
              return String.format(
                  lhsString, StreamSupport.stream(tuple.spliterator(), false).toArray());
            } else {
              return String.format(lhsString, rhsValue);
            }
          } else if (lhsValue instanceof Number lhsNum && rhsValue instanceof Number rhsNum) {
            return Numbers.pyMod(lhsNum, rhsNum);
          }
          break;
        case LSHIFT:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__lshift__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else {
            return convertLongToUnsignedIntIfFits(
                checkNumberAsLong(lhsValue) << checkNumberAsLong(rhsValue));
          }
          break;
        case RSHIFT:
          if (lhsValue instanceof PyjObject pyjObject) {
            var result = pyjObject.callMethod(context.globals, "__rshift__", rhsValue);
            if (result != PyjObject.UNDEFINED_RESULT) {
              return result;
            }
          } else {
            return convertLongToUnsignedIntIfFits(
                checkNumberAsLong(lhsValue) >>> checkNumberAsLong(rhsValue));
          }
          break;
      }
      throw new UnsupportedOperationException(
          String.format(
              "Binary op not supported: %s %s %s",
              getSimpleTypeName(lhsValue), op.symbol(), getSimpleTypeName(rhsValue)));
    }

    static long checkNumberAsLong(Object value) {
      if (value instanceof Number number && (number instanceof Long || number instanceof Integer)) {
        return number.longValue();
      } else {
        throw new IllegalArgumentException(
            "Unexpected operand type for bit-shift operation: " + value.getClass());
      }
    }

    static Number convertLongToUnsignedIntIfFits(Long longValue) {
      if (longValue > MAX_UNSIGNED_32_BIT_INTEGER || longValue < Integer.MIN_VALUE) {
        return longValue;
      } else {
        return longValue.intValue();
      }
    }

    @Override
    public String toString() {
      return String.format("(%s %s %s)", lhs, op.symbol(), rhs);
    }
  }

  static String getSimpleTypeName(Object value) {
    if (value == null) {
      return "NoneType";
    } else if (value instanceof PyjObject pyjObject) {
      return pyjObject.__class__.name;
    } else {
      return value.getClass().getSimpleName();
    }
  }

  private static final long MAX_UNSIGNED_32_BIT_INTEGER = 0xFFFFFFFFL;

  public record SliceExpression(
      Optional<Expression> start, Optional<Expression> stop, Optional<Expression> step)
      implements Expression {}

  public static class Slice {
    public final Integer start;
    public final Integer stop;
    public final Integer step;

    public Slice(Integer start, Integer stop, Integer step) {
      this.start = start;
      this.stop = stop;
      this.step = step;
    }

    @Override
    public String toString() {
      return "slice(%s, %s, %s)"
          .formatted(
              PyjObjects.toString(start), PyjObjects.toString(stop), PyjObjects.toString(step));
    }

    public ResolvedSliceIndices resolveIndices(int sequenceLength) {
      if (sequenceLength < 0) {
        throw new IllegalArgumentException(
            "length should not be negative (got %d)".formatted(sequenceLength));
      }
      int normStep = step == null ? 1 : step;
      if (normStep == 0) {
        throw new IllegalArgumentException("slice step cannot be zero");
      }
      int defaultStart = normStep > 0 ? 0 : sequenceLength - 1;
      int defaultStop = normStep > 0 ? sequenceLength : -1;
      int lower = normStep > 0 ? 0 : -1;
      int upper = normStep > 0 ? sequenceLength : sequenceLength - 1;
      int normStart = normalizeIndex(start, defaultStart, sequenceLength, lower, upper);
      int normStop = normalizeIndex(stop, defaultStop, sequenceLength, lower, upper);
      return new ResolvedSliceIndices(normStart, normStop, normStep);
    }

    private static int normalizeIndex(
        Integer index, int defaultIndex, int sequenceLength, int lower, int upper) {
      if (index == null) {
        return defaultIndex;
      }
      int resolved = index < 0 ? sequenceLength + index : index;
      if (resolved < lower) {
        return lower;
      } else if (resolved > upper) {
        return upper;
      }
      return resolved;
    }

    public static int resolveIndex(int i, int length) {
      return i < 0 ? length + i : i;
    }

    static <T> ArrayList<T> sliceList(List<T> list, ResolvedSliceIndices slice) {
      int len = slice.length();
      var result = new ArrayList<T>(len);
      if (slice.step() == 1) {
        if (len > 0) {
          result.addAll(list.subList(slice.start(), slice.stop()));
        }
      } else {
        for (int k = 0, i = slice.start(); k < len; ++k, i += slice.step()) {
          result.add(list.get(i));
        }
      }
      return result;
    }
  }

  /** Slice indices resolved for a particular length sequence. */
  public record ResolvedSliceIndices(int start, int stop, int step) {
    public ResolvedSliceIndices {
      if (step == 0) {
        throw new IllegalArgumentException("slice step cannot be zero");
      }
    }

    public int length() {
      if (step > 0) {
        if (start >= stop) {
          return 0;
        }
        return (int) (((long) stop - start - 1) / step + 1);
      } else {
        if (start <= stop) {
          return 0;
        }
        return (int) (((long) start - stop - 1) / -(long) step + 1);
      }
    }
  }

  public record ArrayIndex(Expression array, Expression index) implements Expression {
    public static Object getItem(Object arrayValue, Object indexValue) {
      if (arrayValue == null || indexValue == null) {
        throw new NullPointerException(
            String.format("%s[%s]", getSimpleTypeName(arrayValue), getSimpleTypeName(indexValue)));
      }

      if (arrayValue instanceof ItemGetter itemGetter) {
        return itemGetter.__getitem__(indexValue);
      } else if (arrayValue.getClass().isArray()) {
        if (indexValue instanceof Slice sliceValue) {
          var slice = sliceValue.resolveIndices(Array.getLength(arrayValue));
          int len = slice.length();
          Object copiedArray = Array.newInstance(arrayValue.getClass().getComponentType(), len);
          if (slice.step() == 1) {
            if (len > 0) {
              System.arraycopy(arrayValue, slice.start(), copiedArray, 0, len);
            }
          } else {
            for (int k = 0, i = slice.start(); k < len; ++k, i += slice.step()) {
              Array.set(copiedArray, k, Array.get(arrayValue, i));
            }
          }
          return copiedArray;
        } else {
          int intKey =
              Slice.resolveIndex(((Number) indexValue).intValue(), Array.getLength(arrayValue));
          return Array.get(arrayValue, intKey);
        }
      } else if (arrayValue instanceof List list) {
        if (indexValue instanceof Slice sliceValue) {
          var slice = sliceValue.resolveIndices(list.size());
          return Slice.sliceList(list, slice);
        } else {
          int intKey = Slice.resolveIndex(((Number) indexValue).intValue(), list.size());
          return list.get(intKey);
        }
      } else if (arrayValue instanceof Map map) {
        return map.get(indexValue);
      } else if (arrayValue instanceof String string) {
        if (indexValue instanceof Slice sliceValue) {
          var slice = sliceValue.resolveIndices(string.length());
          int len = slice.length();
          if (len == 0) {
            return "";
          } else if (slice.step() == 1) {
            return string.substring(slice.start(), slice.stop());
          } else {
            var sb = new StringBuilder(len);
            for (int k = 0, i = slice.start(); k < len; ++k, i += slice.step()) {
              sb.append(string.charAt(i));
            }
            return sb.toString();
          }
        } else {
          return String.valueOf(
              string.charAt(Slice.resolveIndex((Integer) indexValue, string.length())));
        }
      } else if (enableSimplifiedJsonSyntax && arrayValue instanceof JsonArray jsonArray) {
        if (indexValue instanceof Slice sliceValue) {
          var list = jsonArray.asList();
          var slice = sliceValue.resolveIndices(list.size());
          return Slice.sliceList(list, slice);
        } else {
          int intKey = Slice.resolveIndex(((Number) indexValue).intValue(), jsonArray.size());
          return unboxJsonPrimitive(jsonArray.get(intKey));
        }
      }

      throw new IllegalArgumentException(
          String.format("'%s' is not subscriptable", getSimpleTypeName(arrayValue)));
    }

    @Override
    public String toString() {
      return String.format("%s[%s]", array, index);
    }
  }

  public record IfExpression(Expression test, Expression body, Expression orElse)
      implements Expression {
    @Override
    public String toString() {
      return String.format("%s if %s else %s", body, test, orElse);
    }
  }

  public static class InterpreterException extends RuntimeException {
    private final String shortMessage;

    public InterpreterException(String shortMessage, String fullMessage) {
      super(fullMessage);
      this.shortMessage = shortMessage;
    }

    /** Gets a short version of the error message suitable for space-constrained output. */
    public String getShortMessage() {
      return shortMessage;
    }
  }

  public static class TypeChecker {
    public static class Diagnostics {
      private final java.util.function.Function<String, String> toPrettyClassName;
      private final StringBuilder shortOutput = new StringBuilder();
      private final StringBuilder fullOutput = new StringBuilder();
      private int superclassTraversalDepth = 0;
      private JavaAccessPolicy.AccessRequest accessDeniedRequest = null;

      public Diagnostics(java.util.function.Function<String, String> toPrettyClassName) {
        this.toPrettyClassName = toPrettyClassName;
      }

      public void recordAccessDenied(JavaAccessPolicy.AccessRequest request) {
        if (this.accessDeniedRequest == null) {
          this.accessDeniedRequest = request;
        }
      }

      public JavaAccessPolicy.AccessRequest accessDeniedRequest() {
        return accessDeniedRequest;
      }

      public void append(String message) {
        fullOutput.append(message);
        if (superclassTraversalDepth == 0) {
          shortOutput.append(message);
        }
      }

      public void startTraversingSuperclasses() {
        ++superclassTraversalDepth;
      }

      public void stopTraversingSuperclasses() {
        --superclassTraversalDepth;
      }

      public InterpreterException createTruncatedException() {
        String shortened = shortOutput.toString();
        return new InterpreterException(shortened, shortened);
      }

      public InterpreterException createException() {
        return new InterpreterException(shortOutput.toString(), fullOutput.toString());
      }

      /**
       * Generates a debug string representation of a method or constructor call.
       *
       * <p>Generates a string suitable for a constructor call if {@code methodName} is empty.
       * Otherwise generates a string for a method call.
       */
      public String getDebugInvocationString(
          String className, Optional<String> methodName, Class<?>[] paramTypes) {
        String invocation =
            String.format(
                "%s%s(%s)",
                className,
                methodName.map(s -> "." + s).orElse(""),
                Arrays.stream(paramTypes)
                    .map(t -> t == null ? "null" : t.getName())
                    .collect(joining(", ")));

        String invocationWithPrettyNames =
            String.format(
                "%s%s(%s)",
                toPrettyClassName.apply(className),
                methodName.map(s -> "." + s).orElse(""),
                Arrays.stream(paramTypes)
                    .map(t -> t == null ? "null" : toPrettyClassName.apply(t.getName()))
                    .collect(joining(", ")));

        if (!invocation.equals(invocationWithPrettyNames)) {
          invocation += " [Mapped names: " + invocationWithPrettyNames + "]";
        }
        return invocation;
      }
    }

    public static Class<?>[] getTypes(Object[] params) {
      Class<?>[] types = new Class<?>[params.length];
      for (int i = 0; i < params.length; ++i) {
        Object param = params[i];
        types[i] = param == null ? null : param.getClass();
      }
      return types;
    }

    static Object unwrapJavaString(Object object) {
      if (object instanceof JavaString jstring) {
        return jstring.string();
      } else {
        return object;
      }
    }

    private static void unwrapJavaStrings(Object[] objects) {
      for (int i = 0; i < objects.length; ++i) {
        if (objects[i] instanceof JavaString jstring) {
          objects[i] = jstring.string();
        }
      }
    }

    /** Convert numeric params to float for formal float params. */
    private static void convertFloatParams(List<Integer> floatParamIndices, Object[] objects) {
      for (int index : floatParamIndices) {
        if (objects[index] instanceof Number number) {
          objects[index] = number.floatValue();
        }
      }
    }

    // paramTypes is destructive because it can overwrite type like JavaString -> String
    public static Optional<MethodInvoker> findBestMatchingMethod(
        Class<?> clazz,
        boolean isStaticMethod,
        BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames,
        String methodName,
        Class<?>[] paramTypes,
        Diagnostics diagnostics) {
      return findBestMatchingMethod(
          clazz,
          isStaticMethod,
          toRuntimeMethodNames,
          className -> className,
          JavaAccessPolicy.allowAll(),
          methodName,
          paramTypes,
          diagnostics);
    }

    // paramTypes is destructive because it can overwrite type like JavaString -> String
    public static Optional<MethodInvoker> findBestMatchingMethod(
        Class<?> clazz,
        boolean isStaticMethod,
        BiFunction<Class<?>, String, Set<String>> toRuntimeMethodNames,
        java.util.function.Function<String, String> toPrettyClassName,
        JavaAccessPolicy accessPolicy,
        String methodName,
        Class<?>[] paramTypes,
        Diagnostics diagnostics) {

      // Translate Java string methods to Pyjinn string methods. When no Pyjinn str method matches,
      // intentionally fall back to java.lang.String methods below (subject to any reflection
      // access-control policy in findBestMatchingExecutable).
      if (clazz == String.class) {
        var strMethod = PyjString.translateStringMethod(isStaticMethod, methodName, paramTypes);
        if (strMethod.isPresent()) {
          return strMethod;
        }
      }

      final boolean isObjectJavaStringWrapper = clazz == JavaString.class;
      if (isObjectJavaStringWrapper) {
        clazz = String.class;
      }

      // Unwrap JavaString wrappers to expose plain ol' String.
      boolean hasJavaStringParam = false;
      for (int i = 0; i < paramTypes.length; ++i) {
        if (paramTypes[i] == JavaString.class) {
          paramTypes[i] = String.class;
          hasJavaStringParam = true;
          break;
        }
      }
      final boolean hasAnyJavaStringParams = hasJavaStringParam;

      if (diagnostics != null) {
        diagnostics.append(
            "Resolving %smethod call for %s.%s()\n"
                .formatted(isStaticMethod ? "static " : "", clazz.getSimpleName(), methodName));
      }
      logger.log(
          "Searching '%s' for method named '%s' with param length %d",
          clazz, methodName, paramTypes.length);
      Optional<Method> bestMethod =
          findBestMatchingExecutable(
              clazz,
              c -> {
                var names = toRuntimeMethodNames.apply(c, methodName);
                logger.log("  mapped '%s' method '%s' to: %s", c, methodName, names);
                if (diagnostics != null) {
                  if (names.size() != 1 || !names.contains(methodName)) {
                    diagnostics.append(
                        "- mapped '%s' method '%s' to %s\n".formatted(c, methodName, names));
                  }
                }
                return names;
              },
              Class<?>::getMethods,
              (method, runtimeMethodNames) ->
                  Modifier.isStatic(method.getModifiers()) == isStaticMethod
                      && runtimeMethodNames.contains(method.getName()),
              method ->
                  new JavaAccessPolicy.AccessRequest(
                      JavaAccessPolicy.AccessKind.METHOD,
                      toPrettyClassName.apply(method.getDeclaringClass().getName()),
                      methodName,
                      method.getDeclaringClass()),
              accessPolicy,
              paramTypes,
              /* traverseSuperclasses= */ true,
              diagnostics);
      if (diagnostics != null) {
        if (bestMethod.isEmpty()) {
          diagnostics.append("No matching method found in class, superclass, or interfaces:\n  ");
          diagnostics.append(
              diagnostics.getDebugInvocationString(
                  clazz.getName(), Optional.of(methodName), paramTypes));
        } else {
          diagnostics.append("Found matching method:\n  ");
          diagnostics.append(bestMethod.get().toString());
        }
      }

      List<Integer> floatParams = null;
      if (bestMethod.isPresent()) {
        Method m = bestMethod.get();
        Class<?>[] formalParams = m.getParameterTypes();
        for (int i = 0; i < formalParams.length; ++i) {
          if (formalParams[i] == float.class || formalParams[i] == Float.class) {
            if (floatParams == null) {
              floatParams = new ArrayList<>();
            }
            floatParams.add(i);
          }
        }
      }
      final List<Integer> floatParamIndices = floatParams;

      return bestMethod.map(
          method -> {
            // Compute requiresFunctionalParamPromotion before this invoker gets inserted into the
            // cache.
            boolean requiresFunctionalParamPromotion =
                InterfaceProxy.requiresFunctionalParamPromotion(method, paramTypes);
            return (Environment env, Object object, Object[] params) -> {
              if (env != null && requiresFunctionalParamPromotion) {
                InterfaceProxy.promoteFunctionalParams(env, method, params);
              }
              if (isObjectJavaStringWrapper) {
                object = unwrapJavaString(object);
              }
              if (hasAnyJavaStringParams) {
                unwrapJavaStrings(params);
              }
              if (floatParamIndices != null) {
                convertFloatParams(floatParamIndices, params);
              }
              return method.invoke(isStaticMethod ? null : object, params);
            };
          });
    }

    // paramTypes is destructive because it can overwrite type like JavaString -> String
    public static Optional<ConstructorInvoker> findBestMatchingConstructor(
        Class<?> clazz, Class<?>[] paramTypes, Diagnostics diagnostics) {
      return findBestMatchingConstructor(
          clazz, className -> className, JavaAccessPolicy.allowAll(), paramTypes, diagnostics);
    }

    // paramTypes is destructive because it can overwrite type like JavaString -> String
    public static Optional<ConstructorInvoker> findBestMatchingConstructor(
        Class<?> clazz,
        java.util.function.Function<String, String> toPrettyClassName,
        JavaAccessPolicy accessPolicy,
        Class<?>[] paramTypes,
        Diagnostics diagnostics) {
      // Unwrap JavaString wrappers to expose plain ol' String.
      boolean hasJavaStringParam = false;
      for (int i = 0; i < paramTypes.length; ++i) {
        if (paramTypes[i] == JavaString.class) {
          paramTypes[i] = String.class;
          hasJavaStringParam = true;
          break;
        }
      }
      final boolean hasAnyJavaStringParams = hasJavaStringParam;

      if (diagnostics != null) {
        diagnostics.append("Resolving constructor call for ");
        diagnostics.append(clazz.getName());
        diagnostics.append(".\n");
      }
      logger.log("Searching '%s' for ctor with param length %d", clazz, paramTypes.length);
      var bestCtor =
          findBestMatchingExecutable(
              clazz,
              c -> null,
              Class<?>::getConstructors,
              (c, p) -> true,
              ctor ->
                  new JavaAccessPolicy.AccessRequest(
                      JavaAccessPolicy.AccessKind.CONSTRUCTOR,
                      toPrettyClassName.apply(ctor.getDeclaringClass().getName()),
                      "<init>",
                      ctor.getDeclaringClass()),
              accessPolicy,
              paramTypes,
              /* traverseSuperclasses= */ false,
              diagnostics);
      if (diagnostics != null) {
        if (bestCtor.isEmpty()) {
          diagnostics.append("No matching constructor found:\n  ");
          diagnostics.append(
              diagnostics.getDebugInvocationString(clazz.getName(), Optional.empty(), paramTypes));
        } else {
          diagnostics.append("Found matching constructor:\n  ");
          diagnostics.append(bestCtor.get().toString());
        }
      }

      return bestCtor.map(
          ctor -> {
            // Compute requiresFunctionalParamPromotion before this invoker gets inserted into the
            // cache.
            boolean requiresFunctionalParamPromotion =
                InterfaceProxy.requiresFunctionalParamPromotion(ctor, paramTypes);
            return (Environment env, Object[] params) -> {
              if (env != null && requiresFunctionalParamPromotion) {
                InterfaceProxy.promoteFunctionalParams(env, ctor, params);
              }
              if (hasAnyJavaStringParams) {
                unwrapJavaStrings(params);
              }
              return ctor.newInstance(params);
            };
          });
    }

    private static <T extends Executable, U> Optional<T> findBestMatchingExecutable(
        Class<?> clazz,
        java.util.function.Function<Class<?>, U> perClassDataFactory,
        java.util.function.Function<Class<?>, T[]> executableGetter,
        BiPredicate<T, U> filter,
        java.util.function.Function<T, JavaAccessPolicy.AccessRequest> accessRequestFactory,
        JavaAccessPolicy accessPolicy,
        Class<?>[] paramTypes,
        boolean traverseSuperclasses,
        Diagnostics diagnostics) {
      if (isJvmAccessible(clazz)) {
        U perClassData = perClassDataFactory.apply(clazz);
        int bestScore = 0; // Zero means that no viable executable has been found.
        Optional<T> bestExecutable = Optional.empty();
        T[] executables = executableGetter.apply(clazz);
        if (diagnostics != null) {
          diagnostics.append(
              "Options considered in '%s': %d\n".formatted(clazz, executables.length));
        }
        for (T executable : executables) {
          if (filter.test(executable, perClassData)) {
            if (!isJvmAccessible(executable.getDeclaringClass())) {
              logger.log(
                  "    callable member of '%s' has inaccessible declaring class: %s",
                  clazz, executable);
              continue;
            }
            int score = getTypeCheckScore(executable.getParameterTypes(), paramTypes);
            if (score > 0) {
              var accessRequest = accessRequestFactory.apply(executable);
              if (!accessPolicy.isAllowed(accessRequest)) {
                logger.log(
                    "    callable member of '%s' denied by access policy: %s", clazz, executable);
                if (diagnostics != null) {
                  diagnostics.recordAccessDenied(accessRequest);
                  diagnostics.append("- access denied: %s\n".formatted(executable));
                }
                continue;
              }
            }
            if (score > bestScore) {
              bestScore = score;
              bestExecutable = Optional.of(executable);
            }
            logger.log("    callable member of '%s' with score %d: %s", clazz, score, executable);
            if (diagnostics != null) {
              if (score == 0) {
                diagnostics.append("- param mismatch: %s\n".formatted(executable));
              } else {
                diagnostics.append("- param match (score=%d): %s\n".formatted(score, executable));
              }
            }
          } else {
            logger.log("    callable member of '%s' not viable: %s", clazz, executable);
          }
        }
        if (diagnostics != null) {
          if (bestExecutable.isPresent()) {
            diagnostics.append("Best match: %s\n".formatted(bestExecutable.get()));
          }
        }
        if (bestExecutable.isPresent()) {
          return bestExecutable;
        }
      }

      if (traverseSuperclasses) {
        if (diagnostics != null) {
          diagnostics.startTraversingSuperclasses();
          if (clazz.getInterfaces().length > 0 || clazz.getSuperclass() != null) {
            diagnostics.append("Traversed superclasses of '%s'...\n".formatted(clazz.getName()));
          }
        }
        try {
          for (var iface : clazz.getInterfaces()) {
            logger.log("  searching interface '%s'", iface);
            var viableExecutable =
                findBestMatchingExecutable(
                    iface,
                    perClassDataFactory,
                    executableGetter,
                    filter,
                    accessRequestFactory,
                    accessPolicy,
                    paramTypes,
                    true,
                    diagnostics);
            if (viableExecutable.isPresent()) {
              return viableExecutable;
            }
          }
          var superclass = clazz.getSuperclass();
          if (superclass != null) {
            logger.log("  searching superclass '%s'", superclass);
            return findBestMatchingExecutable(
                superclass,
                perClassDataFactory,
                executableGetter,
                filter,
                accessRequestFactory,
                accessPolicy,
                paramTypes,
                true,
                diagnostics);
          }
        } finally {
          if (diagnostics != null) {
            diagnostics.stopTraversingSuperclasses();
          }
        }
      }

      return Optional.empty();
    }

    private static final int PUBLIC_MODIFIER = 0x1;

    private static boolean isPublic(Class<?> clss) {
      // See defintion of modifiers in the JVM spec:
      // https://docs.oracle.com/javase/specs/jvms/se7/html/jvms-4.html#jvms-4.1-200-E.1
      return (clss.getModifiers() & PUBLIC_MODIFIER) != 0;
    }

    /**
     * Returns whether {@code clazz} can be accessed reflectively by {@link Script} under JVM
     * visibility and JPMS module export rules.
     */
    static boolean isJvmAccessible(Class<?> clazz) {
      for (Class<?> c = clazz; c != null; c = c.getEnclosingClass()) {
        if (!isPublic(c)) {
          return false;
        }
      }
      String pkg = clazz.getPackageName();
      return pkg.isEmpty() || clazz.getModule().isExported(pkg, Script.class.getModule());
    }

    /**
     * Computes a score for how well {@code paramValues} matches the {@code formalParamTypes}.
     *
     * <p>Add 1 point for a param requiring narrowing floating-point conversion (double to float), 2
     * points for a param requiring widening numeric conversion or integer conversion to floating
     * point (int to long, int or long to float or double, or float to double), 3 points for a param
     * that's an exact match. Return value of 0 indicates that {@code paramValues} are incompatible
     * with {@code formalParamTypes}.
     */
    private static int getTypeCheckScore(Class<?>[] formalParamTypes, Class<?>[] paramTypes) {
      if (formalParamTypes.length != paramTypes.length) {
        return 0;
      }

      // Start score at 1 so it's non-zero if there's an exact match of no params.
      int score = 1;

      for (int i = 0; i < formalParamTypes.length; ++i) {
        Class<?> formalType = promotePrimitiveType(formalParamTypes[i]);
        Class<?> actualType = paramTypes[i];
        if (actualType == null) {
          // null is convertible to everything except primitive types.
          if (formalType != formalParamTypes[i]) {
            return 0;
          }
          if (formalType.isArray()) {
            score += 2;
          } else {
            score += 3;
          }
          continue;
        }
        if (actualType == formalType) {
          score += 3;
          continue;
        }
        if (actualType == JavaString.class && formalType.isAssignableFrom(String.class)) {
          // JavaString auto-converts to String.
          score += 3;
          continue;
        }
        if (actualType == Double.class && formalType == Float.class) {
          score += 1;
          continue;
        }
        if (Number.class.isAssignableFrom(formalType)
            && Number.class.isAssignableFrom(actualType)) {
          int numericConversionScore = getNumericConversionScore(actualType, formalType);
          if (numericConversionScore > 0) {
            score += numericConversionScore;
            continue;
          }
        }
        // Allow implementations of Function to be passed to params expecting an interface, but
        // don't boost the score for this iffy conversion.
        if (Function.class.isAssignableFrom(actualType) && formalType.isInterface()) {
          continue;
        }
        if (!formalType.isAssignableFrom(actualType)) {
          return 0;
        }
      }
      return score;
    }

    private static Class<?> promotePrimitiveType(Class<?> type) {
      if (type == boolean.class) {
        return Boolean.class;
      } else if (type == byte.class) {
        return Byte.class;
      } else if (type == short.class) {
        return Short.class;
      } else if (type == int.class) {
        return Integer.class;
      } else if (type == long.class) {
        return Long.class;
      } else if (type == float.class) {
        return Float.class;
      } else if (type == double.class) {
        return Double.class;
      } else if (type == char.class) {
        return Character.class;
      } else {
        return type;
      }
    }

    private static int getNumericConversionScore(Class<?> from, Class<?> to) {
      // Add 1 point for a param requiring narrowing float-point conversion (double to float) 2
      // points for a param requiring widening numeric conversion or integer conversion to floating
      // point (int to long, int or long to float or double, or float to double), 3 points for a
      // param that's an exact match. Return value of 0 indicates that there's no viable conversion
      // from floating point to integral type.
      int fromTypeId = getNumericTypeId(from);
      int toTypeId = getNumericTypeId(to);
      if (fromTypeId == toTypeId) {
        return 3;
      } else if (fromTypeId < toTypeId) {
        return 2;
      } else if (toTypeId >= FLOAT_TYPE_ID) {
        return 1;
      } else {
        return 0;
      }
    }

    private static final int BYTE_TYPE_ID = 1;
    private static final int SHORT_TYPE_ID = 2;
    private static final int INT_TYPE_ID = 3;
    private static final int LONG_TYPE_ID = 4;
    private static final int FLOAT_TYPE_ID = 5;
    private static final int DOUBLE_TYPE_ID = 6;

    private static int getNumericTypeId(Class<?> type) {
      if (type == Double.class || type == double.class) {
        return DOUBLE_TYPE_ID;
      } else if (type == Float.class || type == float.class) {
        return FLOAT_TYPE_ID;
      } else if (type == Long.class || type == long.class) {
        return LONG_TYPE_ID;
      } else if (type == Integer.class || type == int.class) {
        return INT_TYPE_ID;
      } else if (type == Short.class || type == short.class) {
        return SHORT_TYPE_ID;
      } else if (type == Byte.class || type == byte.class) {
        return BYTE_TYPE_ID;
      } else {
        return 0;
      }
    }

    public String getDebugMethodCallString(
        SymbolCache symbolCache, Class<?> type, String methodName, Object[] params) {
      String method =
          String.format(
              "%s.%s(%s)",
              type.getName(),
              methodName,
              Arrays.stream(params)
                  .map(
                      v ->
                          v == null
                              ? "null"
                              : "(%s) %s".formatted(v.getClass().getName(), PyjObjects.toRepr(v)))
                  .collect(joining(", ")));

      String methodWithPrettyNames =
          String.format(
              "%s.%s(%s)",
              symbolCache.getPrettyClassName(type.getName()),
              methodName,
              Arrays.stream(params)
                  .map(
                      v ->
                          v == null
                              ? "null"
                              : "(%s) %s"
                                  .formatted(
                                      symbolCache.getPrettyClassName(v.getClass().getName()),
                                      PyjObjects.toRepr(v)))
                  .collect(joining(", ")));

      if (!method.equals(methodWithPrettyNames)) {
        method += " [Mapped names: " + methodWithPrettyNames + "]";
      }
      return method;
    }
  }

  public record ListComprehension(
      Expression transform, Expression target, Expression iter, List<Expression> ifs)
      implements Expression {
    public ListComprehension {
      ForBlock.validateTarget(target);
    }

    @Override
    public String toString() {
      var out = new StringBuilder("[");
      out.append(transform.toString());
      out.append(" for ");
      out.append(target.toString());
      out.append(" in ");
      out.append(iter.toString());
      out.append(ifs.stream().map(i -> " if " + i.toString()).collect(joining()));
      out.append("]");
      return out.toString();
    }
  }

  public record TupleLiteral(List<Expression> elements) implements Expression {
    @Override
    public String toString() {
      return elements.size() == 1
          ? String.format("(%s,)", elements.get(0))
          : elements.stream().map(Object::toString).collect(joining(", ", "(", ")"));
    }
  }

  public record ListLiteral(List<Expression> elements) implements Expression {
    @Override
    public String toString() {
      return elements.stream().map(Object::toString).collect(joining(", ", "[", "]"));
    }
  }

  public record SetLiteral(List<Expression> elements) implements Expression {
    @Override
    public String toString() {
      if (elements.isEmpty()) {
        return "set()";
      } else {
        return elements.stream().map(Object::toString).collect(joining(", ", "{", "}"));
      }
    }
  }

  public interface Lengthable extends Iterable<Object> {
    int __len__();
  }

  public interface ItemGetter extends Lengthable {
    Object __getitem__(Object key);

    default int resolveIndex(int i) {
      return Slice.resolveIndex(i, __len__());
    }
  }

  public interface ItemSetter {
    void __setitem__(Object key, Object value);
  }

  public interface ItemContainer {
    boolean __contains__(Object item);
  }

  public interface ItemDeleter {
    void __delitem__(Object key);
  }

  public static class PyjList extends PyjObject
      implements ItemGetter, ItemSetter, ItemContainer, ItemDeleter, Comparable<PyjList> {
    private final List<Object> list;

    private static final Identifier LIST_CTOR_GENERATOR_VAR = new Identifier("__generator__");
    private static final Code LIST_CTOR_CODE;

    static {
      final var tempVar = new Identifier("__temp__");
      LIST_CTOR_CODE = new Code();
      Compiler.compileAsExpression(
          new ListComprehension(tempVar, tempVar, LIST_CTOR_GENERATOR_VAR, /* ifs= */ List.of()),
          LIST_CTOR_CODE);
      LIST_CTOR_CODE.addInstruction(-1, new Instruction.FunctionReturn());
      LIST_CTOR_CODE.variableNames = List.of(LIST_CTOR_GENERATOR_VAR.name());
      LIST_CTOR_CODE.variableNameToIndex =
          name -> name.equals(LIST_CTOR_GENERATOR_VAR.name()) ? 0 : null;
    }

    static final PyjClass TYPE =
        new PyjClass(
            "list",
            /* ctor= */ (IncrementalFunction)
                (Context context, Object[] params) -> {
                  Function.expectMaxParams(params, 1, "list");
                  if (params.length == 0) {
                    context.pushData(new PyjList());
                    ++context.ip;
                    return context;
                  } else if (params[0] instanceof Generator generator) {
                    var ctorContext =
                        new Context(context.globals, context, context.globals, LIST_CTOR_CODE);
                    ctorContext.setVariable(LIST_CTOR_GENERATOR_VAR, generator);
                    ctorContext.enterFunction("<list>", -1);
                    return ctorContext;
                  } else {
                    @SuppressWarnings("unchecked")
                    Iterable<Object> iterable = (Iterable<Object>) getIterable(params[0]);
                    // Stream.toList() returns immutable list, so using Stream.collect(toList()) for
                    // mutable List.
                    context.pushData(
                        new PyjList(
                            StreamSupport.stream(iterable.spliterator(), false).collect(toList())));
                    ++context.ip;
                    return context;
                  }
                });

    public PyjList() {
      this(new ArrayList<>());
    }

    public PyjList(List<Object> list) {
      super(TYPE, PyjDict.EMPTY);
      this.list = list;
    }

    // Package-private for access from JavaList().
    List<Object> getJavaList() {
      return list;
    }

    @Override
    public boolean equals(Object value) {
      return value instanceof PyjList pyList && this.list.equals(pyList.list);
    }

    @Override
    public int compareTo(PyjList other) {
      if (this.list == other.list) {
        return 0;
      }
      int minLength = Math.min(this.list.size(), other.list.size());
      for (int i = 0; i < minLength; ++i) {
        var thisElement = this.list.get(i);
        var otherElement = other.list.get(i);
        if (thisElement != otherElement) {
          int elementComparison = pyjCompare(thisElement, otherElement);
          if (elementComparison != 0) {
            return elementComparison;
          }
        }
      }
      return this.list.size() - other.list.size();
    }

    @Override
    public Iterator<Object> iterator() {
      return list.iterator();
    }

    @Override
    public String toString() {
      return list.stream().map(PyjObjects::toString).collect(joining(", ", "[", "]"));
    }

    public PyjList __add__(Object value) {
      PyjList newList = copy();
      if (value instanceof PyjList pyList) {
        newList.list.addAll(pyList.list);
      } else if (value instanceof List<?> list) {
        newList.list.addAll(list);
      } else {
        throw new IllegalArgumentException(
            String.format(
                "can only concatenate list (not \"%s\") to list",
                value == null ? "None" : value.getClass().getName()));
      }
      return newList;
    }

    @Override
    public boolean __contains__(Object key) {
      return list.contains(key);
    }

    @Override
    public void __delitem__(Object key) {
      deleteItem(list, key);
    }

    static void deleteItem(List<?> list, Object key) {
      if (key instanceof Integer i) {
        list.remove((int) i); // cast to int for remove(int) instead of remove(Object)
      } else if (key instanceof Slice slice) {
        deleteSlice(list, slice.resolveIndices(list.size()));
      } else {
        throw new IllegalArgumentException(
            "Expected del subscript to be int or slice but got " + getSimpleTypeName(key));
      }
    }

    private static <T> void deleteSlice(List<T> list, ResolvedSliceIndices indices) {
      int len = indices.length();
      if (len == 0) {
        return;
      }
      if (indices.step() == 1) {
        list.subList(indices.start(), indices.stop()).clear();
      } else if (indices.step() == -1) {
        list.subList(indices.stop() + 1, indices.start() + 1).clear();
      } else if (len == 1) {
        list.remove(indices.start());
      } else {
        int stride = indices.step() > 0 ? indices.step() : -indices.step();
        int first =
            indices.step() > 0 ? indices.start() : indices.start() + (len - 1) * indices.step();
        if (list instanceof RandomAccess) {
          int nextDelete = first;
          int deleted = 0;
          int write = first;
          int size = list.size();
          for (int read = first; read < size; ++read) {
            if (deleted < len && read == nextDelete) {
              ++deleted;
              nextDelete += stride;
            } else {
              list.set(write++, list.get(read));
            }
          }
          list.subList(write, size).clear();
        } else {
          var iter = list.listIterator(first);
          int index = first;
          int nextDelete = first;
          int deleted = 0;
          while (iter.hasNext() && deleted < len) {
            iter.next();
            if (index == nextDelete) {
              iter.remove();
              ++deleted;
              nextDelete += stride;
            }
            ++index;
          }
        }
      }
    }

    public boolean __eq__(Object value) {
      return this.equals(value);
    }

    public boolean __ne__(Object value) {
      return !this.equals(value);
    }

    public void __iadd__(Object value) {
      if (value instanceof PyjList pyList) {
        this.list.addAll(pyList.list);
      } else if (value instanceof List<?> list) {
        this.list.addAll(list);
      } else {
        throw new IllegalArgumentException(
            String.format(
                "can only concatenate list (not \"%s\") to list",
                value == null ? "None" : value.getClass().getName()));
      }
    }

    @Override
    public int __len__() {
      return list.size();
    }

    @Override
    public Object __getitem__(Object key) {
      if (key instanceof Integer i) {
        return list.get(Slice.resolveIndex(i, __len__()));
      } else if (key instanceof Slice sliceValue) {
        var slice = sliceValue.resolveIndices(list.size());
        return new PyjList(Slice.sliceList(list, slice));
      }
      throw new IllegalArgumentException(
          String.format(
              "list indices must be integers or slices of integers, not %s (%s)",
              key.getClass().getName(), key));
    }

    @Override
    public void __setitem__(Object key, Object value) {
      if (key instanceof Integer i) {
        list.set(i, value);
        return;
      }

      if (key instanceof Slice sliceValue) {
        setSlice(list, sliceValue, value);
        return;
      }

      throw new IllegalArgumentException(
          String.format(
              "list indices must be integers or slices, not %s (%s)", getSimpleTypeName(key), key));
    }

    static void setSlice(List<Object> list, Slice sliceValue, Object value) {
      var slice = sliceValue.resolveIndices(list.size());
      var items = snapshotIterable(value);
      int len = slice.length();
      if (slice.step() == 1) {
        if (len > 0) {
          list.subList(slice.start(), slice.stop()).clear();
        }
        list.addAll(slice.start(), items);
      } else {
        if (items.size() != len) {
          throw new IllegalArgumentException(
              "attempt to assign sequence of size %d to extended slice of size %d"
                  .formatted(items.size(), len));
        }
        for (int k = 0, i = slice.start(); k < len; ++k, i += slice.step()) {
          list.set(i, items.get(k));
        }
      }
    }

    private static ArrayList<Object> snapshotIterable(Object value) {
      if (value instanceof Collection<?> collection) {
        return new ArrayList<>(collection);
      } else if (value instanceof PyjList pyjList) {
        return new ArrayList<>(pyjList.getJavaList());
      } else {
        var sliceList = new ArrayList<Object>();
        for (var item : getIterable(value)) {
          sliceList.add(item);
        }
        return sliceList;
      }
    }

    public void append(Object object) {
      list.add(object);
    }

    public void clear() {
      list.clear();
    }

    public PyjList copy() {
      return new PyjList(new ArrayList<>(list));
    }

    public long count(Object value) {
      return list.stream().filter(o -> o.equals(value)).count();
    }

    public void extend(Iterable<?> iterable) {
      for (var value : iterable) {
        list.add(value);
      }
    }

    public int index(Object value) {
      int index = list.indexOf(value);
      if (index == -1) {
        throw new NoSuchElementException(String.format("%s is not in list", value));
      }
      return index;
    }

    public void insert(int index, Object object) {
      list.add(index, object);
    }

    public Object pop() {
      return list.remove(list.size() - 1);
    }

    public Object pop(int index) {
      return list.remove(index);
    }

    public void remove(Object value) {
      pop(index(value));
    }

    public void reverse() {
      Collections.reverse(list);
    }

    public void sort() {
      list.sort(null);
    }
  }

  public static class PyjSet extends PyjObject implements ItemContainer, Lengthable {
    private Set<Object> set;

    private static final Identifier SET_CTOR_GENERATOR_VAR = new Identifier("__generator__");
    private static final Code SET_CTOR_CODE;

    static {
      final var tempVar = new Identifier("__temp__");
      SET_CTOR_CODE = new Code();
      Compiler.compileAsExpression(
          new ListComprehension(tempVar, tempVar, SET_CTOR_GENERATOR_VAR, /* ifs= */ List.of()),
          SET_CTOR_CODE);
      SET_CTOR_CODE.addInstruction(-1, new Instruction.LoadSetFromList());
      SET_CTOR_CODE.addInstruction(-1, new Instruction.FunctionReturn());
      SET_CTOR_CODE.variableNames = List.of(SET_CTOR_GENERATOR_VAR.name());
      SET_CTOR_CODE.variableNameToIndex =
          name -> name.equals(SET_CTOR_GENERATOR_VAR.name()) ? 0 : null;
    }

    static final PyjClass TYPE =
        new PyjClass(
            "set",
            /* ctor= */ (IncrementalFunction)
                (Context context, Object[] params) -> {
                  Function.expectMaxParams(params, 1, "set");
                  if (params.length == 0) {
                    context.pushData(new PyjSet());
                    ++context.ip;
                    return context;
                  } else if (params[0] instanceof Generator generator) {
                    var ctorContext =
                        new Context(
                            context.globals, context, context.globals, PyjSet.SET_CTOR_CODE);
                    ctorContext.setVariable(PyjSet.SET_CTOR_GENERATOR_VAR, generator);
                    ctorContext.enterFunction("<set>", -1);
                    return ctorContext;
                  } else {
                    var iterable = (Iterable<?>) getIterable(params[0]);
                    context.pushData(
                        new PyjSet(
                            StreamSupport.stream(iterable.spliterator(), false).collect(toSet())));
                    ++context.ip;
                    return context;
                  }
                },
            /* instanceMethods= */ Map.of(
                "__lt__",
                (env, params) -> {
                  Function.expectNumParams(params, 2, "set.__lt__");
                  var lhs = (PyjSet) params[0];
                  var rhs = params[1];
                  if (!(rhs instanceof PyjSet || rhs instanceof Set<?>)) {
                    throw new IllegalArgumentException(
                        "'<' not supported between instances of 'set' and '%s'"
                            .formatted(getSimpleTypeName(rhs)));
                  }
                  return !lhs.equals(rhs) && lhs.issubset(rhs);
                },
                "__le__",
                (env, params) -> {
                  Function.expectNumParams(params, 2, "set.__le__");
                  var lhs = (PyjSet) params[0];
                  var rhs = params[1];
                  if (!(rhs instanceof PyjSet || rhs instanceof Set<?>)) {
                    throw new IllegalArgumentException(
                        "'<=' not supported between instances of 'set' and '%s'"
                            .formatted(getSimpleTypeName(rhs)));
                  }
                  return lhs.issubset(rhs);
                },
                "__gt__",
                (env, params) -> {
                  Function.expectNumParams(params, 2, "set.__gt__");
                  var lhs = (PyjSet) params[0];
                  var rhs = params[1];
                  if (!(rhs instanceof PyjSet || rhs instanceof Set<?>)) {
                    throw new IllegalArgumentException(
                        "'>' not supported between instances of 'set' and '%s'"
                            .formatted(getSimpleTypeName(rhs)));
                  }
                  return !lhs.equals(rhs) && lhs.issuperset(rhs);
                },
                "__ge__",
                (env, params) -> {
                  Function.expectNumParams(params, 2, "set.__ge__");
                  var lhs = (PyjSet) params[0];
                  var rhs = params[1];
                  if (!(rhs instanceof PyjSet || rhs instanceof Set<?>)) {
                    throw new IllegalArgumentException(
                        "'>=' not supported between instances of 'set' and '%s'"
                            .formatted(getSimpleTypeName(rhs)));
                  }
                  return lhs.issuperset(rhs);
                }));

    public PyjSet() {
      this(new HashSet<>());
    }

    public PyjSet(Set<Object> set) {
      super(TYPE, PyjDict.EMPTY);
      this.set = set;
    }

    // Package-private for access from JavaSet().
    Set<Object> getJavaSet() {
      return set;
    }

    @Override
    public boolean equals(Object value) {
      if (value instanceof PyjSet pyjSet) {
        return this.set.equals(pyjSet.set);
      }
      if (value instanceof Set<?> other) {
        return this.set.equals(other);
      }
      return false;
    }

    @Override
    public boolean __contains__(Object element) {
      return set.contains(element);
    }

    @Override
    public int __len__() {
      return set.size();
    }

    @Override
    public Iterator<Object> iterator() {
      return set.iterator();
    }

    public void add(Object element) {
      this.set.add(element);
    }

    /** Removes all elements from the set. */
    public void clear() {
      this.set.clear();
    }

    /** Removes the specified element from the set if it is present. */
    public void discard(Object element) {
      this.set.remove(element);
    }

    /**
     * Removes and returns an arbitrary element from the set. Throws a NoSuchElementException if the
     * set is empty.
     */
    public Object pop() {
      if (this.set.isEmpty()) {
        throw new java.util.NoSuchElementException("pop from an empty set");
      }
      // Iterate to get an arbitrary element to remove (Java sets don't have a direct pop())
      java.util.Iterator<Object> iterator = this.set.iterator();
      Object element = iterator.next();
      iterator.remove();
      return element;
    }

    /**
     * Removes the specified element from the set. Unlike discard(), this might throw an exception
     * if the element is not found, adhering strictly to the 'signature' requirement mimicking
     * Python's KeyError, although standard Java Set.remove() just returns false. (We will stick to
     * standard Java behavior here for simplicity.)
     */
    public void remove(Object element) {
      boolean existed = this.set.remove(element);
      if (!existed) {
        throw new RuntimeException("KeyError: Element not found in set.");
      }
    }

    /** Adds elements from an iterable to the current set (in-place union). */
    public void update(Iterable<?> others) {
      others.forEach(this.set::add);
    }

    /**
     * Returns a new set containing elements present in the original set but not in the other
     * specified collection(s).
     */
    public PyjSet difference(Iterable<?> other) {
      Set<Object> result = new HashSet<>(this.set);
      other.forEach(result::remove);
      return new PyjSet(result);
    }

    /**
     * Updates the current set by removing all elements found in the other collection(s) (in-place
     * difference).
     */
    public void difference_update(Iterable<?> other) {
      other.forEach(this.set::remove);
    }

    /**
     * Returns a new set containing only the elements common to the current set and the other
     * collection(s).
     */
    public PyjSet intersection(Iterable<?> other) {
      var resultSet = new HashSet<Object>();
      for (Object item : other) {
        if (this.set.contains(item)) {
          resultSet.add(item);
        }
      }
      return new PyjSet(resultSet);
    }

    /**
     * Updates the current set with only the common elements found in the other collection(s)
     * (in-place intersection).
     */
    public void intersection_update(Iterable<?> other) {
      var resultSet = new HashSet<Object>();
      for (Object item : other) {
        if (this.set.contains(item)) {
          resultSet.add(item);
        }
      }
      this.set = resultSet;
    }

    /** Returns a new set with elements that are in either set but not in both. */
    public PyjSet symmetric_difference(Iterable<?> other) {
      Set<Object> workingSet = new HashSet<>(this.set);
      other.forEach(workingSet::add);
      for (var element : other) {
        if (this.set.contains(element)) {
          workingSet.remove(element);
        }
      }
      return new PyjSet(workingSet);
    }

    /**
     * Updates the current set with the symmetric difference of itself and another set (in-place
     * symmetric difference).
     */
    public void symmetric_difference_update(Iterable<?> other) {
      other.forEach(this.set::add);
      for (var element : other) {
        if (this.set.contains(element)) {
          this.set.remove(element);
        }
      }
    }

    /** Returns a new set containing all unique elements from all specified collections (union). */
    public PyjSet union(Iterable<?> other) {
      Set<Object> workingSet = new HashSet<>(this.set);
      other.forEach(workingSet::add);
      return new PyjSet(workingSet);
    }

    /** Returns a shallow copy of the set. */
    public PyjSet copy() {
      return new PyjSet(new HashSet<>(this.set));
    }

    /** Returns true if two sets have no common elements. */
    public boolean isdisjoint(Iterable<?> other) {
      for (Object element : other) {
        if (this.set.contains(element)) {
          return false; // Found a common element
        }
      }
      return true; // No common elements found
    }

    /** Returns true if all elements of the current set are present in the other collection. */
    public boolean issubset(Object other) {
      if (other instanceof Collection<?> collection) {
        return collection.containsAll(this.set);
      } else if (other instanceof Iterable<?> iterable) {
        var workingSet = new HashSet<Object>(this.set);
        iterable.forEach(workingSet::remove);
        return workingSet.isEmpty();
      } else {
        throw new IllegalArgumentException(
            "'%s' object is not iterable"
                .formatted(other == null ? "NoneType" : other.getClass().getName()));
      }
    }

    /** Returns true if all elements of the other collection are present in the current set. */
    public boolean issuperset(Object other) {
      if (other instanceof Collection<?> collection) {
        return this.set.containsAll(collection);
      } else if (other instanceof Iterable<?> iterable) {
        for (var e : iterable) {
          if (!this.set.contains(e)) {
            return false;
          }
        }
        return true;
      } else {
        throw new IllegalArgumentException(
            "'%s' object is not iterable"
                .formatted(other == null ? "NoneType" : other.getClass().getName()));
      }
    }

    @Override
    public String toString() {
      if (this.set.isEmpty()) {
        return "set()";
      } else {
        return this.set.stream().map(PyjObjects::toString).collect(joining(", ", "{", "}"));
      }
    }
  }

  // TODO(maxuser): Enforce immutability of tuples despite getJavaArray() returning array with
  // mutable elements.
  public static class PyjTuple extends PyjObject
      implements ItemGetter, ItemContainer, Comparable<PyjTuple> {
    private final Object[] array;
    private static final Object[] EMPTY_ARRAY = new Object[] {};

    static final PyjClass TYPE =
        new PyjClass(
            "tuple",
            /* ctor= */ (Environment env, Object... params) -> {
              Function.expectMaxParams(params, 1, "tuple");
              if (params.length == 0) {
                return new PyjTuple(EMPTY_ARRAY);
              } else {
                Iterable<?> iterable = getIterable(params[0]);
                return new PyjTuple(StreamSupport.stream(iterable.spliterator(), false).toArray());
              }
            });

    public static PyjTuple of(Object... items) {
      return new PyjTuple(items == null ? new Object[] {null} : items.clone());
    }

    public PyjTuple(Object[] array) {
      super(TYPE, PyjDict.EMPTY);
      this.array = array;
    }

    // Package-private for access from JavaArray().
    Object[] getJavaArray() {
      return array;
    }

    @Override
    public boolean equals(Object value) {
      return value instanceof PyjTuple pyTuple && Arrays.equals(this.array, pyTuple.array);
    }

    @Override
    public int hashCode() {
      return Arrays.hashCode(array);
    }

    @Override
    public int compareTo(PyjTuple other) {
      return Arrays.compare(array, other.array, Script::pyjCompare);
    }

    @Override
    public Iterator<Object> iterator() {
      return Arrays.stream(array).iterator();
    }

    @Override
    public String toString() {
      return array.length == 1
          ? String.format("(%s,)", PyjObjects.toString(array[0]))
          : Arrays.stream(array).map(PyjObjects::toString).collect(joining(", ", "(", ")"));
    }

    public PyjTuple __add__(Object value) {
      if (value instanceof PyjTuple tuple) {
        return new PyjTuple(
            Stream.concat(Arrays.stream(array), Arrays.stream(tuple.array)).toArray());
      }
      throw new IllegalArgumentException(
          String.format(
              "Can only concatenate tuple (not \"%s\") to tuple", value.getClass().getName()));
    }

    @Override
    public boolean __contains__(Object key) {
      return Arrays.asList(array).contains(key);
    }

    public boolean __eq__(Object value) {
      return this.equals(value);
    }

    public boolean __ne__(Object value) {
      return !this.equals(value);
    }

    @Override
    public int __len__() {
      return array.length;
    }

    @Override
    public Object __getitem__(Object key) {
      if (key instanceof Integer i) {
        return array[i];
      } else if (key instanceof Slice sliceValue) {
        var slice = sliceValue.resolveIndices(array.length);
        int len = slice.length();
        if (len == 0) {
          return new PyjTuple(EMPTY_ARRAY);
        } else if (slice.step() == 1) {
          return new PyjTuple(Arrays.copyOfRange(array, slice.start(), slice.stop()));
        } else {
          var result = new Object[len];
          for (int k = 0, i = slice.start(); k < len; ++k, i += slice.step()) {
            result[k] = array[i];
          }
          return new PyjTuple(result);
        }
      }
      throw new IllegalArgumentException(
          String.format(
              "Tuple indices must be integers or slices, not %s (%s)",
              key.getClass().getName(), key));
    }

    public long count(Object value) {
      return Arrays.stream(array).filter(o -> o.equals(value)).count();
    }

    public int index(Object value) {
      for (int i = 0; i < array.length; ++i) {
        if (array[i].equals(value)) {
          return i;
        }
      }
      throw new IllegalArgumentException(
          String.format("tuple.index(%s): value not in tuple", value));
    }
  }

  public record DictLiteral(List<Expression> keys, List<Expression> values) implements Expression {
    public DictLiteral {
      if (keys.size() != values.size()) {
        throw new IllegalArgumentException(
            String.format(
                "Size mismatch between keys and values: %d and %d", keys.size(), values.size()));
      }
    }

    @Override
    public String toString() {
      var out = new StringBuilder("{");
      for (int i = 0; i < keys.size(); ++i) {
        if (i > 0) {
          out.append(", ");
        }
        out.append(keys.get(i));
        out.append(": ");
        out.append(values.get(i));
      }
      out.append("}");
      return out.toString();
    }
  }

  public record Lambda(FunctionDef functionDef) implements Expression {}

  public record FormattedValue(Expression value, Optional<String> format) implements Expression {
    public static String format(Object value, Optional<String> format) {
      if (format.isEmpty()) {
        return PyjObjects.toString(value);
      } else {
        return PyjString.applyFormatSpec(value, format.get());
      }
    }
  }

  public record FormattedString(List<Expression> values) implements Expression {
    @Override
    public String toString() {
      return String.format(
          "f\"%s\"",
          values.stream()
              .map(
                  v ->
                      v instanceof ConstantExpression constExpr
                              && constExpr.value() instanceof String strValue
                          ? strValue
                          : String.format("{%s}", v))
              .collect(joining()));
    }
  }

  public static class PyjDict extends PyjObject
      implements ItemGetter, ItemSetter, ItemContainer, ItemDeleter {
    private static final Object NOT_FOUND = new Object();
    private final Map<Object, Object> map;

    private static final PyjDict EMPTY = new PyjDict(Map.of());

    static final PyjClass TYPE =
        new PyjClass(
            "dict",
            /* ctor= */ (Environment env, Object... params) -> {
              if (params.length == 0) {
                return new PyjDict();
              }

              if (params.length != 1) {
                throw new IllegalArgumentException(
                    "dict() takes 0 args, keywords args, dict, or an iterable of pairs but got %d args"
                        .formatted(params.length));
              }

              if (params[0] instanceof PyjDict dict) {
                return new PyjDict(new HashMap<>(dict.getJavaMap()));
              }

              if (params[0] instanceof KeywordArgs kwargs) {
                var dict = new PyjDict();
                dict.getJavaMap().putAll(kwargs);
                return dict;
              }

              if (params[0] instanceof Iterable<?> iterableElements) {
                var dict = new PyjDict();
                int i = -1;
                for (var element : iterableElements) {
                  ++i;
                  if (element instanceof Iterable<?> iterable) {
                    List<?> list = StreamSupport.stream(iterable.spliterator(), false).toList();
                    if (list.size() == 2) {
                      dict.__setitem__(list.get(0), list.get(1));
                    } else {
                      throw new IllegalArgumentException(
                          "dictionary sequence element #%d has length %d; 2 is required"
                              .formatted(i, list.size()));
                    }
                  } else {
                    throw new IllegalArgumentException(
                        "dictionary sequence element #%d is not iterable: %s"
                            .formatted(i, element == null ? "null" : element.getClass()));
                  }
                }
                return dict;
              }

              throw new IllegalArgumentException(
                  "dict() takes 0 args, keywords args, or 1 iterable of pairs but got 1 arg of type %s"
                      .formatted(params[0] == null ? "null" : params[0].getClass()));
            });

    public PyjDict() {
      this(new HashMap<>());
    }

    public PyjDict(Map<Object, Object> map) {
      super(TYPE, PyjDict.EMPTY);
      this.map = map;
    }

    // Package-private for access from JavaMap().
    Map<Object, Object> getJavaMap() {
      return map;
    }

    @Override
    public boolean equals(Object value) {
      return value instanceof PyjDict pyDict && this.map.equals(pyDict.map);
    }

    @Override
    public Iterator<Object> iterator() {
      return map.keySet().iterator();
    }

    public Iterable<PyjTuple> items() {
      return map.entrySet().stream().map(e -> new PyjTuple(new Object[] {e.getKey(), e.getValue()}))
          ::iterator;
    }

    public Iterable<Object> keys() {
      return map.keySet();
    }

    public Iterable<Object> values() {
      return map.values();
    }

    @Override
    public int __len__() {
      return map.size();
    }

    public Object get(Object key) {
      return map.get(key);
    }

    public Object get(Object key, Object defaultValue) {
      return map.getOrDefault(key, defaultValue);
    }

    public Object setdefault(Object key) {
      return setdefault(key, null);
    }

    public Object setdefault(Object key, Object defaultValue) {
      if (map.containsKey(key)) {
        return map.get(key);
      } else {
        map.put(key, defaultValue);
        return defaultValue;
      }
    }

    @Override
    public Object __getitem__(Object key) {
      var value = map.getOrDefault(key, NOT_FOUND);
      if (value == NOT_FOUND) {
        throw new NoSuchElementException("Key not found: " + PyjObjects.toString(key));
      }
      return value;
    }

    @Override
    public void __setitem__(Object key, Object value) {
      map.put(key, value);
    }

    @Override
    public boolean __contains__(Object key) {
      return map.containsKey(key);
    }

    public boolean isEmpty() {
      return map.isEmpty();
    }

    @Override
    public void __delitem__(Object key) {
      map.remove(key);
    }

    public void clear() {
      map.clear();
    }

    @Override
    public String toString() {
      var out = new StringBuilder("{");
      boolean firstEntry = true;
      for (var entry : map.entrySet()) {
        if (!firstEntry) {
          out.append(", ");
        }
        out.append(PyjObjects.toString(entry.getKey()));
        out.append(": ");
        out.append(PyjObjects.toString(entry.getValue()));
        firstEntry = false;
      }
      out.append("}");
      return out.toString();
    }
  }

  public record JavaClassKeyword() implements Expression {
    @Override
    public String toString() {
      return "JavaClass";
    }
  }

  public record JavaClassCall(String name, SymbolCache symbolCache, ClassLoader classLoader)
      implements Expression {
    public Object loadClass(Context context) {
      var preLoadRequest =
          new JavaAccessPolicy.AccessRequest(JavaAccessPolicy.AccessKind.CLASS, name, null, null);
      if (!symbolCache.accessPolicy().isAllowed(preLoadRequest)) {
        throw new JavaAccessDeniedException(preLoadRequest);
      }
      final Class<?> type;
      try {
        type = classLoader.loadClass(symbolCache.getRuntimeClassName(name));
      } catch (ClassNotFoundException e) {
        throw new IllegalArgumentException(e);
      }
      String prettyLoadedName = symbolCache.getPrettyClassName(type.getName());
      var postLoadRequest =
          new JavaAccessPolicy.AccessRequest(
              JavaAccessPolicy.AccessKind.CLASS, prettyLoadedName, null, type);
      if (!symbolCache.accessPolicy().isAllowed(postLoadRequest)) {
        throw new JavaAccessDeniedException(postLoadRequest);
      }
      return JavaClass.of(type);
    }
  }

  public record ContextIdentifier() implements Expression {
    @Override
    public String toString() {
      return "__context__";
    }
  }

  public interface Function {
    Object call(Environment env, Object... params);

    static void expectNumParams(Object[] params, int n, Object message) {
      if (params.length != n) {
        throw new IllegalArgumentException(
            String.format(
                "Expected %d params but got %d for function: %s", n, params.length, message));
      }
    }

    static void expectMinParams(Object[] params, int n, Object message) {
      if (params.length < n) {
        throw new IllegalArgumentException(
            String.format(
                "Expected at least %d param%s but got %d for function: %s",
                n, n == 1 ? "" : "s", params.length, message));
      }
    }

    static void expectMaxParams(Object[] params, int n, Object message) {
      if (params.length > n) {
        throw new IllegalArgumentException(
            String.format(
                "Expected at most %d param%s but got %d for function: %s",
                n, n == 1 ? "" : "s", params.length, message));
      }
    }

    default void expectMinParams(Object[] params, int n) {
      expectMinParams(params, n, this);
    }

    default void expectMaxParams(Object[] params, int n) {
      expectMaxParams(params, n, this);
    }

    default void expectNumParams(Object[] params, int n) {
      expectNumParams(params, n, this);
    }
  }

  public interface IncrementalFunction extends Function {
    default Object call(Environment env, Object... params) {
      var globalContext = (Context) env;
      var context = enter(globalContext, params);
      var virtualMachine = VirtualMachine.getInstance();
      while (context != globalContext) {
        context = virtualMachine.executeNextInstruction(context);
      }
      return globalContext.popData();
    }

    Context enter(Context context, Object[] params);
  }

  public static class GlobalsFunction implements Function {
    public static final GlobalsFunction INSTANCE = new GlobalsFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 0);
      return env.vars();
    }
  }

  public static class HexFunction implements Function {
    public static final HexFunction INSTANCE = new HexFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];

      if (value instanceof Byte b) {
        return String.format("0x%02x", b);
      }
      if (value instanceof Short s) {
        return String.format("0x%04x", s);
      }
      if (value instanceof Integer i) {
        return "0x" + Integer.toHexString(i);
      }
      if (value instanceof Long l) {
        if (l > MAX_UNSIGNED_32_BIT_INTEGER || l < Integer.MIN_VALUE) {
          return "0x" + Long.toHexString(l);
        } else {
          return "0x" + Integer.toHexString(l.intValue());
        }
      }
      throw new IllegalArgumentException(
          "'%s' of type '%s' cannot be interpreted as integer for hex()"
              .formatted(value, value.getClass().getName()));
    }
  }

  public static class IsinstanceFunction implements Function {
    public static final IsinstanceFunction INSTANCE = new IsinstanceFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 2);
      return isInstance(params[0], params[1]);
    }

    private static boolean isInstance(Object object, Object type) {
      if (type instanceof PyjTuple tuple) {
        for (var element : tuple) {
          if (isInstance(object, element)) {
            return true;
          }
        }
        return false;
      } else if (type instanceof Class<?> clazz) {
        return clazz.isInstance(object);
      } else if (type instanceof JavaClass javaClass) {
        if (javaClass.type() == PyjInt.class) {
          return object instanceof Integer || object instanceof Long;
        } else {
          return javaClass.type().isInstance(object);
        }
      } else if (type instanceof PyjClass pyjClass) {
        if (pyjClass == PyjClass.OBJECT_TYPE) {
          return true;
        } else if (object == null) {
          return PyjClass.NONE_TYPE.isSubclassOf(pyjClass);
        } else if (object == PyjClass.TYPE) {
          return PyjClass.TYPE.isSubclassOf(pyjClass);
        } else {
          return object instanceof PyjObject pyjObject
              && pyjObject.__class__ != null
              && pyjObject.__class__.isSubclassOf(pyjClass);
        }
      }
      throw new IllegalArgumentException(
          "isinstance() arg 2 must be a type or tuple of types but got '%s'"
              .formatted(type == null ? "None" : type.getClass()));
    }
  }

  public static class IssubclassFunction implements Function {
    public static final IssubclassFunction INSTANCE = new IssubclassFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 2);
      Object cls = params[0];
      if (!(cls instanceof PyjClass || cls instanceof JavaClass || cls instanceof Class<?>)) {
        throw new IllegalArgumentException(
            "issubclass() arg 1 must be a class but got '%s'"
                .formatted(cls == null ? "None" : cls.getClass()));
      }
      return isSubclass(cls, params[1]);
    }

    private static boolean isSubclass(Object cls, Object type) {
      if (type instanceof PyjTuple tuple) {
        for (var element : tuple) {
          if (isSubclass(cls, element)) {
            return true;
          }
        }
        return false;
      } else if (type instanceof PyjClass targetPyjClass) {
        if (targetPyjClass == PyjClass.OBJECT_TYPE) {
          return true;
        }
        return cls instanceof PyjClass subPyjClass && subPyjClass.isSubclassOf(targetPyjClass);
      } else if (type instanceof JavaClass targetJavaClass) {
        Class<?> subClass =
            cls instanceof JavaClass jc ? jc.type() : (cls instanceof Class<?> c ? c : null);
        if (subClass == null) {
          return false;
        }
        if (targetJavaClass.type() == PyjInt.class) {
          return subClass == PyjInt.class || subClass == Integer.class || subClass == Long.class;
        }
        return targetJavaClass.type().isAssignableFrom(subClass);
      } else if (type instanceof Class<?> targetClass) {
        Class<?> subClass =
            cls instanceof JavaClass jc ? jc.type() : (cls instanceof Class<?> c ? c : null);
        return subClass != null && targetClass.isAssignableFrom(subClass);
      }
      throw new IllegalArgumentException(
          "issubclass() arg 2 must be a class or tuple of classes but got '%s'"
              .formatted(type == null ? "None" : type.getClass()));
    }
  }

  /** Pseudo superclass for Integer and Long in Pyjinn type system. */
  private interface PyjInt {}

  public static class IntClass extends JavaClass {
    public IntClass() {
      super(PyjInt.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        return 0;
      }

      expectMinParams(params, 1);
      expectMaxParams(params, 2);
      var value = params[0];
      if (value instanceof String string) {
        if (params.length == 1) {
          return fitIntegralValue(NumberParser.parseAsLongWithBase(string, 10));
        } else if (params[1] instanceof Integer base) {
          return fitIntegralValue(NumberParser.parseAsLongWithBase(string, base));
        } else if (params[1] instanceof KeywordArgs kwargs
            && kwargs.size() == 1
            && kwargs.containsKey("base")) {
          var base = kwargs.get("base");
          if (base instanceof Integer intBase) {
            return fitIntegralValue(NumberParser.parseAsLongWithBase(string, intBase));
          } else {
            throw new IllegalArgumentException(
                "Expected 'base' keyword arg to int() to be int but got %s (%s)"
                    .formatted(base, base == null ? "None" : base.getClass().getName()));
          }
        } else {
          throw new IllegalArgumentException(
              "Expected second arg to int() to be int but got %s (%s)"
                  .formatted(
                      params[1], params[1] == null ? "None" : params[1].getClass().getName()));
        }
      } else {
        expectNumParams(params, 1);
        return fitIntegralValue((Number) value);
      }
    }
  }

  public static class FloatClass extends JavaClass {
    public FloatClass() {
      super(Double.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        return 0.0;
      }

      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof String string) {
        return Double.parseDouble(string);
      } else {
        return ((Number) value).doubleValue();
      }
    }
  }

  public static class StrClass extends JavaClass {
    public StrClass() {
      super(String.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        return "";
      }

      expectNumParams(params, 1);
      return PyjObjects.toString(params[0]);
    }
  }

  public static class JavaStringClass extends JavaClass {
    public JavaStringClass() {
      super(JavaString.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      // This implementaiton is a fork of JavaClass::call but drops param support for InterfaceProxy
      // because String constructors don't have params that are interface types.
      ConstructorInvoker ctor = env.findConstructor(String.class, params);
      try {
        return ctor.newInstance(env, params);
      } catch (InstantiationException | IllegalAccessException | InvocationTargetException e) {
        throw new PyjException(e);
      }
    }
  }

  public static class SumFunction implements Function {
    public static final SumFunction INSTANCE = new SumFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectMinParams(params, 1);
      expectMaxParams(params, 2);
      if (params.length == 1) {
        Number sum = sum(getIterable(params[0]), 0);
        if (sum != null) {
          return sum;
        }
      } else if (params[1] instanceof Number start) {
        Number sum = sum(getIterable(params[0]), start);
        if (sum != null) {
          return sum;
        }
      }
      throw new IllegalArgumentException(
          "Expected sum(iterable, start=0) with iterable of numbers but got (%s)"
              .formatted(
                  Arrays.stream(params)
                      .map(p -> p == null ? "NoneType" : p.getClass().getName())
                      .collect(joining(", "))));
    }

    Number sum(Iterable<?> iterable, Number start) {
      Number sum = start;
      for (var element : iterable) {
        if (element instanceof Number number) {
          sum = Numbers.add(sum, number);
        } else {
          return null;
        }
      }
      return sum;
    }
  }

  public static class BoolClass extends JavaClass {
    public BoolClass() {
      super(Boolean.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      return convertToBool(params[0]);
    }
  }

  public static class LenFunction implements Function {
    public static final LenFunction INSTANCE = new LenFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value.getClass().isArray()) {
        return Array.getLength(value);
      } else if (value instanceof Lengthable lengthable) {
        return lengthable.__len__();
      } else if (value instanceof Collection<?> collection) {
        return collection.size();
      } else if (value instanceof Map map) {
        return map.size();
      } else if (value instanceof String str) {
        return str.length();
      } else if (value instanceof JsonArray arr) {
        return arr.size();
      } else if (value instanceof PyjObject pyjObject) {
        var result = pyjObject.callMethod(env, "__len__");
        if (result != PyjObject.UNDEFINED_RESULT) {
          return result;
        }
      }
      throw new IllegalArgumentException(
          String.format("Object of type '%s' has no len() operator", getSimpleTypeName(value)));
    }
  }

  public static class TracebackFormatStackFunction implements Function {
    public static final TracebackFormatStackFunction INSTANCE = new TracebackFormatStackFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 0);
      var globals = (GlobalContext) env;
      return new PyjList(globals.getCallStack().stream().map(c -> (Object) c.toString()).toList());
    }
  }

  public static class PrintFunction implements Function {
    public static final PrintFunction INSTANCE = new PrintFunction();

    @Override
    public Object call(Environment env, Object... params) {
      int numParams = params.length;
      var kwargs = (numParams > 0 && params[numParams - 1] instanceof KeywordArgs k) ? k : null;
      var script = env.script();
      final Consumer<String> out;
      if (kwargs == null) {
        out = script.stdout;
      } else {
        --numParams; // Ignore the final arg when it's kwargs.
        var file = kwargs.get("file");
        if (file == null) {
          out = script.stdout;
        } else if (file instanceof PrintStream printer) {
          if (printer == System.out) {
            out = script.stdout;
          } else if (printer == System.err) {
            out = script.stderr;
          } else {
            out = printer::println;
          }
        } else {
          throw new IllegalArgumentException(
              "'%s' object passed as 'file' keyword arg to 'print()' does not implement java.io.PrintStream"
                  .formatted(file.getClass().getName()));
        }
      }

      if (out != null) {
        out.accept(
            Arrays.stream(params, 0, numParams).map(PyjObjects::toString).collect(joining(" ")));
      }
      return null;
    }
  }

  public record AtexitRegsisterFunction() implements Function {
    public static final AtexitRegsisterFunction INSTANCE = new AtexitRegsisterFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectMinParams(params, 1);
      var value = params[0];
      if (value instanceof Function callback) {
        var script = env.script();
        script.registerAtExit(
            new AtExitCallback(callback, env, Arrays.copyOfRange(params, 1, params.length)));
        return null;
      } else {
        throw new IllegalArgumentException(
            "Expected argument to __atexit_register__() to be callable but got '%s'"
                .formatted(value == null ? "null" : value.getClass()));
      }
    }
  }

  public record AtexitUnregsisterFunction() implements Function {
    public static final AtexitUnregsisterFunction INSTANCE = new AtexitUnregsisterFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof Function callback) {
        var script = env.script();
        script.unregisterAtExit(callback);
        return null;
      } else {
        throw new IllegalArgumentException(
            "Expected argument to __atexit_unregister__() to be callable but got '%s'"
                .formatted(value == null ? "null" : value.getClass()));
      }
    }
  }

  public record JavaStringFunction() implements Function {
    public static final JavaStringFunction INSTANCE = new JavaStringFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof String string) {
        return new JavaString(string);
      } else {
        throw new IllegalArgumentException(
            "JavaString() requires a String/str object but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public static Object[] getJavaArray(PyjTuple pyTuple) {
    return pyTuple.getJavaArray();
  }

  public record JavaArrayFunction() implements Function {
    public static final JavaArrayFunction INSTANCE = new JavaArrayFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectMinParams(params, 1);
      expectMaxParams(params, 2);
      if (params[0] instanceof PyjTuple pyTuple) {
        final Class<?> clazz;
        if (params.length == 2) {
          if (params[1] instanceof Class<?> classParam) {
            clazz = classParam;
          } else if (params[1] instanceof JavaClass javaClass) {
            clazz = javaClass.type();
          } else {
            throw new IllegalArgumentException(
                "Optional second param to JavaArray() must be Class<?> or JavaClass but got '%s'"
                    .formatted(params[1].getClass().getName()));
          }
        } else {
          clazz = Object.class;
        }
        if (clazz == Object.class) {
          return pyTuple.getJavaArray();
        } else {
          Object[] objectArray = pyTuple.getJavaArray();
          Object specificArray = Array.newInstance(clazz, objectArray.length);
          if (clazz.isPrimitive()) {
            if (clazz == byte.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setByte(specificArray, i, (Byte) objectArray[i]);
              }
            } else if (clazz == int.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setInt(specificArray, i, (Integer) objectArray[i]);
              }
            } else if (clazz == long.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setLong(specificArray, i, (Long) objectArray[i]);
              }
            } else if (clazz == float.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setFloat(specificArray, i, (Float) objectArray[i]);
              }
            } else if (clazz == double.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setDouble(specificArray, i, (Double) objectArray[i]);
              }
            } else if (clazz == char.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setChar(specificArray, i, (Character) objectArray[i]);
              }
            } else if (clazz == short.class) {
              for (int i = 0; i < objectArray.length; ++i) {
                Array.setShort(specificArray, i, (Short) objectArray[i]);
              }
            } else {
              throw new IllegalArgumentException(
                  "Unexpected primitive type '%s' passed as second param to JavaArray"
                      .formatted(clazz.getName()));
            }
          } else {
            for (int i = 0; i < objectArray.length; ++i) {
              Array.set(specificArray, i, objectArray[i]);
            }
          }
          return specificArray;
        }
      } else {
        throw new IllegalArgumentException(
            "JavaArray() requires a tuple object (PyjTuple) but got '%s'"
                .formatted(params[0].getClass().getName()));
      }
    }
  }

  public static class JavaIntClass extends JavaClass {
    public JavaIntClass() {
      super(Integer.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        return 0;
      }

      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof Number number) {
        return number.intValue();
      } else {
        throw new IllegalArgumentException(
            "JavaInt() requires a numeric param but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public static class JavaFloatClass extends JavaClass {
    public JavaFloatClass() {
      super(Float.class);
    }

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        return 0.0f;
      }

      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof Number number) {
        return number.floatValue();
      } else {
        throw new IllegalArgumentException(
            "JavaFloat() requires a numeric param but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public static List<Object> getJavaList(PyjList pyjList) {
    return pyjList.getJavaList();
  }

  public record JavaListFunction() implements Function {
    public static final JavaListFunction INSTANCE = new JavaListFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof PyjList pyList) {
        return pyList.getJavaList();
      } else {
        throw new IllegalArgumentException(
            "JavaList() requires a list object (PyjList) but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public record JavaSetFunction() implements Function {
    public static final JavaSetFunction INSTANCE = new JavaSetFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof PyjSet pyjSet) {
        return pyjSet.getJavaSet();
      } else {
        throw new IllegalArgumentException(
            "JavaSet() requires a set object (PyjSet) but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public record JavaMapFunction() implements Function {
    public static final JavaMapFunction INSTANCE = new JavaMapFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var value = params[0];
      if (value instanceof PyjDict pyDict) {
        return pyDict.getJavaMap();
      } else {
        throw new IllegalArgumentException(
            "JavaMap() requires a dict object (PyjDict) but got '%s'"
                .formatted(value.getClass().getName()));
      }
    }
  }

  public static class RangeFunction implements Function {
    public static final RangeFunction INSTANCE = new RangeFunction();

    @Override
    public Object call(Environment env, Object... params) {
      return new RangeIterable(params);
    }
  }

  public static class IterFunction implements Function {
    public static final IterFunction INSTANCE = new IterFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      return getIterable(params[0]).iterator();
    }
  }

  public static class NextFunction implements Function {
    public static final NextFunction INSTANCE = new NextFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var param = params[0];
      if (param instanceof Generator generator) {
        var globalContext = (Context) env;
        var context = generator.startNext(globalContext);
        var virtualMachine = VirtualMachine.getInstance();
        do {
          context = virtualMachine.executeNextInstruction(context);
        } while (context != globalContext);
        return globalContext.popData();
      } else {
        var iter = (Iterator<?>) param;
        if (iter.hasNext()) {
          return iter.next();
        } else {
          throw new StopIteration();
        }
      }
    }
  }

  public static class EnumerateFunction implements Function {
    public static final EnumerateFunction INSTANCE = new EnumerateFunction();

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0 || params.length > 2) {
        throw new IllegalArgumentException(
            "Expected 1 or 2 params but got %d for function: enumerate".formatted(params.length));
      }
      int start = params.length > 1 ? (Integer) params[1] : 0;
      return new EnumerateIterable(getIterable(params[0]), start);
    }
  }

  public static class ExitFunction implements Function {
    public static final ExitFunction INSTANCE = new ExitFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectMinParams(params, 0);
      expectMaxParams(params, 1);
      int status = (params.length == 1 && params[0] != null) ? ((Number) params[0]).intValue() : 0;
      var script = env.script();
      script.exit(status);
      return null;
    }
  }

  public static Iterable<?> getIterable(Object object) {
    object = promoteArrayToTuple(object);
    if (object instanceof String string) {
      return new IterableString(string);
    } else {
      return (Iterable<?>) object;
    }
  }

  /**
   * Promotes {@code object} to {@code PyjTuple} if it's an array, or else returns {@code object}.
   */
  public static Object promoteArrayToTuple(Object object) {
    if (object.getClass().isArray()) {
      if (object instanceof Object[] objectArray) {
        return new PyjTuple(objectArray);
      } else {
        int length = Array.getLength(object);
        Object[] array = new Object[length];
        for (int i = 0; i < length; i++) {
          array[i] = Array.get(object, i);
        }
        return new PyjTuple(array);
      }
    } else {
      return object;
    }
  }

  public record IterableString(String string) implements Iterable<String> {
    @Override
    public Iterator<String> iterator() {
      var list = new ArrayList<String>();
      for (int i = 0; i < string.length(); ++i) {
        list.add(String.valueOf(string.charAt(i)));
      }
      return list.iterator();
    }
  }

  public static class AbsFunction implements Function {
    public static final AbsFunction INSTANCE = new AbsFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var num = (Number) params[0];
      return num.doubleValue() > 0. ? num : Numbers.negate(num);
    }
  }

  public static class RoundFunction implements Function {
    public static final RoundFunction INSTANCE = new RoundFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      var num = (Number) params[0];
      return Math.round(num.floatValue());
    }
  }

  public static class MinFunction implements Function {
    public static final MinFunction INSTANCE = new MinFunction();

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        throw new IllegalArgumentException("min expected at least 1 argument, got 0");
      }
      var currentMin = (Number) params[0];
      for (var value : params) {
        var num = (Number) value;
        if (Numbers.compare(num, currentMin) < 0) {
          currentMin = num;
        }
      }
      return currentMin;
    }
  }

  public static class MaxFunction implements Function {
    public static final MaxFunction INSTANCE = new MaxFunction();

    @Override
    public Object call(Environment env, Object... params) {
      if (params.length == 0) {
        throw new IllegalArgumentException("max expected at least 1 argument, got 0");
      }
      var currentMax = (Number) params[0];
      for (var value : params) {
        var num = (Number) value;
        if (Numbers.compare(num, currentMax) > 0) {
          currentMax = num;
        }
      }
      return currentMax;
    }
  }

  public static class OrdFunction implements Function {
    public static final OrdFunction INSTANCE = new OrdFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      if (params[0] instanceof String string && string.length() == 1) {
        return (int) string.charAt(0);
      } else {
        throw new IllegalArgumentException(
            "ord() expected string of length 1, but got %s".formatted(params[0]));
      }
    }
  }

  public static class ChrFunction implements Function {
    public static final ChrFunction INSTANCE = new ChrFunction();

    @Override
    public Object call(Environment env, Object... params) {
      expectNumParams(params, 1);
      if (params[0] instanceof Integer codePointInteger) {
        int codePoint = codePointInteger;
        if (codePoint < 0 || codePoint > Character.MAX_CODE_POINT) {
          throw new IllegalArgumentException("chr(): Invalid code point: " + codePoint);
        }

        if (Character.isBmpCodePoint(codePoint)) {
          return String.valueOf((char) codePoint);
        } else {
          return String.valueOf(Character.toChars(codePoint));
        }
      } else {
        throw new IllegalArgumentException(
            "chr() requires an integer but got %s".formatted(params[0]));
      }
    }
  }

  record KeywordArg(String name, Expression value) {}

  /**
   * Trivial subclass of HashMap for keyword args.
   *
   * <p>Implementations of Function::call can check the last param for whether its runtime type is
   * {@code KeywordArgs}.
   */
  public static class KeywordArgs extends HashMap<String, Object> {}

  public record FunctionCall(
      String filename,
      int lineno,
      Expression method,
      List<Expression> params,
      List<KeywordArg> kwargs)
      implements Expression {
    @Override
    public String toString() {
      return String.format(
          "%s(%s)", method, params.stream().map(Object::toString).collect(joining(", ")));
    }
  }

  public static class RangeIterable implements Iterable<Integer> {
    private final int start;
    private final int stop;
    private final int step;

    public RangeIterable(Object[] params) {
      switch (params.length) {
        case 1:
          start = 0;
          stop = ((Number) params[0]).intValue();
          step = 1;
          break;
        case 2:
          start = ((Number) params[0]).intValue();
          stop = ((Number) params[1]).intValue();
          step = 1;
          break;
        case 3:
          start = ((Number) params[0]).intValue();
          stop = ((Number) params[1]).intValue();
          step = ((Number) params[2]).intValue();
          break;
        default:
          throw new IllegalArgumentException(
              "range expected 1 to 3 arguments, got " + params.length);
      }
    }

    public Iterator<Integer> iterator() {
      return new Iterator<Integer>() {
        private int pos = start;

        @Override
        public boolean hasNext() {
          return pos < stop;
        }

        @Override
        public Integer next() {
          int n = pos;
          pos += step;
          return n;
        }
      };
    }
  }

  public static class EnumerateIterable implements Iterable<PyjTuple> {
    private final Iterable<?> iterable;
    private final int start;

    public EnumerateIterable(Iterable<?> iterable, int start) {
      this.iterable = iterable;
      this.start = start;
    }

    public Iterator<PyjTuple> iterator() {
      var iter = iterable.iterator();
      return new Iterator<PyjTuple>() {
        private int pos = start;

        @Override
        public boolean hasNext() {
          return iter.hasNext();
        }

        @Override
        public PyjTuple next() {
          var next = iter.next();
          return new PyjTuple(new Object[] {pos++, next});
        }
      };
    }
  }

  public record BoundMethodExpression(
      Expression object, Identifier methodId, SymbolCache symbolCache) implements Expression {
    @Override
    public String toString() {
      return String.format("%s.%s", object, methodId);
    }
  }

  public record BoundMethod(
      Object object, String methodName, SymbolCache symbolCache, Expression objectExpression)
      implements Function {
    @Override
    public Object call(Environment env, Object... params) {
      Object pyjObjectMethodResult;
      if (object instanceof PyjObject pyObject
          && (pyjObjectMethodResult = pyObject.callMethod(env, methodName, params))
              != PyjObject.UNDEFINED_RESULT) {
        return pyjObjectMethodResult;
      }

      final boolean isStaticMethod;
      final Class<?> clazz;
      if (object instanceof JavaClass classId) {
        isStaticMethod = true;
        clazz = classId.type();
        var memberAccessor = FieldAccess.getMember(object, methodName, symbolCache);
        if (memberAccessor instanceof SymbolCache.NestedClassAccessor classAccessor) {
          return JavaClass.of(classAccessor.nestedClass()).call(env, params);
        } else if (memberAccessor instanceof SymbolCache.DeniedMemberAccessor denied
            && denied.request().kind() == JavaAccessPolicy.AccessKind.CLASS) {
          throw new JavaAccessDeniedException(denied.request());
        }
      } else {
        if (object == null) {
          throw new NullPointerException(
              "Cannot invoke method \"%s.%s()\" because \"%s\" is null"
                  .formatted(objectExpression, methodName, objectExpression));
        }
        isStaticMethod = false;
        clazz = object.getClass();
      }

      Class<?>[] paramTypes = TypeChecker.getTypes(params);
      var cacheKey = MethodCacheKey.of(clazz, isStaticMethod, methodName, paramTypes);
      Optional<MethodInvoker> matchedMethod =
          symbolCache.getMethodInvoker(
              cacheKey,
              ignoreKey ->
                  TypeChecker.findBestMatchingMethod(
                      clazz,
                      isStaticMethod,
                      symbolCache::getRuntimeMethodNames,
                      symbolCache::getPrettyClassName,
                      symbolCache.accessPolicy(),
                      methodName,
                      paramTypes,
                      /* diagnostics= */ null));
      if (matchedMethod.isPresent()) {
        try {
          return matchedMethod.get().invoke(env, object, params);
        } catch (IllegalAccessException | InvocationTargetException e) {
          throw new PyjException(e);
        }
      } else {
        // Re-run type checker with the same args but with error diagnostics for creating exception.
        var diagnostics = new TypeChecker.Diagnostics(symbolCache::getPrettyClassName);
        TypeChecker.findBestMatchingMethod(
            clazz,
            isStaticMethod,
            symbolCache::getRuntimeMethodNames,
            symbolCache::getPrettyClassName,
            symbolCache.accessPolicy(),
            methodName,
            paramTypes,
            diagnostics);
        if (diagnostics.accessDeniedRequest() != null) {
          throw new JavaAccessDeniedException(diagnostics.accessDeniedRequest());
        }
        throw diagnostics.createException();
      }
    }
  }

  public static class InterfaceProxy implements InvocationHandler {

    private static final Object[] EMPTY_ARGS = new Object[0];
    private final Environment env;
    private final Function function;
    private final boolean multipleMethods;

    private InterfaceProxy(Environment env, Function function, boolean multipleMethods) {
      this.env = env;
      this.function = function;
      this.multipleMethods = multipleMethods;
    }

    /**
     * Create a proxy for {@code iface} interface that proxies to {@code function}.
     *
     * @param iface
     * @param function
     */
    public static Object implement(Environment env, Class<?> iface, Function function) {
      if (env != null && env.script() != null) {
        var symbolCache = env.script().symbolCache;
        var request =
            new JavaAccessPolicy.AccessRequest(
                JavaAccessPolicy.AccessKind.PROXY,
                symbolCache.getPrettyClassName(iface.getName()),
                null,
                iface);
        if (!symbolCache.accessPolicy().isAllowed(request)) {
          throw new JavaAccessDeniedException(request);
        }
      }
      return Proxy.newProxyInstance(
          iface.getClassLoader(),
          new Class<?>[] {iface},
          new InterfaceProxy(env, function, numAbstractMethods(iface) > 1));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      if (args == null) {
        args = EMPTY_ARGS;
      }
      if (multipleMethods) {
        return function.call(env, method, args);
      } else {
        return function.call(env, args);
      }
    }

    public static boolean requiresFunctionalParamPromotion(
        Executable executable, Class<?>[] paramTypes) {
      Class<?>[] formalParamTypes = executable.getParameterTypes();
      for (int i = 0; i < paramTypes.length; ++i) {
        var actualParamType = paramTypes[i];
        Class<?> formalParamType = formalParamTypes[i];
        if (actualParamType != null
            && formalParamType.isInterface()
            && !formalParamType.isAssignableFrom(actualParamType)
            && Function.class.isAssignableFrom(actualParamType)) {
          return true;
        }
      }
      return false;
    }

    public static void promoteFunctionalParams(
        Environment env, Executable executable, Object[] params) {
      Class<?>[] formalParamTypes = executable.getParameterTypes();
      for (int i = 0; i < params.length; ++i) {
        var actualParam = params[i];
        Class<?> formalParamType = formalParamTypes[i];
        if (formalParamType.isInterface()
            && !formalParamType.isInstance(actualParam)
            && actualParam instanceof Function function) {
          params[i] = implement(env, formalParamType, function);
        }
      }
    }

    public static Function getFunctionPassedToInterface(Class<?> clazz, Object[] params) {
      return clazz.isInterface()
              && clazz != Function.class
              && params.length == 1
              && params[0] instanceof Function function
          ? function
          : null;
    }

    public static Object promoteFunctionToJavaInterface(
        Environment env, Class<?> interfaceType, Function function) {
      // Treat calls on an interface as a "cast" that attempts to promote function to a proxy for
      // this interface.
      return implement(env, interfaceType, function);
    }

    private static long numAbstractMethods(Class<?> clss) {
      return Arrays.stream(clss.getMethods())
          .filter(m -> java.lang.reflect.Modifier.isAbstract(m.getModifiers()))
          .filter(m -> !m.isDefault())
          .count();
    }
  }

  public record FieldAccess(Expression object, Identifier field, SymbolCache symbolCache)
      implements Expression {
    public Object getField(Object objectValue) {
      if (objectValue instanceof PyjSuper pyjSuper) {
        String fieldName = field.name();
        if (fieldName.equals("__class__")) {
          return PyjSuper.TYPE;
        } else if (fieldName.equals("__thisclass__")) {
          return pyjSuper.thisClass;
        } else if (fieldName.equals("__self__")) {
          return pyjSuper.selfInstance != null ? pyjSuper.selfInstance : pyjSuper.selfClass;
        } else if (fieldName.equals("__self_class__")) {
          return pyjSuper.selfClass;
        }
        var member = pyjSuper.lookupMember(fieldName);
        if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
          return value;
        } else if (member
            instanceof PyjClass.MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
          return pyjSuper.selfInstance != null
              ? new BoundMethod(pyjSuper, fieldName, symbolCache, object)
              : fn;
        } else if (member instanceof PyjClass.MemberLookup.ClassMethod) {
          return new BoundMethod(pyjSuper, fieldName, symbolCache, object);
        } else if (member instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
          return fn;
        } else {
          throw new NoSuchElementException(
              "'super' object has no attribute '%s'".formatted(fieldName));
        }
      }

      if (objectValue instanceof PyjClass pyjClass) {
        String fieldName = field.name();
        if (fieldName.equals("__class__")) {
          return PyjClass.TYPE;
        } else if (fieldName.equals("__dict__")) {
          return pyjClass.__dict__;
        } else if (fieldName.equals("__name__")) {
          return pyjClass.name;
        } else if (fieldName.equals("__bases__")) {
          return new PyjTuple(pyjClass.bases().toArray());
        } else if (fieldName.equals("__base__")) {
          return pyjClass.bases().isEmpty() ? null : pyjClass.bases().get(0);
        } else if (fieldName.equals("__mro__")) {
          return new PyjTuple(pyjClass.mro().toArray());
        }
        var member = pyjClass.lookupMember(fieldName);
        if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
          return value;
        } else if (member instanceof PyjClass.MemberLookup.ClassMethod) {
          return new BoundMethod(pyjClass, fieldName, symbolCache, object);
        } else if (member instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
          return fn;
        } else if (member
            instanceof PyjClass.MemberLookup.InstanceMethod(var fn, var unusedOwner)) {
          return fn;
        }
        var typeMember = PyjClass.TYPE.lookupMember(fieldName);
        if (typeMember instanceof PyjClass.MemberLookup.InstanceMethod) {
          return new BoundMethod(pyjClass, fieldName, symbolCache, object);
        }
        throw new NoSuchElementException(
            "Type %s has no field or method named `%s`".formatted(pyjClass.name, field));
      }

      if (objectValue instanceof PyjObject pyObject) {
        String fieldName = field.name();
        if (fieldName.equals("__class__")) {
          return pyObject.__class__;
        } else if (fieldName.equals("__dict__")) {
          return pyObject.__dict__;
        } else if (!pyObject.__dict__.isEmpty() && pyObject.__dict__.__contains__(fieldName)) {
          return pyObject.__dict__.__getitem__(fieldName);
        }
        var member = pyObject.__class__.lookupMember(fieldName);
        if (member instanceof PyjClass.MemberLookup.ClassAttr(var value)) {
          return value;
        } else if (member instanceof PyjClass.MemberLookup.InstanceMethod) {
          return new BoundMethod(pyObject, fieldName, symbolCache, object);
        } else if (member instanceof PyjClass.MemberLookup.ClassMethod) {
          return new BoundMethod(pyObject.__class__, fieldName, symbolCache, object);
        } else if (member instanceof PyjClass.MemberLookup.StaticMethod(var fn, var unusedOwner)) {
          return fn;
        } else {
          throw new NoSuchElementException(
              "Type %s has no field or method named `%s`"
                  .formatted(pyObject.__class__.name, field));
        }
      }

      if (enableSimplifiedJsonSyntax && objectValue instanceof JsonObject json) {
        return unboxJsonPrimitive(json.get(field.name()));
      }

      if (objectValue == null) {
        throw new NullPointerException(
            "Cannot get field \"%s.%s\" because \"%s\" is null".formatted(object, field, object));
      }

      var memberAccessor = getMember(objectValue, field.name(), symbolCache);

      if (memberAccessor == null) {
        throw new IllegalArgumentException(
            "Object '%s' with value '%s' has no member named '%s'"
                .formatted(object, objectValue, field.name()));
      }
      try {
        return memberAccessor.from(objectValue);
      } catch (ReflectiveOperationException e) {
        throw new PyjException(e);
      }
    }

    public static SymbolCache.MemberAccessor getMember(
        Object object, String memberName, SymbolCache symbolCache) {
      final boolean isClass;
      final Class<?> objectClass;
      if (object instanceof JavaClass javaClassId) {
        isClass = true;
        objectClass = javaClassId.type();
      } else {
        isClass = false;
        objectClass = object.getClass();
      }

      return symbolCache.getMember(
          new SymbolCache.MemberKey(isClass, objectClass, memberName),
          key -> getMemberUncached(key, memberName, symbolCache));
    }

    private static SymbolCache.MemberAccessor getMemberUncached(
        SymbolCache.MemberKey key, String memberName, SymbolCache symbolCache) {
      if (key.isClass()) {
        SymbolCache.MemberAccessor accessor;
        boolean isFieldCapitalized = Character.isUpperCase(memberName.charAt(0));
        if (isFieldCapitalized) {
          // Check for nested class first because member is capitalized.
          accessor = getNestedClass(key.type(), memberName, symbolCache);
          if (accessor != null) {
            return accessor;
          }
          return getClassField(key.type(), memberName, symbolCache);
        } else {
          // Check for class-level field first because member is not capitalized.
          accessor = getClassField(key.type(), memberName, symbolCache);
          if (accessor != null) {
            return accessor;
          }
          return getNestedClass(key.type(), memberName, symbolCache);
        }
      } else {
        return getInstanceField(key.type(), memberName, symbolCache);
      }
    }

    private static SymbolCache.MemberAccessor getNestedClass(
        Class<?> type, String memberName, SymbolCache symbolCache) {
      for (var nestedClass : type.getClasses()) {
        if (!TypeChecker.isJvmAccessible(nestedClass)) {
          continue;
        }
        String prettyNestedClassName = symbolCache.getPrettyClassName(nestedClass.getName());
        int lastDollarIndex = prettyNestedClassName.lastIndexOf('$');
        if (lastDollarIndex != -1 && lastDollarIndex != prettyNestedClassName.length() - 1) {
          String nestedClassName = prettyNestedClassName.substring(lastDollarIndex + 1);
          if (nestedClassName.equals(memberName)) {
            var request =
                new JavaAccessPolicy.AccessRequest(
                    JavaAccessPolicy.AccessKind.CLASS, prettyNestedClassName, null, nestedClass);
            if (!symbolCache.accessPolicy().isAllowed(request)) {
              return new SymbolCache.DeniedMemberAccessor(request);
            }
            return new SymbolCache.NestedClassAccessor(nestedClass);
          }
        }
      }
      return null; // No matching nested class found.
    }

    private static SymbolCache.MemberAccessor getClassField(
        Class<?> type, String memberName, SymbolCache symbolCache) {
      String fieldName = symbolCache.getRuntimeFieldName(type, memberName);
      try {
        var field = type.getField(fieldName);
        Class<?> declaringClass = field.getDeclaringClass();
        if (!TypeChecker.isJvmAccessible(declaringClass)) {
          return null;
        }
        var request =
            new JavaAccessPolicy.AccessRequest(
                JavaAccessPolicy.AccessKind.FIELD,
                symbolCache.getPrettyClassName(declaringClass.getName()),
                memberName,
                declaringClass);
        if (!symbolCache.accessPolicy().isAllowed(request)) {
          return new SymbolCache.DeniedMemberAccessor(request);
        }
        return new SymbolCache.ClassFieldAccessor(field);
      } catch (NoSuchFieldException e) {
        return null;
      }
    }

    static SymbolCache.MemberAccessor getInstanceField(
        Class<?> type, String memberName, SymbolCache symbolCache) {
      String fieldName = symbolCache.getRuntimeFieldName(type, memberName);
      try {
        var field = type.getField(fieldName);
        Class<?> declaringClass = field.getDeclaringClass();
        if (!TypeChecker.isJvmAccessible(declaringClass)) {
          return null;
        }
        var request =
            new JavaAccessPolicy.AccessRequest(
                JavaAccessPolicy.AccessKind.FIELD,
                symbolCache.getPrettyClassName(declaringClass.getName()),
                memberName,
                declaringClass);
        if (!symbolCache.accessPolicy().isAllowed(request)) {
          return new SymbolCache.DeniedMemberAccessor(request);
        }
        return new SymbolCache.InstanceFieldAccessor(field);
      } catch (NoSuchFieldException e) {
        return null;
      }
    }

    @Override
    public String toString() {
      return String.format("%s.%s", object, field);
    }
  }

  private static Object unboxJsonPrimitive(JsonElement json) {
    if (json.isJsonNull()) {
      return null;
    } else if (json.isJsonPrimitive()) {
      var primitive = json.getAsJsonPrimitive();
      if (primitive.isString()) {
        return primitive.getAsString();
      } else if (primitive.isBoolean()) {
        return primitive.getAsBoolean();
      } else if (primitive.isNumber()) {
        return primitive.getAsNumber();
      }
    }
    return json;
  }

  public interface Environment {
    Script script();

    Object get(String name);

    void set(String name, Object value);

    void del(String name);

    PyjDict vars();

    List<Statement> globalStatements();

    /** Prepare for exit initiated by {@code Script.exit(int)}. */
    void halt();

    /** Has the script been halted? */
    boolean halted();

    ConstructorInvoker findConstructor(Class<?> clss, Object... params);
  }

  static class GlobalContext extends Context implements Environment {
    private final Script script;
    private final String moduleFilename;
    final SymbolCache symbolCache;
    private final List<Statement> globalStatements = new ArrayList<>();
    private final PyjDict vars = new PyjDict();
    private boolean halted = false; // If true, the script is exiting and this module must halt.

    // Using LinkedHashSet which preserves insertion order so that indicies of global variables
    // match their iteration order in the set. When deleting variables, don't remove them from the
    // set; instead, just assign their value in the GlobalContext as undefined.
    final LinkedHashSet<String> globalVariableNames = new LinkedHashSet<>();

    private GlobalContext(Script script, String moduleFilename, SymbolCache symbolCache) {
      super(new Code());
      globals = this;
      this.script = script;
      this.moduleFilename = moduleFilename;
      this.symbolCache = symbolCache;
    }

    @Override
    public Script script() {
      return script;
    }

    public Deque<CallSite> getCallStack() {
      return script.callStack.get();
    }

    private record Builtin(String name, Object value) {}

    private static final Builtin[] BUILTINS =
        new Builtin[] {
          new Builtin("Exception", JavaClass.of(Exception.class)),
          new Builtin("JavaArray", JavaArrayFunction.INSTANCE),
          new Builtin("JavaFloat", JavaClass.of(Float.class)),
          new Builtin("JavaInt", JavaClass.of(Integer.class)),
          new Builtin("JavaList", JavaListFunction.INSTANCE),
          new Builtin("JavaMap", JavaMapFunction.INSTANCE),
          new Builtin("JavaSet", JavaSetFunction.INSTANCE),
          new Builtin("JavaString", JavaStringFunction.INSTANCE),
          new Builtin("StopIteration", JavaClass.of(StopIteration.class)),
          new Builtin("__atexit_register__", AtexitRegsisterFunction.INSTANCE),
          new Builtin("__atexit_unregister__", AtexitUnregsisterFunction.INSTANCE),
          new Builtin("__exit__", ExitFunction.INSTANCE),
          new Builtin("__name__", null), // Set to the current module name by GlobalContext.
          new Builtin("__script__", null), // Set to the current script by GlobalContext.
          new Builtin("__traceback_format_stack__", TracebackFormatStackFunction.INSTANCE),
          new Builtin("abs", AbsFunction.INSTANCE),
          new Builtin("bool", JavaClass.of(Boolean.class)),
          new Builtin("chr", ChrFunction.INSTANCE),
          new Builtin("dict", PyjDict.TYPE),
          new Builtin("enumerate", EnumerateFunction.INSTANCE),
          new Builtin("float", JavaClass.of(Double.class)),
          new Builtin("globals", GlobalsFunction.INSTANCE),
          new Builtin("hex", HexFunction.INSTANCE),
          new Builtin("isinstance", IsinstanceFunction.INSTANCE),
          new Builtin("issubclass", IssubclassFunction.INSTANCE),
          new Builtin("int", JavaClass.of(PyjInt.class)),
          new Builtin("iter", IterFunction.INSTANCE),
          new Builtin("len", LenFunction.INSTANCE),
          new Builtin("list", PyjList.TYPE),
          new Builtin("max", MaxFunction.INSTANCE),
          new Builtin("min", MinFunction.INSTANCE),
          new Builtin("next", NextFunction.INSTANCE),
          new Builtin("object", PyjClass.OBJECT_TYPE),
          new Builtin("ord", OrdFunction.INSTANCE),
          new Builtin("print", PrintFunction.INSTANCE),
          new Builtin("range", RangeFunction.INSTANCE),
          new Builtin("round", RoundFunction.INSTANCE),
          new Builtin("set", PyjSet.TYPE),
          new Builtin("str", JavaClass.of(String.class)),
          new Builtin("sum", SumFunction.INSTANCE),
          new Builtin("super", PyjSuper.TYPE),
          new Builtin("tuple", PyjTuple.TYPE),
          new Builtin("type", PyjClass.TYPE),
        };

    public static GlobalContext create(
        Script script, String moduleFilename, SymbolCache symbolCache) {
      var context = new GlobalContext(script, moduleFilename, symbolCache);
      context.variables = new ArrayList<>(BUILTINS.length);

      // Built-ins do not appear in GlobalContext.vars.
      for (var builtin : BUILTINS) {
        context.globalVariableNames.add(builtin.name);
        context.variables.add(builtin.value);
      }
      context.updateGlobalVariableMappings();

      return context;
    }

    public void addGlobalStatement(Statement statement) {
      globalStatements.add(statement);
    }

    public void updateGlobalVariableMappings() {
      var map = new HashMap<String, Integer>();
      int nextIndex = 0;
      for (var variable : globalVariableNames) {
        map.put(variable, nextIndex++);
      }
      code.variableNameToIndex = map::get;
      code.variableNames = new ArrayList<>(globalVariableNames);

      // Grow variables list if needed to accomodate new global variables.
      int n = variables.size();
      if (n < globalVariableNames.size()) {
        for (int i = n; i < globalVariableNames.size(); ++i) {
          variables.add(NOT_ASSIGNED);
        }
      }
    }

    @Override
    public PyjDict vars() {
      return vars;
    }

    @Override
    public List<Statement> globalStatements() {
      return globalStatements;
    }

    /**
     * Compiles statements added via {@code addGlobalStatement} since last call to {@code
     * compileGlobalStatements}.
     */
    public void compileGlobalStatements() {
      for (var statement : globalStatements) {
        Compiler.compile(script.globalExpressionHandler, statement, code);
      }
      globalStatements.clear();
    }

    /**
     * Executes statements added via {@code addGlobalStatement} since last call to {@code
     * execGlobalStatements}.
     */
    public void execGlobalStatements() {
      Context context = this;
      var virtualMachine = VirtualMachine.getInstance();
      while (virtualMachine.hasMoreInstructions(context)) {
        context = virtualMachine.executeNextInstruction(context);
      }
      globalStatements.clear();
    }

    @Override
    public void halt() {
      halted = true;
    }

    @Override
    public boolean halted() {
      return halted;
    }

    public ConstructorInvoker findConstructor(Class<?> clazz, Object... params) {
      Class<?>[] paramTypes = TypeChecker.getTypes(params);
      var cacheKey = ConstructorCacheKey.of(clazz, paramTypes);
      var ctor =
          symbolCache.getConstructor(
              cacheKey,
              ignoreKey ->
                  TypeChecker.findBestMatchingConstructor(
                      clazz,
                      symbolCache::getPrettyClassName,
                      symbolCache.accessPolicy(),
                      paramTypes,
                      /* diagnostics= */ null));
      if (ctor.isPresent()) {
        return ctor.get();
      }

      // Re-run type checker with the same args but with error diagnostics for creating exception.
      var diagnostics = new TypeChecker.Diagnostics(symbolCache::getPrettyClassName);
      TypeChecker.findBestMatchingConstructor(
          clazz,
          symbolCache::getPrettyClassName,
          symbolCache.accessPolicy(),
          paramTypes,
          diagnostics);
      if (diagnostics.accessDeniedRequest() != null) {
        throw new JavaAccessDeniedException(diagnostics.accessDeniedRequest());
      }
      throw diagnostics.createException();
    }
  }

  sealed interface PendingUnwind {
    record None() implements PendingUnwind {
      static final None INSTANCE = new None();
    }

    record Return(Object value) implements PendingUnwind {}

    record Jump(int target) implements PendingUnwind {}

    record Rethrow(RuntimeException exception) implements PendingUnwind {}
  }

  public static class Context {
    protected static final Object NOT_ASSIGNED = new Object();
    private Context
        callingContext; // for returning to caller in compiled mode (non-final for generators)
    private final Context enclosingContext; // for resolving variables
    final ClassMethodName classMethodName;
    private final Deque<PendingUnwind> unwindStack = new ArrayDeque<>();
    private Object ctorResult; // Non-null if this is a ctor.
    private boolean isGenerator = false;
    PyjClassContainer superThisClass; // Non-null inside a method (for zero-arg super()).
    Context superSelfContext; // Context holding the first arg (self/cls) for zero-arg super().
    Integer superSelfIndex; // Variable index of first arg in superSelfContext.

    protected GlobalContext globals;

    private List<Object> dataStack = new ArrayList<>();
    List<Object> variables = new ArrayList<>();
    public final Code code;
    public int ip = 0; // instruction pointer

    public RuntimeException exception; // Set when an exception is active in this context.

    public Context callingContext() {
      return callingContext;
    }

    public void setCaller(Context callingContext) {
      this.callingContext = callingContext;
    }

    public boolean isGenerator() {
      return isGenerator;
    }

    public void pushData(Object data) {
      if (debug) logger.log("push: " + data);
      dataStack.add(data);
    }

    public Object popData() {
      var data = dataStack.remove(dataStack.size() - 1);
      if (debug) logger.log("pop: " + data);
      return data;
    }

    public Object peekData() {
      if (dataStack.isEmpty()) {
        throw new IllegalStateException("Context data stack is empty");
      }
      var data = dataStack.get(dataStack.size() - 1);
      if (debug) logger.log("peek: " + data);
      return data;
    }

    public Object getData(int index) {
      if (index < 0) {
        index = dataStack.size() + index;
      }
      var data = dataStack.get(index);
      if (debug) logger.log("get[%d]: %s", index, data);
      return data;
    }

    public int dataStackSize() {
      return dataStack.size();
    }

    public String getDebugCode() {
      var output = new StringBuilder();
      output.append("%s in %s:\n".formatted(classMethodName, this));
      if (code == null) {
        output.append("No code in this context.");
      } else {
        output.append(code.instructions().toStringWithInstructionPointer(ip));
      }
      return output.toString();
    }

    // Default constructor is used only for GlobalContext subclass.
    private Context(Code code) {
      callingContext = null;
      enclosingContext = null;
      classMethodName = new ClassMethodName("<>", "<>");
      this.code = code;
    }

    private Context(
        GlobalContext globals, Context callingContext, Context enclosingContext, Code code) {
      this(
          globals,
          callingContext,
          enclosingContext,
          enclosingContext.classMethodName,
          code,
          /* isGenerator= */ false);
      this.superThisClass = enclosingContext.superThisClass;
      this.superSelfContext = enclosingContext.superSelfContext;
      this.superSelfIndex = enclosingContext.superSelfIndex;
    }

    private Context(
        GlobalContext globals,
        Context callingContext,
        Context enclosingContext,
        ClassMethodName classMethodName,
        Code code,
        boolean isGenerator) {
      this.globals = globals;
      this.callingContext = callingContext;
      this.enclosingContext = enclosingContext == globals ? null : enclosingContext;
      this.classMethodName = classMethodName;
      this.code = code;
      this.variables =
          new ArrayList<>(Collections.nCopies(code.variableNames.size(), NOT_ASSIGNED));
      this.isGenerator = isGenerator;
    }

    public Environment env() {
      return globals;
    }

    public void enterFunction(String filename, int lineno) {
      globals.getCallStack().push(new CallSite(classMethodName, filename, lineno));
    }

    public void leaveFunction() {
      globals.getCallStack().pop();
    }

    public Object checkCtorResult(Object returnValue) {
      if (ctorResult == null) {
        return returnValue;
      } else {
        if (returnValue != null) {
          throw new IllegalArgumentException(
              "%s() should return None, not '%s'"
                  .formatted(classMethodName, getSimpleTypeName(returnValue)));
        }
        return ctorResult;
      }
    }

    public Context createLocalContext(
        Context callingContext,
        String enclosingClassName,
        String enclosingMethodName,
        Code code,
        boolean isGenerator) {
      return new Context(
          globals,
          callingContext,
          /* enclosingContext= */ this,
          new ClassMethodName(enclosingClassName, enclosingMethodName),
          code,
          isGenerator);
    }

    public Context createLocalContext(Context callingContext) {
      return new Context(globals, callingContext, /* enclosingContext= */ this, new Code());
    }

    private static boolean isPyjinnSource(String filename) {
      if (filename == null) {
        return false;
      }
      filename = filename.toLowerCase();
      return filename.endsWith(".pyj") || filename.endsWith(".py") || filename.equals("<stdin>");
    }

    void appendScriptStack(int lineno, Exception e) {
      var callStack = globals.getCallStack();
      var stackTrace = e.getStackTrace();
      if (stackTrace.length > 0 && !isPyjinnSource(stackTrace[0].getFileName())) {
        var scriptStack = new ArrayList<CallSite>();
        scriptStack.add(new CallSite(classMethodName, globals.moduleFilename, lineno));
        scriptStack.addAll(callStack);

        var newStackTrace = new StackTraceElement[stackTrace.length + scriptStack.size()];
        for (int i = 0; i < scriptStack.size(); ++i) {
          var scriptFrame = scriptStack.get(i);
          newStackTrace[i] =
              new StackTraceElement(
                  scriptFrame == null ? "<null>" : scriptFrame.classMethodName().type,
                  scriptFrame == null ? "<null>" : scriptFrame.classMethodName().method,
                  scriptFrame == null ? "<null>" : scriptFrame.filename,
                  scriptFrame == null ? -1 : scriptFrame.lineno());
        }
        System.arraycopy(stackTrace, 0, newStackTrace, scriptStack.size(), stackTrace.length);
        e.setStackTrace(newStackTrace);
      }
    }

    public void setBoundFunction(BoundFunction boundFunction) {
      set(boundFunction.functionDef().identifier().name(), boundFunction);
    }

    public void setLocalVarByIndex(int index, Object value) {
      variables.set(index, value);
      if (this == globals) {
        globals.vars.__setitem__(code.variableNames.get(index), value);
      }
    }

    public Object getLocalVarByIndex(int index) {
      var value = variables.get(index);
      if (value == NOT_ASSIGNED) {
        throw new IllegalArgumentException(
            "Variable not assigned: " + code.variableNames.get(index));
      }
      return value;
    }

    public void set(String name, Object value) {
      if (this != globals && code.globals.contains(name)) {
        globals.set(name, value);
      } else if (enclosingContext != null && code.nonlocals.contains(name)) {
        // TODO(maxuser): Verify that this works for multiple levels of nested functions without an
        // intervening nonlocal declaration.
        enclosingContext.set(name, value);
      } else {
        Integer index = code.variableNameToIndex.apply(name);
        if (index != null) {
          variables.set(index, value);
          if (this == globals) {
            globals.vars.__setitem__(name, value);
          }
        } else if (this == globals) {
          // Allow variables to be added dynamically to global scope without compilation.
          globals.globalVariableNames.add(name);
          globals.updateGlobalVariableMappings();
          set(name, value); // Try again now that variable has been defined.
        } else {
          throw new IllegalArgumentException("Variable not found: " + name);
        }
      }
    }

    public void setVariable(Identifier id, Object value) {
      set(id.name(), value);
    }

    public Object get(String name) {
      if (this != globals && code.globals.contains(name)) {
        return globals.get(name);
      }
      Integer index = code.variableNameToIndex.apply(name);
      if (index != null) {
        return variables.get(index);
      } else if (enclosingContext != null) {
        return enclosingContext.get(name);
      } else if (this != globals) {
        return globals.get(name);
      } else {
        throw new IllegalArgumentException("Variable not found: " + name);
      }
    }

    public void del(String name) {
      if (this != globals && code.globals.contains(name)) {
        globals.del(name);
        return;
      }
      // TODO(maxuser): Support del of nonlocal variables.
      Integer index = code.variableNameToIndex.apply(name);
      if (index == null) {
        throw new IllegalArgumentException(String.format("Name '%s' is not defined", name));
      }
      variables.set(index, NOT_ASSIGNED);
    }

    void pushUnwind(PendingUnwind unwind) {
      unwindStack.push(unwind);
    }

    PendingUnwind popUnwind() {
      return unwindStack.pop();
    }

    void popUnwindsDownTo(int targetDepth) {
      while (unwindStack.size() > targetDepth) {
        unwindStack.pop();
      }
    }
  }
}
