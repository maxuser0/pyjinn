// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.pyjinn.parser.PyjinnParser;

public class ScriptTest {
  private Script script;
  private Script.Environment env;

  @Test
  public void strMethods() throws Exception {
    env = execute("output = 'foobarbaz'.startswith('foo')");
    assertTrue((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.startswith('foo', 1)");
    assertFalse((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.startswith('ba', 3, 6)");
    assertTrue((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.startswith('az', 3, 6)");
    assertFalse((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.endswith('baz')");
    assertTrue((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.endswith('baz', 8)");
    assertFalse((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.endswith('ar', 3, 6)");
    assertTrue((Boolean) env.get("output"));

    env = execute("output = 'foobarbaz'.endswith('ba', 3, 6)");
    assertFalse((Boolean) env.get("output"));

    env = execute("output = 'FooBar'.upper()");
    assertEquals("FOOBAR", (String) env.get("output"));

    env = execute("output = 'FooBar'.lower()");
    assertEquals("foobar", (String) env.get("output"));

    env = execute("output = '::'.join(['foo', 'bar', 'baz'])");
    assertEquals("foo::bar::baz", env.get("output"));

    env = execute("output = 'foo\\tbar   baz  '.split()");
    assertEquals(new Script.PyjList(List.of("foo", "bar", "baz")), env.get("output"));

    env = execute("output = 'foo[bar]'.split('[')");
    assertEquals(new Script.PyjList(List.of("foo", "bar]")), env.get("output"));

    env = execute("output = ' \\tfoo \\n'.strip()");
    assertEquals("foo", (String) env.get("output"));

    env = execute("output = ' \\tfoo \\n'.lstrip()");
    assertEquals("foo \n", (String) env.get("output"));

    env = execute("output = ' \\tfoo \\n'.rstrip()");
    assertEquals(" \tfoo", (String) env.get("output"));

    env = execute("output = 'abfoocd'.strip('abcd')");
    assertEquals("foo", (String) env.get("output"));

    env = execute("output = 'abfoocd'.lstrip('abcd')");
    assertEquals("foocd", (String) env.get("output"));

    env = execute("output = 'abfoocd'.rstrip('abcd')");
    assertEquals("abfoo", (String) env.get("output"));

    env = execute("output = 'foobarbaz'.find('bar')");
    assertEquals(3, (Integer) env.get("output"));

    env = execute("output = 'foo'.find('bar')");
    assertEquals(-1, (Integer) env.get("output"));

    env = execute("output = 'ofooboozoo'.replace('oo', '--')");
    assertEquals("of--b--z--", (String) env.get("output"));

    env = execute("output = 'ofooboozoo'.replace('oo', '--', -1)");
    assertEquals("of--b--z--", (String) env.get("output"));

    env = execute("output = 'ofooboozoo'.replace('oo', '--', 2)");
    assertEquals("of--b--zoo", (String) env.get("output"));
  }

  @Test
  public void sum() throws Exception {
    env = execute("output = sum(())");
    assertEquals(0, (Integer) env.get("output"));

    env = execute("output = sum((), 42)");
    assertEquals(42, (Integer) env.get("output"));

    env = execute("output = sum([1, 4, 9])");
    assertEquals(14, (Integer) env.get("output"));

    env = execute("output = sum([1, 4, 9], 100)");
    assertEquals(114, (Integer) env.get("output"));
  }

  @Test
  public void javaString() throws Exception {
    // str.split() separator interpreted as a literal string
    env = execute("output = 'foo[xyz]bar'.split('[xyz]')");
    assertEquals(new Script.PyjList(List.of("foo", "bar")), env.get("output"));

    // String.split() separator interpreted as a regex
    env = execute("output = JavaString('foo[xyz]bar').split('[xyz]')");
    assertArrayEquals(new String[] {"foo[", "", "", "]bar"}, (String[]) env.get("output"));
  }

  @Test
  public void functionConversionToInterface() throws Exception {
    env =
        execute(
            """
            called = False
            def set_called():
              global called
              called = True

            Runnable = JavaClass("java.lang.Runnable")
            runnable = Runnable(set_called)
            runnable.run()
            """);
    assertTrue((Boolean) env.get("called"));
  }

  public interface NestedInterface {
    void doSomething();
  }

  @Test
  public void functionConversionToNestedInterface() throws Exception {
    env =
        execute(
            """
            called = False
            def set_called():
              global called
              called = True

            ScriptTest = JavaClass("org.pyjinn.interpreter.ScriptTest")
            nested = ScriptTest.NestedInterface(set_called)
            nested.doSomething()
            """);
    assertTrue((Boolean) env.get("called"));
  }

  public record NestedClass(String foo) {}

  @Test
  public void nestedClassCtor() throws Exception {
    env =
        execute(
            """
            ScriptTest = JavaClass("org.pyjinn.interpreter.ScriptTest")
            nested = ScriptTest.NestedClass("hello")
            output = nested.foo()
            """);
    assertEquals("hello", (String) env.get("output"));
  }

  @Test
  public void varargs() throws Exception {
    env =
        execute(
            """
            args_array = None

            def foo(*args):
              global args_array
              args_array = JavaArray(args)

            foo("foo", "bar")
            """);

    assertArrayEquals(new Object[] {"foo", "bar"}, (Object[]) env.get("args_array"));
  }

  @Test
  public void keywordOnlyArgs() throws Exception {
    env =
        execute(
            """
            args_array = None
            x_arg = None
            y_arg = None

            def foo(*args, x, y=99):
              global args_array, x_arg, y_arg
              args_array = JavaArray(args)
              x_arg = x
              y_arg = y

            foo(1, 2, x=3)
            """);

    assertArrayEquals(new Object[] {1, 2}, (Object[]) env.get("args_array"));
    assertEquals(3, env.get("x_arg"));
    assertEquals(99, env.get("y_arg"));
  }

  @Test
  public void disallowExtraneousPositionalArgsWithoutStar() throws Exception {
    var exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> {
              execute(
                  """
                  def foo(x):
                    pass

                  foo(1, 2)
                  """);
            });
    assertEquals(
        "Too many positional args passed to foo(); expected 1 but got 2", exception.getMessage());
  }

  @Test
  public void disallowExtraneousPositionalArgsWithUnnamedStar() throws Exception {
    var exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> {
              execute(
                  """
                  def foo(x, *, y=11, z=22):
                    pass

                  foo(1, 2)
                  """);
            });
    assertEquals(
        "Too many positional args passed to foo(); expected 1 but got 2", exception.getMessage());
  }

  @Test
  public void disallowDuplicateArgNames() throws Exception {
    var exception =
        assertThrows(
            Script.ParseException.class,
            () -> {
              execute("def foo(x, x): pass");
            });
    assertEquals("Duplicate argument 'x' in definition of function foo()", exception.getMessage());
  }

  @Test
  public void packKeywordArgs() throws Exception {
    env =
        execute(
            """
            a = None
            b = None
            c = None

            def foo(x, y, z):
              global a, b, c
              a = x
              b = y
              c = z

            args = {"x": "first", "y": "second", "z": "third"}
            foo(**args)
            """);

    assertEquals("first", env.get("a"));
    assertEquals("second", env.get("b"));
    assertEquals("third", env.get("c"));
  }

  @Test
  public void unpackKeywordArgs() throws Exception {
    env =
        execute(
            """
            kwargs = None

            def foo(**kw):
              global kwargs
              kwargs = kw

            foo(x=0, y=1, z=2)
            """);

    var kwargs = env.get("kwargs");
    assertNotNull(kwargs);
    assertEquals(Script.PyjDict.class, kwargs.getClass());
    var dict = (Script.PyjDict) kwargs;
    assertEquals(3, dict.__len__());
    assertEquals(0, dict.get("x"));
    assertEquals(1, dict.get("y"));
    assertEquals(2, dict.get("z"));
  }

  @Test
  public void unpackKeywordArgsAfterNamedArgs() throws Exception {
    env =
        execute(
            """
            gx = None
            gy = None
            kwargs = None

            def foo(x, y, **kw):
              global gx, gy, kwargs
              gx = x
              gy = y
              kwargs = kw

            foo(x=0, y=1, z=2)
            """);

    assertEquals(0, env.get("gx"));
    assertEquals(1, env.get("gy"));

    var kwargs = env.get("kwargs");
    assertNotNull(kwargs);
    assertEquals(Script.PyjDict.class, kwargs.getClass());
    var dict = (Script.PyjDict) kwargs;
    assertEquals(1, dict.__len__());
    assertEquals(2, dict.get("z"));
  }

  @Test
  public void dictEmpty() throws Exception {
    env = execute("output = dict()");
    var output = env.get("output");
    assertNotNull(output);
    assertEquals(Script.PyjDict.class, output.getClass());
    var dict = (Script.PyjDict) output;
    assertEquals(0, dict.__len__());
  }

  @Test
  public void dictFromKeywords() throws Exception {
    env = execute("output = dict(x=1, y=2)");
    var output = env.get("output");
    assertNotNull(output);
    assertEquals(Script.PyjDict.class, output.getClass());
    var dict = (Script.PyjDict) output;
    assertEquals(2, dict.__len__());
    assertEquals(1, dict.get("x"));
    assertEquals(2, dict.get("y"));
  }

  @Test
  public void dictFromIterablePairs() throws Exception {
    env = execute("output = dict([(1, 2), (3, 4)])");
    var output = env.get("output");
    assertNotNull(output);
    assertEquals(Script.PyjDict.class, output.getClass());
    var dict = (Script.PyjDict) output;
    assertEquals(2, dict.__len__());
    assertEquals(2, dict.get(1));
    assertEquals(4, dict.get(3));
  }

  @Test
  public void dictCopy() throws Exception {
    env =
        execute(
            """
            d1 = dict(x=0, y=1)
            d2 = dict(d1)
            d2["z"] = "three"
            """);
    var d1 = env.get("d1");
    assertNotNull(d1);
    assertEquals(Script.PyjDict.class, d1.getClass());
    var dict1 = (Script.PyjDict) d1;

    var d2 = env.get("d2");
    assertNotNull(d2);
    assertEquals(Script.PyjDict.class, d2.getClass());
    var dict2 = (Script.PyjDict) d2;

    assertEquals(2, dict1.__len__());
    assertEquals(3, dict2.__len__());
  }

  @Test
  public void dictClear() throws Exception {
    env =
        execute(
            """
            d = dict(x=0, y=1)
            d.clear()
            """);

    assertEquals(new Script.PyjDict(), getVariable(Script.PyjDict.class, "d"));
  }

  @Test
  public void floorDivision() throws Exception {
    env =
        execute(
            """
            a = 11 // 2
            b = 11.0 // 2
            c = -11 // 2
            d = 11 // -2
            e = -11 // -2
            f = -11.0 // 2
            """);

    assertVariableValue(5, "a");
    assertVariableValue(5.0, "b");
    assertVariableValue(-6, "c");
    assertVariableValue(-6, "d");
    assertVariableValue(5, "e");
    assertVariableValue(-6.0, "f");
  }

  @Test
  public void registerAtExit() throws Exception {
    execute(
        """
        array = JavaArray((None,))

        def on_exit(message):
          array[0] = message

        __atexit_register__(on_exit, "finished")
        """);

    var array = getVariable(Object[].class, "array");
    assertArrayEquals(new Object[] {null}, array);

    script.exit();
    assertArrayEquals(new Object[] {"finished"}, array);
  }

  @Test
  public void registerAtExitWithKeywordArgs() throws Exception {
    execute(
        """
        array = JavaArray((None,))

        def on_exit(**args):
          array[0] = args

        __atexit_register__(on_exit, x="foo", y="bar")
        """);

    var array = getVariable(Object[].class, "array");
    assertArrayEquals(new Object[] {null}, array);

    script.exit();
    assertEquals(1, array.length);
    assertNotNull(array[0]);
    assertEquals(Script.PyjDict.class, array[0].getClass());

    var dict = (Script.PyjDict) array[0];
    assertEquals(2, dict.__len__());
    assertEquals("foo", dict.get("x"));
    assertEquals("bar", dict.get("y"));
  }

  @Test
  public void registerAtExitWithVarArgsAndKeywordArgs() throws Exception {
    execute(
        """
        array = JavaArray((None, None))

        def on_exit(*args, **kwargs):
          array[0] = args
          array[1] = kwargs

        __atexit_register__(on_exit, 99, 100, x="foo", y="bar")
        """);

    var array = getVariable(Object[].class, "array");
    assertArrayEquals(new Object[] {null, null}, array);

    script.exit();
    assertEquals(2, array.length);

    assertNotNull(array[0]);
    assertEquals(Script.PyjTuple.class, array[0].getClass());
    var args = (Script.PyjTuple) array[0];
    assertEquals(2, args.__len__());
    assertEquals(99, args.__getitem__(0));
    assertEquals(100, args.__getitem__(1));

    assertNotNull(array[1]);
    assertEquals(Script.PyjDict.class, array[1].getClass());
    var kwargs = (Script.PyjDict) array[1];
    assertEquals(2, kwargs.__len__());
    assertEquals("foo", kwargs.get("x"));
    assertEquals("bar", kwargs.get("y"));
  }

  @Test
  public void unregisterAtExit() throws Exception {
    execute(
        """
        array = JavaArray((None,))

        def on_exit(message):
          array[0] = message

        __atexit_register__(on_exit, "finished")
        __atexit_unregister__(on_exit)
        """);

    var array = getVariable(Object[].class, "array");
    assertArrayEquals(new Object[] {null}, array);

    script.exit();
    assertArrayEquals(new Object[] {null}, array);
  }

  @Test
  public void varargExpression() throws Exception {
    execute("output = int(*[3.14])");
    assertEquals(3, getVariable(Integer.class, "output"));
  }

  @Test
  public void emptyVarargs() throws Exception {
    execute("output = int(3.14, *[])");
    assertEquals(3, getVariable(Integer.class, "output"));
  }

  @Test
  public void emptyKeywordArgs() throws Exception {
    // Verifies that `**{}` doesn't produce an additional kwargs param to params to
    // Script.Function.call(env, params).
    execute("output = int(3.14, **{})");
    assertEquals(3, getVariable(Integer.class, "output"));
  }

  @Test
  public void tupleConstructor() throws Exception {
    execute(
        """
        x = type((1, 2, 3))
        y = type(x([1, 2, 3]))
        z = type(tuple([1, 2, 3]))
        """);
    assertEquals("tuple", getVariable(Script.PyjClass.class, "x").name);
    assertEquals("tuple", getVariable(Script.PyjClass.class, "y").name);
    assertEquals("tuple", getVariable(Script.PyjClass.class, "z").name);
    assertEquals(Script.PyjTuple.TYPE, getVariable(Script.PyjClass.class, "tuple"));
  }

  @Test
  public void listConstructor() throws Exception {
    execute(
        """
        x = type([1, 2, 3])
        y = type(x((1, 2, 3)))
        z = type(list((1, 2, 3)))
        """);
    assertEquals("list", getVariable(Script.PyjClass.class, "x").name);
    assertEquals("list", getVariable(Script.PyjClass.class, "y").name);
    assertEquals("list", getVariable(Script.PyjClass.class, "z").name);
    assertEquals(Script.PyjList.TYPE, getVariable(Script.PyjClass.class, "list"));
  }

  @Test
  public void dictConstructor() throws Exception {
    execute(
        """
        x = type({1: 2, 3: 4})
        y = type(x([[1, 2], [3, 4]]))
        z = type(dict([[1, 2], [3, 4]]))
        """);
    assertEquals("dict", getVariable(Script.PyjClass.class, "x").name);
    assertEquals("dict", getVariable(Script.PyjClass.class, "y").name);
    assertEquals("dict", getVariable(Script.PyjClass.class, "z").name);
    assertEquals(Script.PyjDict.TYPE, getVariable(Script.PyjClass.class, "dict"));
  }

  @Test
  public void constructListFromGenerator() throws Exception {
    execute(
        """
        def generate():
          yield 1
          yield 2
          yield 3
        output = list(generate())
        """);
    assertEquals(new Script.PyjList(List.of(1, 2, 3)), getVariable("output"));
  }

  @Test
  public void constructSetFromGenerator() throws Exception {
    execute(
        """
        def generate():
          yield 1
          yield 2
          yield 2  # duplicate ignored by set constructor
          yield 3
        output = set(generate())
        """);
    assertEquals(new Script.PyjSet(Set.of(1, 2, 3)), getVariable("output"));
  }

  @Test
  public void javaStringConstructor() throws Exception {
    execute(
        """
        String = JavaClass("org.pyjinn.interpreter.JavaString")
        Byte = JavaClass("java.lang.Byte")
        some_bytes = JavaArray(
            (Byte.valueOf("104"),  # 'h'
             Byte.valueOf("101"),  # 'e'
             Byte.valueOf("108"),  # 'l'
             Byte.valueOf("108"),  # 'l'
             Byte.valueOf("111")), # 'o'
            Byte.TYPE)
        output = String(some_bytes)  # String(byte[])
        """);
    assertEquals("hello", getVariable(String.class, "output"));
  }

  @Test
  public void isinstance() throws Exception {
    execute(
        """
        @dataclass
        class Foo:
          x: int = 0

        @dataclass
        class Bar:
          x: int = 0

        foo = Foo()
        test1 = isinstance(foo, Foo)
        test2 = isinstance(foo, Bar)

        none_type = type(None)
        test3 = isinstance(None, none_type)

        test4 = isinstance(0, int)
        test5 = isinstance(0, float)
        test6 = isinstance(True, bool)
        test7 = isinstance(True, str)
        test8 = isinstance("foo", str)
        test9 = isinstance("foo", Foo)
        test10 = isinstance(None, str)
        """);
    assertEquals("NoneType", getVariable(Script.PyjClass.class, "none_type").name);
    assertTrue(getVariable(Boolean.class, "test1"));
    assertFalse(getVariable(Boolean.class, "test2"));
    assertTrue(getVariable(Boolean.class, "test3"));
    assertTrue(getVariable(Boolean.class, "test4"));
    assertFalse(getVariable(Boolean.class, "test5"));
    assertTrue(getVariable(Boolean.class, "test6"));
    assertFalse(getVariable(Boolean.class, "test7"));
    assertTrue(getVariable(Boolean.class, "test8"));
    assertFalse(getVariable(Boolean.class, "test9"));
    assertFalse(getVariable(Boolean.class, "test10"));
  }

  @Test
  public void addTuples() throws Exception {
    execute("output = (2, 4) + (6, 8)");
    var tuple = getVariable(Script.PyjTuple.class, "output");
    assertEquals(4, tuple.__len__());
    assertEquals(2, tuple.__getitem__(0));
    assertEquals(4, tuple.__getitem__(1));
    assertEquals(6, tuple.__getitem__(2));
    assertEquals(8, tuple.__getitem__(3));
  }

  @Test
  public void starExpansionInTupleLiteral() throws Exception {
    execute("output = (*(2, 4), *(6, 8))");
    var tuple = getVariable(Script.PyjTuple.class, "output");
    assertEquals(4, tuple.__len__());
    assertEquals(2, tuple.__getitem__(0));
    assertEquals(4, tuple.__getitem__(1));
    assertEquals(6, tuple.__getitem__(2));
    assertEquals(8, tuple.__getitem__(3));
  }

  @Test
  public void starExpansionInListLiteral() throws Exception {
    execute("output = [*(2, 4), *[6, 8]]");
    var list = getVariable(Script.PyjList.class, "output");
    assertEquals(4, list.__len__());
    assertEquals(2, list.__getitem__(0));
    assertEquals(4, list.__getitem__(1));
    assertEquals(6, list.__getitem__(2));
    assertEquals(8, list.__getitem__(3));
  }

  @Test
  public void returnMultipleValues() throws Exception {
    execute(
        """
        def foo(): return 1, 2
        output = foo()
        """);
    var tuple = getVariable(Script.PyjTuple.class, "output");
    assertEquals(2, tuple.__len__());
    assertEquals(1, tuple.__getitem__(0));
    assertEquals(2, tuple.__getitem__(1));
  }

  @Test
  public void compareTuples() throws Exception {
    execute(
        """
        a = (1, 2, 3) > (1, 2)
        b = (1, 2, 3) >= (1, 2)
        c = (1, 2, 4) < (1, 2, 4)
        d = (1, 2, 4) <= (1, 2, 4)
        e = (1, 2) >= (1, 2, 3)
        """);
    boolean a = getVariable(Boolean.class, "a");
    boolean b = getVariable(Boolean.class, "b");
    boolean c = getVariable(Boolean.class, "c");
    boolean d = getVariable(Boolean.class, "d");
    boolean e = getVariable(Boolean.class, "e");
    assertTrue(a);
    assertTrue(b);
    assertFalse(c);
    assertTrue(d);
    assertFalse(e);
  }

  @Test
  public void compareLists() throws Exception {
    execute(
        """
        a = [1, 2, 3] > [1, 2]
        b = [1, 2, 3] >= [1, 2]
        c = [1, 2, 4] < [1, 2, 4]
        d = [1, 2, 4] <= [1, 2, 4]
        e = [1, 2] >= [1, 2, 3]
        """);
    boolean a = getVariable(Boolean.class, "a");
    boolean b = getVariable(Boolean.class, "b");
    boolean c = getVariable(Boolean.class, "c");
    boolean d = getVariable(Boolean.class, "d");
    boolean e = getVariable(Boolean.class, "e");
    assertTrue(a);
    assertTrue(b);
    assertFalse(c);
    assertTrue(d);
    assertFalse(e);
  }

  public static int numberMethod(int x) {
    return x;
  }

  public static long numberMethod(long x) {
    return x;
  }

  public static float numberMethod(float x) {
    return x;
  }

  public static double numberMethod(double x) {
    return x;
  }

  public static float floatMethod(float x) {
    return x;
  }

  @Test
  public void numericConversions() throws Exception {
    execute(
        """
        ScriptTest = JavaClass("org.pyjinn.interpreter.ScriptTest")
        a = ScriptTest.numberMethod(1234)
        b = ScriptTest.numberMethod(12345678901)
        c = ScriptTest.numberMethod(JavaFloat(3.14))
        d = ScriptTest.numberMethod(3.14)
        e = ScriptTest.floatMethod(3.14)
        f = ScriptTest.numberMethod(JavaInt(12345678901))
        g = isinstance(JavaFloat(3.14), JavaFloat)
        h = isinstance(123, JavaInt)
        i = isinstance(JavaInt(123), JavaInt)
        j = isinstance(JavaInt(123), int)
        k = isinstance(12_345_678_901, int)
        l = isinstance(12_345_678_901, JavaInt)
        """);
    var a = getVariable(Integer.class, "a");
    var b = getVariable(Long.class, "b");
    var c = getVariable(Float.class, "c");
    var d = getVariable(Double.class, "d");
    var e = getVariable(Float.class, "e");
    var f = getVariable(Integer.class, "f");
    var g = getVariable(Boolean.class, "g");
    var h = getVariable(Boolean.class, "h");
    var i = getVariable(Boolean.class, "i");
    var j = getVariable(Boolean.class, "j");
    var k = getVariable(Boolean.class, "k");
    var l = getVariable(Boolean.class, "l");
    assertEquals(1234, a);
    assertEquals(12345678901L, b);
    assertEquals(3.14f, c);
    assertEquals(3.14, d);
    assertEquals(3.14f, e);
    assertEquals((int) 12345678901L, f);
    assertTrue(g);
    assertTrue(h);
    assertTrue(i);
    assertTrue(j);
    assertTrue(k);
    assertFalse(l);
  }

  @Test
  public void primitiveDefaults() throws Exception {
    execute(
        """
        a = float()
        b = int()
        c = str()
        d = JavaFloat()
        e = JavaInt()
        """);
    var a = getVariable(Double.class, "a");
    var b = getVariable(Integer.class, "b");
    var c = getVariable(String.class, "c");
    var d = getVariable(Float.class, "d");
    var e = getVariable(Integer.class, "e");
    assertEquals(0.0, a);
    assertEquals(0, b);
    assertEquals("", c);
    assertEquals(0.0f, d);
    assertEquals(0, e);
  }

  @Test
  public void intLiterals() throws Exception {
    execute(
        """
        a = 123
        b = 0x123
        c = 12_345_678_901
        d = 0x123_4567_8901
        e = 0b111
        f = 0b11110000_11110000_11110000_11110000_11110000
        """);
    var a = getVariable(Integer.class, "a");
    var b = getVariable(Integer.class, "b");
    var c = getVariable(Long.class, "c");
    var d = getVariable(Long.class, "d");
    var e = getVariable(Integer.class, "e");
    var f = getVariable(Long.class, "f");
    assertEquals(123, a);
    assertEquals(0x123, b);
    assertEquals(12345678901L, c);
    assertEquals(0x12345678901L, d);
    assertEquals(0b111, e);
    assertEquals(0b1111000011110000111100001111000011110000L, f);
  }

  @Test
  public void intConstructor() throws Exception {
    execute(
        """
        a = int(123)
        b = int("1_23")
        c = int("1_23", 16)
        d = int(12_345_678_901)
        e = int("123_4567_8901", base=16)
        f = int("123", 0)
        g = int("0x123", 0)
        h = int("0b111", 0)
        i = int("1111000011110000111100001111000011110000", 2)
        """);
    var a = getVariable(Integer.class, "a");
    var b = getVariable(Integer.class, "b");
    var c = getVariable(Integer.class, "c");
    var d = getVariable(Long.class, "d");
    var e = getVariable(Long.class, "e");
    var f = getVariable(Integer.class, "f");
    var g = getVariable(Integer.class, "g");
    var h = getVariable(Integer.class, "h");
    var i = getVariable(Long.class, "i");
    assertEquals(123, a);
    assertEquals(123, b);
    assertEquals(0x123, c);
    assertEquals(12345678901L, d);
    assertEquals(0x12345678901L, e);
    assertEquals(123, f);
    assertEquals(0x123, g);
    assertEquals(0b111, h);
    assertEquals(0b1111000011110000111100001111000011110000L, i);
  }

  @Test
  public void pow() throws Exception {
    execute(
        """
        a = 2 ** 0
        b = 2 ** 2
        c = 2 ** 8
        d = 3 ** 2
        e = 6 ** 3
        f = 2 ** 30
        g = 2 ** 31
        h = 2 ** 32
        i = 2 ** 60
        j = 2 ** 64
        """);
    var a = getVariable(Integer.class, "a");
    var b = getVariable(Integer.class, "b");
    var c = getVariable(Integer.class, "c");
    var d = getVariable(Integer.class, "d");
    var e = getVariable(Integer.class, "e");
    var f = getVariable(Integer.class, "f");
    var g = getVariable(Long.class, "g");
    var h = getVariable(Long.class, "h");
    var i = getVariable(Long.class, "i");
    var j = getVariable(Double.class, "j");
    assertEquals(1, a);
    assertEquals(4, b);
    assertEquals(256, c);
    assertEquals(9, d);
    assertEquals(216, e);
    assertEquals(1073741824, f);
    assertEquals(2147483648L, g);
    assertEquals(4294967296L, h);
    assertEquals(1152921504606846976L, i);
    assertEquals(1.8446744073709552E19, j);
  }

  @Test
  public void walrusOperator() throws Exception {
    execute("y = (x := 2) + 1");
    var x = getVariable(Integer.class, "x");
    var y = getVariable(Integer.class, "y");
    assertEquals(2, x);
    assertEquals(3, y);
  }

  @Test
  public void noneComparisons() throws Exception {
    execute(
        """
        a = (None is None)
        b = (None == None)
        c = (None is 0)
        d = (None == 0)
        e = (None != None)
        f = (None is not None)
        g = (None != 0)
        h = (None is not 0)
        """);
    assertTrue(getVariable(Boolean.class, "a"));
    assertTrue(getVariable(Boolean.class, "b"));
    assertFalse(getVariable(Boolean.class, "c"));
    assertFalse(getVariable(Boolean.class, "d"));
    assertFalse(getVariable(Boolean.class, "e"));
    assertFalse(getVariable(Boolean.class, "f"));
    assertTrue(getVariable(Boolean.class, "g"));
    assertTrue(getVariable(Boolean.class, "h"));
  }

  @Test
  public void set() throws Exception {
    execute(
        """
        s1 = {1, 2, 9, "foo", "bar"}
        s2 = set([2, 4, 6, "bar"])
        b1 = 9 in s1  # True
        b2 = 7 in s1  # False
        b3 = s1.issubset(s2)  # False
        b4 = s2.issubset(["bar", "baz", 0, 2, 4, 6])  # True
        s3 = s1.union(s2)
        s4 = s1.intersection(s2)
        s5 = s1.difference(s2)
        s6 = s1.symmetric_difference(s2)
        s7 = {1, 2} < {1, 2}  # False
        s8 = {1, 2} <= {1, 2}  # True
        s9 = {1, 2, 4} <= {1, 2, 3}  # False
        s10 = {1, 2, 3} >= {1, 2, 3}  # True
        s11 = {1, 2, 3} > {1, 2, 3}  # False
        s12 = 1 in {1, 2, 3}  # True
        s13 = 1 in {2, 4, 6}  # False
        s14 = 1 not in {1, 2, 3}  # False
        s15 = 1 not in {2, 4, 6}  # True
        s16 = {1, 2} == {1, 2}  # True
        s17 = {1, 2} == {1, 2, 3}  # False
        """);

    var s1 = getVariable(Script.PyjSet.class, "s1");
    assertEquals(s1.getJavaSet(), Set.of(1, 2, 9, "foo", "bar"));

    var s2 = getVariable(Script.PyjSet.class, "s2");
    assertEquals(s2.getJavaSet(), Set.of(2, 4, 6, "bar"));

    assertTrue(getVariable(Boolean.class, "b1"));
    assertFalse(getVariable(Boolean.class, "b2"));
    assertFalse(getVariable(Boolean.class, "b3"));
    assertTrue(getVariable(Boolean.class, "b4"));

    var s3 = getVariable(Script.PyjSet.class, "s3"); // union
    assertEquals(s3.getJavaSet(), Set.of(1, 2, 9, "foo", "bar", 4, 6));

    var s4 = getVariable(Script.PyjSet.class, "s4"); // intersection
    assertEquals(s4.getJavaSet(), Set.of(2, "bar"));

    var s5 = getVariable(Script.PyjSet.class, "s5"); // difference
    assertEquals(s5.getJavaSet(), Set.of(1, 9, "foo"));

    var s6 = getVariable(Script.PyjSet.class, "s6"); // symmetric_difference
    assertEquals(s6.getJavaSet(), Set.of(1, 9, "foo", 4, 6));

    assertFalse(getVariable(Boolean.class, "s7"));
    assertTrue(getVariable(Boolean.class, "s8"));
    assertFalse(getVariable(Boolean.class, "s9"));
    assertTrue(getVariable(Boolean.class, "s10"));
    assertFalse(getVariable(Boolean.class, "s11"));
    assertTrue(getVariable(Boolean.class, "s12"));
    assertFalse(getVariable(Boolean.class, "s13"));
    assertFalse(getVariable(Boolean.class, "s14"));
    assertTrue(getVariable(Boolean.class, "s15"));
    assertTrue(getVariable(Boolean.class, "s16"));
    assertFalse(getVariable(Boolean.class, "s17"));

    assertEquals(Script.PyjSet.TYPE, getVariable(Script.PyjClass.class, "set"));
  }

  @Test
  public void overloadedOperators() throws Exception {
    execute(
        """
        class Thing:
          def __init__(self, value):
            self.value = value
            self.setitem = None

          def __add__(self, rhs): return f"{self.value} + {rhs.value}"
          def __sub__(self, rhs): return f"{self.value} - {rhs.value}"
          def __mul__(self, rhs): return f"{self.value} * {rhs.value}"
          def __truediv__(self, rhs): return f"{self.value} / {rhs.value}"
          def __floordiv__(self, rhs): return f"{self.value} // {rhs.value}"
          def __pow__(self, rhs): return f"{self.value} ** {rhs.value}"
          def __mod__(self, rhs): return f"{self.value} % {rhs.value}"
          def __lshift__(self, rhs): return f"{self.value} << {rhs.value}"
          def __rshift__(self, rhs): return f"{self.value} >> {rhs.value}"

          def __eq__(self, rhs): return f"{self.value} == {rhs.value}"
          def __lt__(self, rhs): return f"{self.value} < {rhs.value}"
          def __le__(self, rhs): return f"{self.value} <= {rhs.value}"
          def __gt__(self, rhs): return f"{self.value} > {rhs.value}"
          def __ge__(self, rhs): return f"{self.value} >= {rhs.value}"
          def __ne__(self, rhs): return f"{self.value} != {rhs.value}"
          def __contains__(self, rhs): return f"{rhs.value} in {self.value}"

          def __len__(self): return f"len({self.value})"
          def __getitem__(self, key): return f"{self.value}[{key}]"
          def __setitem__(self, key, value): self.setitem = f"{self.value}[{key}] = {value}"
          def __call__(self, *args): return f"{self.value}({', '.join([str(x) for x in args])})"

        x = Thing("x")
        y = Thing("y")

        add = x + y
        sub = x - y
        mul = x * y
        truediv = x / y
        floordiv = x // y
        pow = x ** y
        mod = x % y
        lshift = x << y
        rshift = x >> y
        eq = x == y
        lt = x < y
        le = x <= y
        gt = x > y
        ge = x >= y
        ne = x != y
        contains = x in y
        length = len(x)
        getitem = x["y"]
        x["y"] = "z"
        setitem = x.setitem
        call = x("y", "z", 1, 2, 3)
        """);

    assertEquals(getVariable("add"), "x + y");
    assertEquals(getVariable("sub"), "x - y");
    assertEquals(getVariable("mul"), "x * y");
    assertEquals(getVariable("truediv"), "x / y");
    assertEquals(getVariable("floordiv"), "x // y");
    assertEquals(getVariable("pow"), "x ** y");
    assertEquals(getVariable("mod"), "x % y");
    assertEquals(getVariable("lshift"), "x << y");
    assertEquals(getVariable("rshift"), "x >> y");
    assertEquals(getVariable("eq"), "x == y");
    assertEquals(getVariable("lt"), "x < y");
    assertEquals(getVariable("le"), "x <= y");
    assertEquals(getVariable("gt"), "x > y");
    assertEquals(getVariable("ge"), "x >= y");
    assertEquals(getVariable("ne"), "x != y");
    assertEquals(getVariable("contains"), "x in y");
    assertEquals(getVariable("length"), "len(x)");
    assertEquals(getVariable("getitem"), "x[y]");
    assertEquals(getVariable("setitem"), "x[y] = z");
    assertEquals(getVariable("call"), "x(y, z, 1, 2, 3)");
  }

  @Test
  public void exceptions() throws Exception {
    execute(
        """
        NPE = JavaClass("java.lang.NullPointerException")
        ISE = JavaClass("java.lang.IllegalArgumentException")
        output = None
        done = False
        try:
          None.foo()  # NPE!
        except (NPE, ISE) as e:
          output = type(type(e))
        except:
          output = "unknown exception"
        finally:
          done = True
        """);

    assertEquals(getVariable("output"), NullPointerException.class);
    assertEquals(getVariable("done"), true);
  }

  @Test
  public void exceptionInLoop() throws Exception {
    execute(
        """
        normal_output = []
        for i in (-1, 0, 1):
          try:
            if i == 0:
              None.foo()
            else:
              normal_output.append(i)
          except:
            exception_output = f"Caught exception for {i=}"
        """);

    var normalOutput = getVariable(Script.PyjList.class, "normal_output");
    assertEquals(2, normalOutput.__len__());
    assertEquals(-1, normalOutput.__getitem__(0));
    assertEquals(1, normalOutput.__getitem__(1));

    assertEquals("Caught exception for i=0", getVariable("exception_output"));
  }

  @Test
  public void exceptClauses() throws Exception {
    execute(
        """
        Math = JavaClass("java.lang.Math")
        NullPointerException = JavaClass("java.lang.NullPointerException")
        ArithmeticException = JavaClass("java.lang.ArithmeticException")
        UnsupportedOperationException = JavaClass("java.lang.UnsupportedOperationException")

        def call_func(f, *args):
          try:
            f(*args)
            return "no exception"
          except ArithmeticException as e:
            return "caught ArithmeticException"
          except NullPointerException as e:
            return "caught NullPointerException"
          except UnsupportedOperationException as e:
            return "caught UnsupportedOperationException"
          except Exception as e:
            return f"caught {e.getClass().getSimpleName()}: {e.getMessage()}"

        arithmetic = call_func(lambda x, y: Math.floorDiv(x, y), 7, 0)
        null_pointer = call_func(lambda: None.foo)
        unsupported_op = call_func(lambda x, y: x + y, None, 2)
        """);

    assertEquals("caught ArithmeticException", getVariable("arithmetic"));
    assertEquals("caught NullPointerException", getVariable("null_pointer"));
    assertEquals("caught UnsupportedOperationException", getVariable("unsupported_op"));
  }

  @Test
  public void methodCalls() throws Exception {
    execute(
        """
        class Foo:
          def bar(self):
            return self.baz("bar")

          def baz(self, x):
            return x + "baz"

        foo = Foo()
        output = foo.bar()
        """);

    assertEquals(getVariable("output"), "barbaz");
  }

  @Test
  public void dataclass() throws Exception {
    execute(
        """
        @dataclass
        class Foo:
          x: str

          def bar(self):
            return self.baz("bar")

          def baz(self, x):
            return self.x + x + "baz"

        foo = Foo("foo")
        output = foo.bar()
        """);

    assertEquals(getVariable("output"), "foobarbaz");
  }

  @Test
  public void operators() throws Exception {
    execute(
        """
        class Foo:
          def __init__(self, n):
            self.n = n
          def __add__(self, x): return self.n + x
          def __len__(self):
            return self.n
          def __pow__(self, n):
            return self.n ** n
        foo = Foo(17)
        addition = foo + 3
        length = len(foo)
        power = foo ** 2
        power_of_2 = 2 ** 8
        """);

    assertEquals(getVariable("addition"), 20);
    assertEquals(getVariable("length"), 17);
    assertEquals(getVariable("power"), 289);
    assertEquals(getVariable("power_of_2"), 256);
  }

  @Test
  public void lambda() throws Exception {
    execute(
        """
        f = lambda i, k, *args, **kwargs: args[i] + kwargs[k]
        star_args = f(2, "two", "foo", "bar", "baz", two="boz")

        g = lambda x="foo", y="bar": x + y
        default_args = g(y="baz")
        """);

    assertEquals("bazboz", getVariable("star_args"));
    assertEquals("foobaz", getVariable("default_args"));
  }

  @Test
  public void comparison() throws Exception {
    execute(
        """
        @dataclass
        class Foo:
          x: list
          def __contains__(self, other):
            return other in self.x

        foo = Foo([1, 3, 5])
        is_in = 3 in foo
        not_in = 3 not in foo
        """);

    assertEquals(getVariable("is_in"), true);
    assertEquals(getVariable("not_in"), false);
  }

  @Test
  public void tupleAssignment() throws Exception {
    execute(
        """
        x, y = 7, 9
        """);

    assertEquals(getVariable("x"), 7);
    assertEquals(getVariable("y"), 9);
  }

  @Test
  public void listComprehension() throws Exception {
    execute(
        """
        x = 99
        output = [x  for x, y in [(0, 1), (7, 9), (88, 44)] if x > 0]
        """);

    var output = getVariable(Script.PyjList.class, "output");
    assertEquals(2, output.__len__());
    assertEquals(7, output.__getitem__(0));
    assertEquals(88, output.__getitem__(1));
    assertEquals(99, getVariable("x"));
  }

  @Test
  public void arrayIndex() throws Exception {
    execute(
        """
        @dataclass
        class Foo:
          data: list
          def __getitem__(self, i): return self.data[i]
          def __setitem__(self, i, x): self.data[i] = x

        foo = Foo([6, 7])
        foo[1] = 8
        output = foo[1]
        """);

    assertEquals(8, getVariable("output"));
  }

  @Test
  public void sliceExpression() throws Exception {
    execute(
        """
        x = [100, 101, 102, 103]
        slice_value = x[1:-1]
        x[1:-1] = [2]
        """);

    var sliceValue = getVariable(Script.PyjList.class, "slice_value");
    assertEquals(2, sliceValue.__len__());
    assertEquals(101, sliceValue.__getitem__(0));
    assertEquals(102, sliceValue.__getitem__(1));

    var x = getVariable(Script.PyjList.class, "x");
    assertEquals(3, x.__len__());
    assertEquals(100, x.__getitem__(0));
    assertEquals(2, x.__getitem__(1));
    assertEquals(103, x.__getitem__(2));
  }

  @Test
  public void formatString() throws Exception {
    execute(
        """
        x = "foo"
        y = "yoyo"
        z = 63
        w = 3.14159
        output = f"x={x}, {y=}, {z=:#08x}, {2*w=:.2f}"
        """);

    assertEquals("x=foo, y=yoyo, z=0x00003f, 2*w=6.28", getVariable("output"));
  }

  @Test
  public void augmentedAssignment() throws Exception {
    execute(
        """
        @dataclass
        class Foo:
          f: int

        x = 40
        x += 2

        a = [40]
        a[0] += 2
        y = a[0]

        foo = Foo(40)
        foo.f += 2
        z = foo.f
        """);

    assertEquals(42, getVariable("x"));
    assertEquals(42, getVariable("y"));
    assertEquals(42, getVariable("z"));
  }

  @Test
  public void delOperator() throws Exception {
    execute(
        """
        d = {"foo": 1, "bar": 2, "baz": 3}
        letters = ["alpha", "beta", "gamma"]
        words = ["first", "second", "third", "fourth", "last"]
        java_words = JavaList(["first", "second", "third", "fourth", "last"])
        del d["foo"], d["baz"], letters[1], words[1:-1], java_words[1:-1]
        keys = list(d.keys())
        """);

    var keys = getVariable(Script.PyjList.class, "keys");
    assertEquals(1, keys.__len__());
    assertEquals("bar", keys.__getitem__(0));

    var letters = getVariable(Script.PyjList.class, "letters");
    assertEquals(2, letters.__len__());
    assertEquals("alpha", letters.__getitem__(0));
    assertEquals("gamma", letters.__getitem__(1));

    var words = getVariable(Script.PyjList.class, "words");
    assertEquals(2, letters.__len__());
    assertEquals("first", words.__getitem__(0));
    assertEquals("last", words.__getitem__(1));

    var java_words = getVariable(List.class, "java_words");
    assertEquals(2, java_words.size());
    assertEquals("first", java_words.get(0));
    assertEquals("last", java_words.get(1));
  }

  @Test
  public void callMethodFromCtor() throws Exception {
    execute(
        """
        bar_called = False

        class Foo:
          def __init__(self):
            self.bar()

          def bar(self):
            global bar_called
            bar_called = True

        foo = Foo()
        """);

    assertEquals(true, getVariable("bar_called"));
  }

  @Test
  public void finallyAfterReturn() throws Exception {
    execute(
        """
        finally_called = False
        reached_unreachable = False
        def foo():
          global reached_unreachable
          try:
            return 42
            reached_unreachable = True
          finally:
            global finally_called
            finally_called = True
        output = foo()
        """);

    assertVariableValue(false, "reached_unreachable");
    assertVariableValue(true, "finally_called");
    assertVariableValue(42, "output");
  }

  @Test
  public void secondReturnFromFinally() throws Exception {
    execute(
        """
        def foo():
          try:
            return 1
          finally:
            return 2
        output = foo()
        """);

    assertVariableValue(2, "output");
  }

  @Test
  public void iter() throws Exception {
    execute(
        """
        input = [2, 4, 6]
        it = iter(input)
        output = []
        while True:
          try:
            output.append(next(it))
          except StopIteration:
            break
        """);

    assertEquals(new Script.PyjList(List.of(2, 4, 6)), getVariable("output"));
  }

  @Test
  public void generateFibonacciWithNext() throws Exception {
    execute(
        """
        def fibonacci():
          i, prev = 1, 0
          while True:
            yield i
            i, prev = i + prev, i

        f = fibonacci()
        output = []
        for i in range(5):
          output.append(next(f))
        """);

    assertEquals(new Script.PyjList(List.of(1, 1, 2, 3, 5)), getVariable("output"));
  }

  @Test
  public void generateFibonacciWithFor() throws Exception {
    execute(
        """
        def fibonacci():
          i, prev = 1, 0
          while True:
            yield i
            i, prev = i + prev, i

        output = []
        for i in fibonacci():
          output.append(i)
          if len(output) == 5:
            break
        """);

    assertEquals(new Script.PyjList(List.of(1, 1, 2, 3, 5)), getVariable("output"));
  }

  @Test
  public void generatorWithReturn() throws Exception {
    execute(
        """
        def yield_then_return():
          yield 10
          return 20

        f = yield_then_return()
        try:
          yielded = next(f)
          next(f)  # This will raise StopIteration.
        except StopIteration as e:
          returned = e.value
        """);

    assertEquals(10, getVariable("yielded"));
    assertEquals(20, getVariable("returned"));
  }

  @Test
  public void advanceGeneratorFromJava() throws Exception {
    execute(
        """
        def yield_values():
          yield 10
          yield 20
          return 30

        generator = yield_values()
        """);

    var generator = getVariable("generator");
    var next = getVariable(Script.Function.class, "next");

    Object[] params = new Object[] {generator};
    assertEquals(10, next.call(env, params));
    assertEquals(20, next.call(env, params));
    assertThrows(StopIteration.class, () -> next.call(env, params));
  }

  @Test
  public void generatorInsideFunction() throws Exception {
    execute(
        """
        def foo(n):
          def yield_values():
            for i in range(n):
              yield i
          return yield_values()

        output = []
        for i in foo(4):
          output.append(i)
        """);

    assertEquals(new Script.PyjList(List.of(0, 1, 2, 3)), getVariable("output"));
  }

  @Test
  public void assignmentFromYield() throws Exception {
    execute(
        """
        output = None

        def gen():
            global output
            output = yield 77

        g = gen()
        next(g)
        try:
          g.send(99)
        except StopIteration:
          pass
        """);

    assertEquals(99, getVariable("output"));
  }

  @Test
  public void yieldFrom() throws Exception {
    execute(
        """
        def generate_inner():
          yield 2
          yield 4
          yield 6
          return 7

        def generate_outer():
          yield from [1, 3, 5]
          return (yield from generate_inner())

        values = []
        result = None

        def consume(generator):
          global result
          try:
            for i in range(10):  # Finite, but enough to exhaust the generator.
              values.append(next(generator))
          except StopIteration as e:
            result = e.value

        consume(generate_outer())
        """);

    assertEquals(new Script.PyjList(List.of(1, 3, 5, 2, 4, 6)), getVariable("values"));
    assertEquals(7, getVariable("result"));
  }

  @Test
  public void sendNonNoneToUnstartedGenerator() throws Exception {
    var exception =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                execute(
                    """
                    def generate():
                      yield 1

                    g = generate()
                    g.send(0)
                    """));
    assertEquals(
        "Can't send non-None value to start a generator; sent Integer", exception.getMessage());
  }

  @Test
  public void asyncAwait() throws Exception {
    execute(
        """
        Coroutine = JavaClass("org.pyjinn.interpreter.Coroutine")

        # Fake sleep. Yields the number of seconds that it pretends to sleep.
        def sleep(seconds: int):
          yield seconds

        def run_as_generator(coroutine: Coroutine):
          if not isinstance(coroutine, Coroutine):
            raise Exception(f"Expected coroutine but got {type(coroutine)}")

          started = False
          while True:
            try:
              if not started:
                started = True
                value = coroutine.send(None)
                yield value
                continue

              value = coroutine.send(value)
              yield value
            except StopIteration as stop:
              return stop.value

        async def baz():
          await sleep(3)
          return ["BAZ"]

        async def bar():
          await sleep(2)
          output = await baz()
          output.append("BAR")
          return output

        async def foo():
          await sleep(1)
          output = await bar()
          output.append("FOO")
          await sleep(4)
          return output

        generator = run_as_generator(foo())
        yields = []
        try:
          yields.append(next(generator))  # sleep(1)
          yields.append(next(generator))  # sleep(2)
          yields.append(next(generator))  # sleep(3)
          yields.append(next(generator))  # sleep(4)
          yields.append(next(generator))  # raises StopIteration
        except StopIteration as stop:
          result = stop.value
        """);

    assertEquals(new Script.PyjList(List.of(1, 2, 3, 4)), getVariable("yields"));
    assertEquals(new Script.PyjList(List.of("BAZ", "BAR", "FOO")), getVariable("result"));
  }

  @Test
  public void undefLocalShadowingGlobal() throws Exception {
    var exception =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                execute(
                    """
                    x = 123
                    def foo():
                      x = 246  # Define local variable that shadows global.
                      del x  # Undefine local variable.
                      return x  # Access undefined local variable.

                    foo()
                    """));
    assertEquals("Variable not assigned: x", exception.getMessage());
  }

  @Test
  public void readLocalBeforeFirstLexicalAssignment() throws Exception {
    execute(
        """
        def foo():
          for i in (0, 1):
            if i == 1: return x
            else: x = 42

        output = foo()
        """);
    assertEquals(42, getVariable("output"));
  }

  @Test
  public void classFields() throws Exception {
    execute(
        """
        class Foo:
          x = 11
          y = 22

        foo_x = Foo.x
        foo_y = Foo.y
        """);
    assertEquals(11, getVariable("foo_x"));
    assertEquals(22, getVariable("foo_y"));
  }

  @Test
  public void localClass() throws Exception {
    execute(
        """
        def create_class(label):
          class Foo:
            x = label
          return Foo

        c1 = create_class("first")
        c1_x = c1().x

        c2 = create_class("second")
        c2_x = c2().x
        c1_x2 = c1().x
        """);
    assertEquals("first", getVariable("c1_x"));
    assertEquals("second", getVariable("c2_x"));
    assertEquals("first", getVariable("c1_x2"));
  }

  @Test
  public void setGlobalVariableFromOutsideScript() throws Exception {
    script = new Script();
    script.set("foo", 42);
    String source = "output = foo";
    var jsonAst = PyjinnParser.parse("script_test.pyj", source);
    script.compile(jsonAst);
    script.exec();
    assertEquals(42, script.get("output"));
    assertEquals(42, script.get("foo"));
  }

  @Test
  public void javaStreamFilterAndMapWithLambdas() throws Exception {
    env =
        execute(
            """
            python_list = [x for x in range(10) if x > 2]
            java_list = JavaList(python_list)
            filtered_java_list = java_list.stream().filter(lambda x: x < 7).map(lambda x: 2 * x).toList()
            after_stream = True
            """);
    assertEquals(List.of(6, 8, 10, 12), env.get("filtered_java_list"));
    assertEquals(true, env.get("after_stream"));
  }

  @Test
  public void withStatementBasic() throws Exception {
    execute(
        """
        events = []
        exit_args = None

        class CM:
          def __init__(self, value):
            self.value = value
          def __enter__(self):
            events.append("enter:" + self.value)
            return self.value
          def __exit__(self, exc_type, exc_val, exc_tb):
            global exit_args
            exit_args = (exc_type, exc_val, exc_tb)
            events.append("exit:" + self.value)
            return False

        with CM("a") as x:
          events.append("body:" + x)

        with CM("b"):
          events.append("body:b")
        """);
    assertEquals(
        new Script.PyjList(List.of("enter:a", "body:a", "exit:a", "enter:b", "body:b", "exit:b")),
        getVariable("events"));
    assertEquals("a", getVariable("x"));
    assertEquals(Script.PyjTuple.of(null, null, null), getVariable("exit_args"));
  }

  @Test
  public void withStatementTupleUnpackingAndTargets() throws Exception {
    execute(
        """
        class PairCM:
          def __enter__(self):
            return (10, 20)
          def __exit__(self, exc_type, exc_val, exc_tb):
            return False

        class Box:
          def __init__(self):
            self.val = None

        box = Box()
        arr = [None]

        with PairCM() as (a, b):
          pair_sum = a + b

        with PairCM() as box.val:
          pass

        with PairCM() as arr[0]:
          pass
        """);
    assertEquals(30, getVariable("pair_sum"));
    assertEquals(10, getVariable("a"));
    assertEquals(20, getVariable("b"));
    assertEquals(
        Script.PyjTuple.of(10, 20), getVariable(Script.PyjObject.class, "box").__dict__.get("val"));
    assertEquals(new Script.PyjList(List.of(Script.PyjTuple.of(10, 20))), getVariable("arr"));
  }

  @Test
  public void withStatementExceptionPropagation() throws Exception {
    execute(
        """
        events = []
        seen_type = None
        seen_val = None
        seen_tb = "sentinel"

        class CustomError:
          def __init__(self, msg):
            self.msg = msg

        class CM:
          def __enter__(self):
            events.append("enter")
            return self
          def __exit__(self, exc_type, exc_val, exc_tb):
            global seen_type, seen_val, seen_tb
            seen_type = exc_type
            seen_val = exc_val
            seen_tb = exc_tb
            events.append("exit")
            return False

        caught_msg = None
        try:
          with CM():
            events.append("body")
            raise CustomError("boom")
            events.append("unreachable")
        except CustomError as e:
          caught_msg = e.msg
          events.append("caught")

        type_matches = (seen_type == CustomError)
        val_matches = (seen_val.msg == "boom")
        tb_is_none = (seen_tb is None)
        """);
    assertEquals(
        new Script.PyjList(List.of("enter", "body", "exit", "caught")), getVariable("events"));
    assertEquals("boom", getVariable("caught_msg"));
    assertEquals(true, getVariable("type_matches"));
    assertEquals(true, getVariable("val_matches"));
    assertEquals(true, getVariable("tb_is_none"));
  }

  @Test
  public void withStatementExceptionSuppression() throws Exception {
    execute(
        """
        events = []

        class SuppressCM:
          def __enter__(self):
            events.append("enter")
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + str(exc_type == Exception))
            return True

        with SuppressCM():
          events.append("before_raise")
          raise Exception("suppressed")
          events.append("after_raise")
        events.append("after_with")
        """);
    assertEquals(
        new Script.PyjList(List.of("enter", "before_raise", "exit:True", "after_with")),
        getVariable("events"));
  }

  @Test
  public void withStatementErrorInEnterSkipsExit() throws Exception {
    execute(
        """
        events = []

        class BadEnterCM:
          def __enter__(self):
            events.append("enter")
            raise Exception("enter failed")
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit")
            return False

        caught = False
        try:
          with BadEnterCM():
            events.append("body")
        except Exception:
          caught = True
        """);
    assertEquals(new Script.PyjList(List.of("enter")), getVariable("events"));
    assertEquals(true, getVariable("caught"));
  }

  @Test
  public void withStatementErrorInExitReplacesOriginal() throws Exception {
    execute(
        """
        class BadExitCM:
          def __enter__(self):
            return self
          def __exit__(self, exc_type, exc_val, exc_tb):
            raise Exception("exit error")

        caught_msg = None
        try:
          with BadExitCM():
            raise Exception("body error")
        except Exception as e:
          caught_msg = e.getMessage()
        """);
    assertEquals("exit error", getVariable("caught_msg"));
  }

  @Test
  public void withStatementMultipleItemsAndParenthesized() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name, fail_enter=False, suppress=False):
            self.name = name
            self.fail_enter = fail_enter
            self.suppress = suppress
          def __enter__(self):
            events.append("enter:" + self.name)
            if self.fail_enter:
              raise Exception("fail:" + self.name)
            return self.name
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name + ":" + str(exc_type is not None))
            return self.suppress

        with (
          CM("1") as a,
          CM("2") as b,
        ):
          events.append("body:" + a + b)

        # Second __enter__ raises; first __exit__ must still run and can suppress it.
        with CM("3", suppress=True), CM("4", fail_enter=True):
          events.append("unreachable")
        events.append("done")
        """);
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:1",
                "enter:2",
                "body:12",
                "exit:2:False",
                "exit:1:False",
                "enter:3",
                "enter:4",
                "exit:3:True",
                "done")),
        getVariable("events"));
  }

  @Test
  public void withStatementNestedInnerSuppresses() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name, suppress=False):
            self.name = name
            self.suppress = suppress
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name + ":" + str(exc_type is not None))
            return self.suppress

        with CM("outer"):
          with CM("inner", suppress=True):
            raise Exception("boom")
          events.append("after_inner")
        """);
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:outer",
                "enter:inner",
                "exit:inner:True",
                "after_inner",
                "exit:outer:False")),
        getVariable("events"));
  }

  @Test
  public void withStatementReturnUnwinding() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name, fail_exit=False):
            self.name = name
            self.fail_exit = fail_exit
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            if self.fail_exit:
              raise Exception("exit_boom")
            return False

        def nested_return():
          with CM("a"), CM("b"):
            return 42

        def return_in_for_inside_with():
          with CM("outer"):
            for i in range(3):
              with CM("inner_" + str(i)):
                if i == 1:
                  return 99

        def return_aborted_by_exit_exception():
          try:
            with CM("bad", fail_exit=True):
              return 1
          except Exception:
            events.append("caught_exit_boom")
          return 2

        r1 = nested_return()
        r2 = return_in_for_inside_with()
        r3 = return_aborted_by_exit_exception()
        """);
    assertEquals(42, getVariable("r1"));
    assertEquals(99, getVariable("r2"));
    assertEquals(2, getVariable("r3"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:a",
                "enter:b",
                "exit:b",
                "exit:a",
                "enter:outer",
                "enter:inner_0",
                "exit:inner_0",
                "enter:inner_1",
                "exit:inner_1",
                "exit:outer",
                "enter:bad",
                "exit:bad",
                "caught_exit_boom")),
        getVariable("events"));
  }

  @Test
  public void withStatementBreakAndContinue() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name):
            self.name = name
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            return False

        with CM("outer"):
          for i in range(4):
            with CM("a" + str(i)), CM("b" + str(i)):
              if i == 1:
                continue
              if i == 2:
                break
              events.append("body:" + str(i))
          events.append("after_loop")
        """);
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:outer",
                "enter:a0",
                "enter:b0",
                "body:0",
                "exit:b0",
                "exit:a0",
                "enter:a1",
                "enter:b1",
                "exit:b1",
                "exit:a1",
                "enter:a2",
                "enter:b2",
                "exit:b2",
                "exit:a2",
                "after_loop",
                "exit:outer")),
        getVariable("events"));
  }

  @Test
  public void withStatementMissingProtocolThrows() throws Exception {
    execute(
        """
        enter_called = False

        class MissingExit:
          def __enter__(self):
            global enter_called
            enter_called = True

        caught_int = False
        try:
          with 123:
            pass
        except Exception:
          caught_int = True

        caught_missing_exit = False
        try:
          with MissingExit():
            pass
        except Exception:
          caught_missing_exit = True
        """);
    assertEquals(true, getVariable("caught_int"));
    assertEquals(true, getVariable("caught_missing_exit"));
    assertEquals(false, getVariable("enter_called"));
  }

  @Test
  public void withStatementSequentialAndTryInteraction() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name):
            self.name = name
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            return False

        def run():
          with CM("1"):
            try:
              raise Exception("inner")
            except Exception:
              events.append("caught_inner")
          with CM("2"):
            events.append("body_2")
          try:
            raise Exception("after")
          except Exception:
            events.append("caught_after")

        run()
        """);
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:1",
                "caught_inner",
                "exit:1",
                "enter:2",
                "body_2",
                "exit:2",
                "caught_after")),
        getVariable("events"));
  }

  @Test
  public void withStatementInsideFinallyAndBareExcept() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name, suppress=False):
            self.name = name
            self.suppress = suppress
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            return self.suppress

        def return_with_cm_in_finally():
          try:
            return 42
          finally:
            with CM("fin_ret"):
              events.append("in_fin_ret")
            events.append("after_fin_ret")

        r1 = return_with_cm_in_finally()

        caught_outer = None
        try:
          try:
            raise Exception("outer_boom")
          finally:
            with CM("fin_exc"):
              events.append("in_fin_exc")
            with CM("fin_suppress", suppress=True):
              raise Exception("inner_boom")
            events.append("after_fin_exc")
        except Exception as e:
          caught_outer = e.getMessage()

        try:
          raise Exception("bare_err")
        except:
          with CM("bare"):
            events.append("in_bare")
          events.append("after_bare")
        """);
    assertEquals(42, getVariable("r1"));
    assertEquals("outer_boom", getVariable("caught_outer"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:fin_ret",
                "in_fin_ret",
                "exit:fin_ret",
                "after_fin_ret",
                "enter:fin_exc",
                "in_fin_exc",
                "exit:fin_exc",
                "enter:fin_suppress",
                "exit:fin_suppress",
                "after_fin_exc",
                "enter:bare",
                "in_bare",
                "exit:bare",
                "after_bare")),
        getVariable("events"));
  }

  @Test
  public void withStatementNestedFinallyUnwindingAndExceptions() throws Exception {
    execute(
        """
        events = []

        class CM:
          def __init__(self, name):
            self.name = name
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            return False

        class BadExitCM:
          def __enter__(self):
            pass
          def __exit__(self, exc_type, exc_val, exc_tb):
            raise Exception("bad_exit")

        def caught_bad_exit_in_finally_preserves_return():
          try:
            return 42
          finally:
            try:
              with BadExitCM():
                pass
            except Exception:
              events.append("caught_bad_exit")

        def finally_raise_aborts_pending_return():
          try:
            try:
              return 1
            finally:
              raise Exception("finally_boom")
          except Exception:
            events.append("caught_finally_boom")
          with CM("after_abort"):
            pass
          return 2

        def break_in_except_runs_finally_and_with():
          for i in range(3):
            with CM("loop_" + str(i)):
              try:
                raise Exception("boom")
              except Exception:
                break
              finally:
                events.append("finally_" + str(i))

        def inner_loop_break_in_finally_preserves_outer_break():
          for i in range(3):
            events.append("outer:" + str(i))
            try:
              if i == 0:
                break
            finally:
              for j in range(2):
                with CM("inner_" + str(j)):
                  if j == 0:
                    break

        def override_return_in_finally():
          with CM("top"):
            for i in range(3):
              try:
                return 10
              finally:
                with CM("override"):
                  return 20

        r1 = caught_bad_exit_in_finally_preserves_return()
        r2 = finally_raise_aborts_pending_return()
        break_in_except_runs_finally_and_with()
        inner_loop_break_in_finally_preserves_outer_break()
        r3 = override_return_in_finally()
        """);
    assertEquals(42, getVariable("r1"));
    assertEquals(2, getVariable("r2"));
    assertEquals(20, getVariable("r3"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "caught_bad_exit",
                "caught_finally_boom",
                "enter:after_abort",
                "exit:after_abort",
                "enter:loop_0",
                "finally_0",
                "exit:loop_0",
                "outer:0",
                "enter:inner_0",
                "exit:inner_0",
                "enter:top",
                "enter:override",
                "exit:override",
                "exit:top")),
        getVariable("events"));
  }

  @Test
  public void withStatementStackDepthWithIfExprGeneratorsAndLoops() throws Exception {
    execute(
        """
        events = []

        class SuppressCM:
          def __init__(self, name):
            self.name = name
          def __enter__(self):
            events.append("enter:" + self.name)
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("exit:" + self.name)
            return True

        with (SuppressCM("cond_true") if True else SuppressCM("cond_false")):
          len(1 // 0)

        def gen():
          yield 10
          with SuppressCM("gen"):
            yield 20
            raise Exception("gen_boom")
          yield 30

        g = gen()
        g_vals = [next(g), next(g), next(g)]

        def deep_loops(early):
          for a in [1]:
            for b in [1]:
              for c in [1]:
                if early:
                  return 0
                with SuppressCM("deep"):
                  len(1 // 0)
          return 99

        deep_res = deep_loops(False)

        def return_expr_error_in_for():
          seen = []
          for x in [1, 2]:
            seen.append(x)
            try:
              return 1 // 0
            except Exception:
              pass
          return seen

        for_seen = return_expr_error_in_for()
        """);
    assertEquals(new Script.PyjList(List.of(10, 20, 30)), getVariable("g_vals"));
    assertEquals(99, getVariable("deep_res"));
    assertEquals(new Script.PyjList(List.of(1, 2)), getVariable("for_seen"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "enter:cond_true",
                "exit:cond_true",
                "enter:gen",
                "exit:gen",
                "enter:deep",
                "exit:deep")),
        getVariable("events"));
  }

  @Test
  public void withStatementUnsupportedTargetsAndEdgeCases() throws Exception {
    assertThrows(Script.ParseException.class, () -> execute("with cm() as (a, (b, c)):\n  pass"));
    assertThrows(Script.ParseException.class, () -> execute("with cm() as (a, *b):\n  pass"));
    assertThrows(Script.ParseException.class, () -> execute("with cm() as [a, b]:\n  pass"));

    execute(
        """
        seen_exc_type = None

        class SuppressCM:
          def __enter__(self):
            pass
          def __exit__(self, exc_type, exc_val, exc_tb):
            global seen_exc_type
            seen_exc_type = exc_type
            return True

        with SuppressCM():
          raise None

        is_none_type = (seen_exc_type == type(None))
        """);
    assertEquals(true, getVariable("is_none_type"));

    var singleNullTuple = Script.PyjTuple.of((Object[]) null);
    assertEquals(1, singleNullTuple.__len__());
    assertNull(singleNullTuple.__getitem__(0));

    Object[] backing = new Object[] {"a", "b"};
    var copiedTuple = Script.PyjTuple.of(backing);
    backing[0] = "mutated";
    assertEquals("a", copiedTuple.__getitem__(0));
  }

  public static class RecordingAutoCloseable implements AutoCloseable {
    public final String name;
    private final List<Object> events;
    private final Exception closeException;
    public boolean closed;

    public RecordingAutoCloseable(String name, List<Object> events) {
      this(name, events, null);
    }

    public RecordingAutoCloseable(String name, List<Object> events, Exception closeException) {
      this.name = name;
      this.events = events;
      this.closeException = closeException;
    }

    public String getName() {
      return name;
    }

    @Override
    public void close() throws Exception {
      closed = true;
      events.add("close:" + name);
      if (closeException != null) {
        throw closeException;
      }
    }
  }

  public static AutoCloseable createPrivateAutoCloseable(String name, List<Object> events) {
    return new AutoCloseable() {
      @Override
      public void close() {
        events.add("close:" + name);
      }
    };
  }

  @Test
  public void withStatementAutoCloseableBasicAndJdkTypes() throws Exception {
    execute(
        """
        ArrayList = JavaClass("java.util.ArrayList")
        BufferedReader = JavaClass("java.io.BufferedReader")
        StringReader = JavaClass("java.io.StringReader")
        Recording = JavaClass("org.pyjinn.interpreter.ScriptTest$RecordingAutoCloseable")
        ScriptTest = JavaClass("org.pyjinn.interpreter.ScriptTest")

        events = ArrayList()
        r1 = Recording("a", events)
        r2 = Recording("b", events)

        with r1 as x:
          same_obj = (x == r1)
          events.add("body:" + x.getName())
          closed_inside = x.closed
        closed_after = r1.closed

        with r2:
          events.add("body:b")

        with ScriptTest.createPrivateAutoCloseable("priv", events):
          events.add("body:priv")

        with BufferedReader(StringReader("hello\\nworld")) as reader:
          first_line = reader.readLine()
          second_line = reader.readLine()
        """);
    assertEquals(true, getVariable("same_obj"));
    assertEquals(false, getVariable("closed_inside"));
    assertEquals(true, getVariable("closed_after"));
    assertEquals("hello", getVariable("first_line"));
    assertEquals("world", getVariable("second_line"));
    assertEquals(
        List.of("body:a", "close:a", "body:b", "close:b", "body:priv", "close:priv"),
        getVariable("events"));
  }

  @Test
  public void withStatementAutoCloseableExceptions() throws Exception {
    execute(
        """
        ArrayList = JavaClass("java.util.ArrayList")
        IOException = JavaClass("java.io.IOException")
        IllegalStateException = JavaClass("java.lang.IllegalStateException")
        Recording = JavaClass("org.pyjinn.interpreter.ScriptTest$RecordingAutoCloseable")

        events = ArrayList()

        # Body exception propagates and resource is closed.
        caught_body = None
        r_body = Recording("body_exc", events)
        try:
          with r_body as r:
            events.add("in:" + r.getName())
            raise IllegalStateException("body_boom")
        except IllegalStateException as e:
          caught_body = e.getMessage()

        # Checked exception thrown by close() on normal exit.
        caught_checked = None
        try:
          with Recording("checked_close", events, IOException("io_boom")):
            events.add("in:checked_close")
        except IOException as e:
          caught_checked = e.getMessage()

        # RuntimeException thrown by close() on normal exit.
        caught_runtime = None
        try:
          with Recording("runtime_close", events, IllegalStateException("rt_boom")):
            events.add("in:runtime_close")
        except IllegalStateException as e:
          caught_runtime = e.getMessage()

        # Checked exception thrown by close() during exceptional exit propagates.
        caught_close_over_body = None
        try:
          with Recording("close_over_body", events, IOException("close_wins")):
            raise IllegalStateException("body_loses")
        except IOException as e:
          caught_close_over_body = e.getMessage()
        """);
    assertEquals("body_boom", getVariable("caught_body"));
    assertEquals("io_boom", getVariable("caught_checked"));
    assertEquals("rt_boom", getVariable("caught_runtime"));
    assertEquals("close_wins", getVariable("caught_close_over_body"));
    assertEquals(
        List.of(
            "in:body_exc",
            "close:body_exc",
            "in:checked_close",
            "close:checked_close",
            "in:runtime_close",
            "close:runtime_close",
            "close:close_over_body"),
        getVariable("events"));
  }

  @Test
  public void withStatementAutoCloseableMultipleMixedAndControlFlow() throws Exception {
    execute(
        """
        ArrayList = JavaClass("java.util.ArrayList")
        Object = JavaClass("java.lang.Object")
        Recording = JavaClass("org.pyjinn.interpreter.ScriptTest$RecordingAutoCloseable")

        events = ArrayList()

        class SuppressCM:
          def __init__(self, name):
            self.name = name
          def __enter__(self):
            events.add("enter:" + self.name)
            return self.name
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.add("exit:" + self.name)
            return True

        # Multiple AutoCloseables close in LIFO order.
        with Recording("first", events) as a, Recording("second", events) as b:
          events.add("pair:" + a.getName() + "," + b.getName())

        # Second item is not a context manager; first AutoCloseable must still close.
        caught_non_cm_msg = None
        try:
          with Recording("before_bad", events), Object():
            events.add("unreachable")
        except Exception as e:
          caught_non_cm_msg = e.getMessage()

        # Mixing Python context manager and Java AutoCloseable (both orders).
        with SuppressCM("py_outer") as p, Recording("java_inner", events) as j:
          events.add("mixed1:" + p + "," + j.getName())
          raise Exception("suppressed_by_outer")

        with Recording("java_outer", events) as j, SuppressCM("py_inner") as p:
          events.add("mixed2:" + j.getName() + "," + p)
          raise Exception("suppressed_by_inner")

        # Return, break, continue, and generator yield close AutoCloseable resources.
        def early_return():
          with Recording("ret", events):
            return 42

        ret_val = early_return()

        for i in range(3):
          with Recording("loop_" + str(i), events):
            if i == 0:
              continue
            if i == 1:
              break

        def gen():
          with Recording("gen", events):
            yield 1
            yield 2

        gen_vals = list(gen())
        """);
    assertEquals(
        "'Object' object does not support the context manager protocol or AutoCloseable",
        getVariable("caught_non_cm_msg"));
    assertEquals(42, getVariable("ret_val"));
    assertEquals(new Script.PyjList(List.of(1, 2)), getVariable("gen_vals"));
    assertEquals(
        List.of(
            "pair:first,second",
            "close:second",
            "close:first",
            "close:before_bad",
            "enter:py_outer",
            "mixed1:py_outer,java_inner",
            "close:java_inner",
            "exit:py_outer",
            "enter:py_inner",
            "mixed2:java_outer,py_inner",
            "exit:py_inner",
            "close:java_outer",
            "close:ret",
            "close:loop_0",
            "close:loop_1",
            "close:gen"),
        getVariable("events"));
  }

  @Test
  void forElseBasicAndControlFlow() throws Exception {
    execute(
        """
        # Normal completion without any break statement in body
        no_break_else = False
        for i in range(3):
          pass
        else:
          no_break_else = True

        # Normal completion with untaken break
        untaken_break_else = False
        for i in range(3):
          if i == 10:
            break
        else:
          untaken_break_else = True

        # Break skips else
        broken_else = False
        for i in range(3):
          if i == 1:
            break
        else:
          broken_else = True

        # Continue still runs else on completion
        cont_sum = 0
        cont_else = False
        for i in range(4):
          if i % 2 == 0:
            continue
          cont_sum += i
        else:
          cont_else = True

        # Empty iterable runs else immediately
        empty_else = False
        for i in []:
          empty_else = "body"
        else:
          empty_else = True

        # Generator iterable
        def gen():
          yield 10
          yield 20

        gen_else = False
        gen_sum = 0
        for v in gen():
          gen_sum += v
        else:
          gen_else = True

        gen_break_else = False
        for v in gen():
          break
        else:
          gen_break_else = True

        # Exception in body skips else
        exc_else = False
        caught = False
        try:
          for i in range(3):
            if i == 1:
              raise Exception("boom")
          else:
            exc_else = True
        except Exception:
          caught = True
        """);
    assertEquals(true, getVariable("no_break_else"));
    assertEquals(true, getVariable("untaken_break_else"));
    assertEquals(false, getVariable("broken_else"));
    assertEquals(4, getVariable("cont_sum"));
    assertEquals(true, getVariable("cont_else"));
    assertEquals(true, getVariable("empty_else"));
    assertEquals(30, getVariable("gen_sum"));
    assertEquals(true, getVariable("gen_else"));
    assertEquals(false, getVariable("gen_break_else"));
    assertEquals(false, getVariable("exc_else"));
    assertEquals(true, getVariable("caught"));
  }

  @Test
  void whileElseBasicAndControlFlow() throws Exception {
    execute(
        """
        # Normal completion without any break statement in body
        n = 0
        normal_else = False
        while n < 3:
          n += 1
        else:
          normal_else = True

        # Normal completion with untaken break
        n = 0
        untaken_break_else = False
        while n < 3:
          if n == 10:
            break
          n += 1
        else:
          untaken_break_else = True

        # Break skips else
        n = 0
        broken_else = False
        while n < 5:
          if n == 2:
            break
          n += 1
        else:
          broken_else = True

        # Continue still runs else
        n = 0
        odd_sum = 0
        cont_else = False
        while n < 4:
          n += 1
          if n % 2 == 0:
            continue
          odd_sum += n
        else:
          cont_else = True

        # Initially false condition runs else immediately
        false_else = False
        while False:
          false_else = "body"
        else:
          false_else = True

        # Non-boolean truthiness / mutating condition
        items = [1, 2, 3]
        popped = []
        empty_truthy_else = False
        while items:
          popped.append(items.pop())
        else:
          empty_truthy_else = len(items) == 0

        # Exception in body skips else
        exc_else = False
        caught = False
        try:
          k = 0
          while k < 3:
            if k == 1:
              raise Exception("boom")
            k += 1
          else:
            exc_else = True
        except Exception:
          caught = True
        """);
    assertEquals(true, getVariable("normal_else"));
    assertEquals(true, getVariable("untaken_break_else"));
    assertEquals(false, getVariable("broken_else"));
    assertEquals(4, getVariable("odd_sum"));
    assertEquals(true, getVariable("cont_else"));
    assertEquals(true, getVariable("false_else"));
    assertEquals(new Script.PyjList(List.of(3, 2, 1)), getVariable("popped"));
    assertEquals(true, getVariable("empty_truthy_else"));
    assertEquals(false, getVariable("exc_else"));
    assertEquals(true, getVariable("caught"));
  }

  @Test
  void loopElseNestedFunctionsCleanupAndGenerators() throws Exception {
    execute(
        """
        # Nested loops: break/continue in inner else targets outer loop
        nested_events = []
        for i in range(4):
          for j in range(2):
            if i == 1 and j == 0:
              break
          else:
            nested_events.append("inner_else:" + str(i))
            if i == 0:
              continue
            if i == 2:
              break
          nested_events.append("after_inner:" + str(i))
        else:
          nested_events.append("outer_else")

        # Nested while/else: continue/break in inner else targets outer while
        while_nested_events = []
        a = 0
        while a < 4:
          a += 1
          b = 0
          while b < 2:
            b += 1
            if a == 2:
              break
          else:
            while_nested_events.append("inner_else:" + str(a))
            if a == 1:
              continue
            if a == 3:
              break
          while_nested_events.append("after_inner:" + str(a))
        else:
          while_nested_events.append("outer_else")

        # Nested loops where inner break skips inner else while outer else still runs
        for_outer_else_events = []
        for i in range(2):
          for j in range(2):
            if i == 0 and j == 0:
              break
          else:
            for_outer_else_events.append("inner_else:" + str(i))
        else:
          for_outer_else_events.append("outer_else")

        while_outer_else_events = []
        a = 0
        while a < 2:
          a += 1
          b = 0
          while b < 2:
            b += 1
            if a == 1:
              break
          else:
            while_outer_else_events.append("inner_else:" + str(a))
        else:
          while_outer_else_events.append("outer_else")

        # Return from body skips else (verified via side effect); return from else uses local var
        return_else_log = []
        def find_or_default(items, target):
          for x in items:
            if x == target:
              return x * 10
          else:
            return_else_log.append("for_else")
            fallback = -1
            return fallback

        def while_return(limit):
          i = 0
          while i < limit:
            if i == 5:
              return "found"
            i += 1
          else:
            return_else_log.append("while_else")
            msg = "not_found:" + str(i)
            return msg

        r_found = find_or_default([1, 2, 3], 2)
        r_missing = find_or_default([1, 2, 3], 9)
        w_found = while_return(10)
        w_missing = while_return(3)

        # try/finally and with inside for/else and while/else
        class CM:
          def __init__(self, name, log):
            self.name = name
            self.log = log
          def __enter__(self):
            return self
          def __exit__(self, t, v, tb):
            self.log.append("exit:" + self.name)
            return False

        cleanup_log = []
        for i in range(3):
          try:
            with CM("f" + str(i), cleanup_log):
              if i == 1:
                break
          finally:
            cleanup_log.append("fin:" + str(i))
        else:
          cleanup_log.append("for_else")

        for i in range(2):
          try:
            with CM("c" + str(i), cleanup_log):
              continue
          finally:
            cleanup_log.append("cfin:" + str(i))
        else:
          cleanup_log.append("cont_for_else")

        w = 0
        while w < 3:
          try:
            with CM("wb" + str(w), cleanup_log):
              if w == 1:
                break
          finally:
            cleanup_log.append("wbfin:" + str(w))
          w += 1
        else:
          cleanup_log.append("while_break_else")

        w = 0
        while w < 2:
          cur = w
          w += 1
          try:
            with CM("wc" + str(cur), cleanup_log):
              continue
          finally:
            cleanup_log.append("wcfin:" + str(cur))
        else:
          cleanup_log.append("cont_while_else")

        # Return from else inside a with block (iterator already popped for for/else)
        def return_from_else_in_with():
          with CM("outer_w", cleanup_log):
            for i in range(2):
              pass
            else:
              return "ok:" + str(i)

        def return_from_while_else_in_with():
          with CM("outer_w_while", cleanup_log):
            k = 0
            while k < 2:
              k += 1
            else:
              return "wok:" + str(k)

        ret_in_with = return_from_else_in_with()
        ret_while_in_with = return_from_while_else_in_with()

        # Generator with for/else and while/else
        def loop_else_gen():
          for x in [1, 2]:
            yield x
          else:
            yield "for_done"
          k = 0
          while k < 2:
            yield k + 10
            k += 1
          else:
            yield "while_done"

        gen_out = list(loop_else_gen())
        """);
    assertEquals(
        new Script.PyjList(List.of("inner_else:0", "after_inner:1", "inner_else:2")),
        getVariable("nested_events"));
    assertEquals(
        new Script.PyjList(List.of("inner_else:1", "after_inner:2", "inner_else:3")),
        getVariable("while_nested_events"));
    assertEquals(
        new Script.PyjList(List.of("inner_else:1", "outer_else")),
        getVariable("for_outer_else_events"));
    assertEquals(
        new Script.PyjList(List.of("inner_else:2", "outer_else")),
        getVariable("while_outer_else_events"));
    assertEquals(20, getVariable("r_found"));
    assertEquals(-1, getVariable("r_missing"));
    assertEquals("found", getVariable("w_found"));
    assertEquals("not_found:3", getVariable("w_missing"));
    assertEquals(
        new Script.PyjList(List.of("for_else", "while_else")), getVariable("return_else_log"));
    assertEquals("ok:1", getVariable("ret_in_with"));
    assertEquals("wok:2", getVariable("ret_while_in_with"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "exit:f0",
                "fin:0",
                "exit:f1",
                "fin:1",
                "exit:c0",
                "cfin:0",
                "exit:c1",
                "cfin:1",
                "cont_for_else",
                "exit:wb0",
                "wbfin:0",
                "exit:wb1",
                "wbfin:1",
                "exit:wc0",
                "wcfin:0",
                "exit:wc1",
                "wcfin:1",
                "cont_while_else",
                "exit:outer_w",
                "exit:outer_w_while")),
        getVariable("cleanup_log"));
    assertEquals(
        new Script.PyjList(List.of(1, 2, "for_done", 10, 11, "while_done")),
        getVariable("gen_out"));
  }

  @Test
  void loopElseExceptionsAndFinallyOverrides() throws Exception {
    execute(
        """
        class CM:
          def __init__(self, name, log):
            self.name = name
            self.log = log
          def __enter__(self):
            return self
          def __exit__(self, t, v, tb):
            self.log.append("exit:" + self.name)
            return False

        class SuppressCM:
          def __init__(self, name, log):
            self.name = name
            self.log = log
          def __enter__(self):
            return self
          def __exit__(self, t, v, tb):
            self.log.append("sup:" + self.name)
            return True

        exc_log = []

        # Exception raised inside else (for without break, for with untaken break, and while)
        try:
          with CM("for_else_exc", exc_log):
            for i in range(2):
              pass
            else:
              raise Exception("from_for_else")
        except Exception:
          exc_log.append("caught_for_else")

        try:
          with CM("for_else_exc_ub", exc_log):
            for i in range(2):
              if i == 10:
                break
            else:
              raise Exception("from_for_else_ub")
        except Exception:
          exc_log.append("caught_for_else_ub")

        try:
          with CM("while_else_exc", exc_log):
            k = 0
            while k < 2:
              k += 1
            else:
              raise Exception("from_while_else")
        except Exception:
          exc_log.append("caught_while_else")

        # Exception caught inside loop body still runs else
        for_caught_in_body_else = False
        for i in range(3):
          try:
            if i == 1:
              raise Exception("inner")
          except Exception:
            exc_log.append("for_caught_inner")
        else:
          for_caught_in_body_else = True

        while_caught_in_body_else = False
        k = 0
        while k < 3:
          k += 1
          try:
            if k == 2:
              raise Exception("inner")
          except Exception:
            exc_log.append("while_caught_inner")
        else:
          while_caught_in_body_else = True

        # Exception suppressed by with inside body runs else; wrapping with skips else
        for_inner_sup_else = False
        for i in range(2):
          with SuppressCM("for_in_" + str(i), exc_log):
            if i == 0:
              raise Exception("suppressed")
        else:
          for_inner_sup_else = True

        for_outer_sup_else = False
        with SuppressCM("for_out", exc_log):
          for i in range(2):
            if i == 0:
              raise Exception("escapes_loop")
          else:
            for_outer_sup_else = True

        while_inner_sup_else = False
        k = 0
        while k < 2:
          k += 1
          with SuppressCM("while_in_" + str(k), exc_log):
            if k == 1:
              raise Exception("suppressed")
        else:
          while_inner_sup_else = True

        while_outer_sup_else = False
        with SuppressCM("while_out", exc_log):
          k = 0
          while k < 2:
            k += 1
            if k == 1:
              raise Exception("escapes_loop")
          else:
            while_outer_sup_else = True

        # Exception raised mid-iteration by generator __next__ or while condition skips else
        def failing_gen():
          yield 1
          raise Exception("gen_boom")

        iter_exc_seen = []
        iter_exc_else = False
        with CM("iter_exc_cm", exc_log):
          try:
            for v in failing_gen():
              iter_exc_seen.append(v)
            else:
              iter_exc_else = True
          except Exception:
            exc_log.append("caught_iter_exc")

        cond_calls = 0
        def failing_cond():
          global cond_calls
          cond_calls += 1
          if cond_calls == 2:
            raise Exception("cond_boom")
          return True

        cond_exc_iters = 0
        cond_exc_else = False
        with CM("cond_exc_cm", exc_log):
          try:
            while failing_cond():
              cond_exc_iters += 1
            else:
              cond_exc_else = True
          except Exception:
            exc_log.append("caught_cond_exc")

        # finally overriding break with continue still runs else
        for_fin_cont_else = False
        for i in range(2):
          try:
            break
          finally:
            continue
        else:
          for_fin_cont_else = True

        while_fin_cont_else = False
        k = 0
        while k < 2:
          k += 1
          try:
            break
          finally:
            continue
        else:
          while_fin_cont_else = True

        # finally overriding raise or normal completion with break skips else
        for_fin_break_from_raise_else = False
        for i in range(2):
          try:
            raise Exception("swallowed_by_break")
          finally:
            break
        else:
          for_fin_break_from_raise_else = True

        while_fin_break_from_raise_else = False
        k = 0
        while k < 2:
          k += 1
          try:
            raise Exception("swallowed_by_break")
          finally:
            break
        else:
          while_fin_break_from_raise_else = True

        for_fin_break_normal_else = False
        for i in range(2):
          try:
            pass
          finally:
            break
        else:
          for_fin_break_normal_else = True

        while_fin_break_normal_else = False
        k = 0
        while k < 2:
          k += 1
          try:
            pass
          finally:
            break
        else:
          while_fin_break_normal_else = True

        # Return from loop body through try/finally and with skips else
        def return_from_for_through_cleanup():
          for i in range(2):
            try:
              with CM("ret_for", exc_log):
                return "for_ret"
            finally:
              exc_log.append("ret_for_fin")
          else:
            exc_log.append("ret_for_else_should_not_run")

        def return_from_while_through_cleanup():
          k = 0
          while k < 2:
            try:
              with CM("ret_while", exc_log):
                return "while_ret"
            finally:
              exc_log.append("ret_while_fin")
            k += 1
          else:
            exc_log.append("ret_while_else_should_not_run")

        ret_for_val = return_from_for_through_cleanup()
        ret_while_val = return_from_while_through_cleanup()
        """);
    assertEquals(true, getVariable("for_caught_in_body_else"));
    assertEquals(true, getVariable("while_caught_in_body_else"));
    assertEquals(true, getVariable("for_inner_sup_else"));
    assertEquals(false, getVariable("for_outer_sup_else"));
    assertEquals(true, getVariable("while_inner_sup_else"));
    assertEquals(false, getVariable("while_outer_sup_else"));
    assertEquals(new Script.PyjList(List.of(1)), getVariable("iter_exc_seen"));
    assertEquals(false, getVariable("iter_exc_else"));
    assertEquals(1, getVariable("cond_exc_iters"));
    assertEquals(false, getVariable("cond_exc_else"));
    assertEquals(true, getVariable("for_fin_cont_else"));
    assertEquals(true, getVariable("while_fin_cont_else"));
    assertEquals(false, getVariable("for_fin_break_from_raise_else"));
    assertEquals(false, getVariable("while_fin_break_from_raise_else"));
    assertEquals(false, getVariable("for_fin_break_normal_else"));
    assertEquals(false, getVariable("while_fin_break_normal_else"));
    assertEquals("for_ret", getVariable("ret_for_val"));
    assertEquals("while_ret", getVariable("ret_while_val"));
    assertEquals(
        new Script.PyjList(
            List.of(
                "exit:for_else_exc",
                "caught_for_else",
                "exit:for_else_exc_ub",
                "caught_for_else_ub",
                "exit:while_else_exc",
                "caught_while_else",
                "for_caught_inner",
                "while_caught_inner",
                "sup:for_in_0",
                "sup:for_in_1",
                "sup:for_out",
                "sup:while_in_1",
                "sup:while_in_2",
                "sup:while_out",
                "caught_iter_exc",
                "exit:iter_exc_cm",
                "caught_cond_exc",
                "exit:cond_exc_cm",
                "exit:ret_for",
                "ret_for_fin",
                "exit:ret_while",
                "ret_while_fin")),
        getVariable("exc_log"));
  }

  @Test
  void breakOrContinueInTopLevelLoopElseThrows() {
    assertThrows(
        IllegalStateException.class,
        () ->
            execute(
                """
                for i in range(2):
                  pass
                else:
                  break
                """));
    assertThrows(
        IllegalStateException.class,
        () ->
            execute(
                """
                while False:
                  pass
                else:
                  continue
                """));
  }

  @Test
  public void singleInheritanceAndPolymorphism() throws Exception {
    execute(
        """
        class Animal:
          def __init__(self, name):
            self.name = name

          def sound(self):
            return "..."

          def describe(self):
            return f"{self.name}: {self.sound()}"

        class Dog(Animal):
          def sound(self):
            return "woof"

        class Puppy(Dog):
          def is_young(self):
            return True

        a = Animal("Blob")
        d = Dog("Rex")
        p = Puppy("Pip")

        a_desc = a.describe()
        d_desc = d.describe()
        p_desc = p.describe()
        p_young = p.is_young()
        d_type_is_dog = type(d) is Dog
        p_type_is_puppy = type(p) is Puppy
        """);

    assertEquals("Blob: ...", getVariable("a_desc"));
    assertEquals("Rex: woof", getVariable("d_desc"));
    assertEquals("Pip: woof", getVariable("p_desc"));
    assertEquals(true, getVariable("p_young"));
    assertEquals(true, getVariable("d_type_is_dog"));
    assertEquals(true, getVariable("p_type_is_puppy"));
  }

  @Test
  public void classMetadataAndObjectBase() throws Exception {
    execute(
        """
        class A:
          pass

        class B():
          pass

        class C(object):
          pass

        class D(A):
          pass

        o = object()
        a_name = A.__name__
        a_bases = A.__bases__ == (object,)
        b_bases = B.__bases__ == (object,)
        c_bases = C.__bases__ == (object,)
        d_bases = D.__bases__ == (A,)
        d_base = D.__base__ is A
        d_mro = D.__mro__ == (D, A, object)
        d_mro_list = D.mro() == [D, A, object]
        type_mro_call = type.mro(D) == [D, A, object]
        obj_bases = object.__bases__ == ()
        obj_base_none = object.__base__ is None
        obj_mro = object.__mro__ == (object,)
        type_bases = type.__bases__ == (object,)
        type_mro = type.__mro__ == (type, object)
        type_class = type.__class__ is type
        obj_is_obj = isinstance(o, object)
        """);

    assertEquals("A", getVariable("a_name"));
    assertEquals(true, getVariable("a_bases"));
    assertEquals(true, getVariable("b_bases"));
    assertEquals(true, getVariable("c_bases"));
    assertEquals(true, getVariable("d_bases"));
    assertEquals(true, getVariable("d_base"));
    assertEquals(true, getVariable("d_mro"));
    assertEquals(true, getVariable("d_mro_list"));
    assertEquals(true, getVariable("type_mro_call"));
    assertEquals(true, getVariable("obj_bases"));
    assertEquals(true, getVariable("obj_base_none"));
    assertEquals(true, getVariable("obj_mro"));
    assertEquals(true, getVariable("type_bases"));
    assertEquals(true, getVariable("type_mro"));
    assertEquals(true, getVariable("type_class"));
    assertEquals(true, getVariable("obj_is_obj"));
  }

  @Test
  public void classAttributeInheritanceAndDynamicMutation() throws Exception {
    execute(
        """
        class Item:
          def __init__(self, v):
            self.v = v

        class SubItem(Item):
          def __init__(self, v):
            super().__init__(v * 10)

        class Base:
          x = 1
          y = 2
          count = 10
          item_cls = Item

          def make(self, v):
            return self.item_cls(v)

          def overridable(self):
            return "method"

        class Sub(Base):
          y = None
          item_cls = SubItem
          overridable = 99

        sub = Sub()
        before_sub_x = Sub.x
        before_inst_x = sub.x
        sub_y_is_none = Sub.y is None and sub.y is None
        overridden_by_attr = sub.overridable

        # Dynamic mutation on Base is reflected on Sub and its instances.
        Base.x = 100
        after_base_mut_sub_x = Sub.x
        after_base_mut_inst_x = sub.x

        # Augmented assignment on instance shadows without mutating Base.
        sub.count += 5
        inst_count = sub.count
        base_count_after_inst = Base.count

        # Augmented assignment on subclass shadows without mutating Base.
        Sub.count += 20
        sub_class_count = Sub.count
        base_count_after_sub = Base.count

        # Class attribute holding a callable/class overridden by subclass.
        made_base = Base().make(3)
        made_sub = sub.make(3)
        made_base_val = made_base.v
        made_sub_val = made_sub.v
        made_sub_type = type(made_sub) is SubItem
        """);

    assertEquals(1, getVariable("before_sub_x"));
    assertEquals(1, getVariable("before_inst_x"));
    assertEquals(true, getVariable("sub_y_is_none"));
    assertEquals(99, getVariable("overridden_by_attr"));
    assertEquals(100, getVariable("after_base_mut_sub_x"));
    assertEquals(100, getVariable("after_base_mut_inst_x"));
    assertEquals(15, getVariable("inst_count"));
    assertEquals(10, getVariable("base_count_after_inst"));
    assertEquals(30, getVariable("sub_class_count"));
    assertEquals(10, getVariable("base_count_after_sub"));
    assertEquals(3, getVariable("made_base_val"));
    assertEquals(30, getVariable("made_sub_val"));
    assertEquals(true, getVariable("made_sub_type"));
  }

  @Test
  public void unboundBaseMethodCallsAndJavaInterop() throws Exception {
    execute(
        """
        class Base:
          def __init__(self, x):
            self.x = x

          def compute(self, n):
            return self.x + n

        class Sub(Base):
          def __init__(self, x, y):
            Base.__init__(self, x)
            self.y = y

          def compute(self, n):
            return Base.compute(self, n) * self.y

        s = Sub(4, 3)
        res = s.compute(2)
        fn = Base.compute
        unbound_res = fn(s, 5)

        # Bound inherited method passed to Java stream functional interface.
        class Multiplier:
          def __init__(self, factor):
            self.factor = factor

          def apply(self, x):
            return x * self.factor

        class Tripler(Multiplier):
          def __init__(self):
            super().__init__(3)

        t = Tripler()
        mapped = JavaList([1, 2, 3]).stream().map(t.apply).toList()

        # Subclass constructor passed to Java stream functional interface.
        class Box:
          def __init__(self, v):
            self.v = v

        class TaggedBox(Box):
          tag = "tagged"

        boxes = JavaList([10, 20]).stream().map(TaggedBox).toList()
        box0_is_tagged = isinstance(boxes[0], TaggedBox) and boxes[0].v == 10 and boxes[0].tag == "tagged"
        box1_is_tagged = isinstance(boxes[1], TaggedBox) and boxes[1].v == 20
        """);

    assertEquals(18, getVariable("res"));
    assertEquals(9, getVariable("unbound_res"));
    assertEquals(List.of(3, 6, 9), getVariable("mapped"));
    assertEquals(true, getVariable("box0_is_tagged"));
    assertEquals(true, getVariable("box1_is_tagged"));
  }

  @Test
  public void superZeroArgAndTwoArgMultiLevel() throws Exception {
    execute(
        """
        class Base:
          tag = "base"

          def __init__(self, x):
            super().__init__()
            self.x = x

          def greet(self, prefix, suffix="!"):
            return f"{prefix}:{self.x}{suffix}"

        class Mid(Base):
          tag = "mid"

          def __init__(self, x, y):
            super().__init__(x)
            self.y = y

          def greet(self, prefix, suffix="!"):
            return super().greet(prefix, suffix=suffix) + f"+{self.y}"

          def base_tag(self):
            return super().tag

          def list_comp_super(self):
            return [super().greet(p) for p in ["a", "b"]]

        class Leaf(Mid):
          tag = "leaf"

          def __init__(self, x, y, z):
            super().__init__(x, y)
            self.z = z

          def greet(self, prefix, suffix="!"):
            fn = super().greet
            return fn(prefix, suffix=suffix) + f"+{self.z}"

          def skip_mid(self):
            s = super(Mid, self)
            return (
                s.greet("hi"),
                s.__thisclass__ is Mid,
                s.__self__ is self,
                s.__self_class__ is Leaf,
                isinstance(s, super),
            )

        leaf = Leaf(1, 2, 3)
        full_greet = leaf.greet("hello", suffix="?")
        mid_tag_parent = leaf.base_tag()
        comp_res = leaf.list_comp_super()
        skip_res = leaf.skip_mid()
        """);

    assertEquals("hello:1?+2+3", getVariable("full_greet"));
    assertEquals("base", getVariable("mid_tag_parent"));
    assertEquals(
        List.of("a:1!", "b:1!"), getVariable(Script.PyjList.class, "comp_res").getJavaList());
    assertEquals(Script.PyjTuple.of("hi:1!", true, true, true, true), getVariable("skip_res"));
  }

  @Test
  public void multipleInheritanceDiamondAndC3Mro() throws Exception {
    execute(
        """
        class A:
          def __init__(self, log):
            log.append("A")
            super().__init__()

          def chain(self):
            return ["A"]

        class B(A):
          def __init__(self, log):
            log.append("B")
            super().__init__(log)

          def chain(self):
            return ["B"] + super().chain()

        class C(A):
          def __init__(self, log):
            log.append("C")
            super().__init__(log)

          def chain(self):
            return ["C"] + super().chain()

        class D(B, C):
          def __init__(self, log):
            log.append("D")
            super().__init__(log)

          def chain(self):
            return ["D"] + super().chain()

        log = []
        d = D(log)
        mro_ok = D.__mro__ == (D, B, C, A, object)
        bases_ok = D.__bases__ == (B, C)
        chain_res = d.chain()

        # Classic complex C3 hierarchy:
        # O -> {F, E, D2}, C2(D2, F), B2(D2, E), Z(B2, C2)
        class O: pass
        class F(O): pass
        class E(O): pass
        class D2(O): pass
        class C2(D2, F): pass
        class B2(D2, E): pass
        class Z(B2, C2): pass
        complex_mro_ok = Z.__mro__ == (Z, B2, C2, D2, E, F, O, object)
        """);

    assertEquals(
        List.of("D", "B", "C", "A"), getVariable(Script.PyjList.class, "log").getJavaList());
    assertEquals(true, getVariable("mro_ok"));
    assertEquals(true, getVariable("bases_ok"));
    assertEquals(
        List.of("D", "B", "C", "A"), getVariable(Script.PyjList.class, "chain_res").getJavaList());
    assertEquals(true, getVariable("complex_mro_ok"));
  }

  @Test
  public void dynamicBasesStarredBasesAndLocalSubclasses() throws Exception {
    execute(
        """
        order = []

        class Base1:
          def f1(self):
            return 1

        class Base2:
          def f2(self):
            return 2

        def pick_base():
          order.append("base")
          return Base1

        def pick_field():
          order.append("field")
          return 42

        class DynamicSub(pick_base()):
          val = pick_field()

        bases_tuple = (Base1, Base2)
        class StarredSub(*bases_tuple):
          pass

        s = StarredSub()
        starred_ok = s.f1() == 1 and s.f2() == 2 and StarredSub.__bases__ == (Base1, Base2)

        def make_sub(base_cls, delta):
          class LocalSub(base_cls):
            def f1(self):
              return super().f1() + delta
          return LocalSub

        L1 = make_sub(Base1, 10)
        L2 = make_sub(Base1, 20)
        l1_val = L1().f1()
        l2_val = L2().f1()
        l1_val_again = L1().f1()
        """);

    assertEquals(
        List.of("base", "field"), getVariable(Script.PyjList.class, "order").getJavaList());
    assertEquals(true, getVariable("starred_ok"));
    assertEquals(11, getVariable("l1_val"));
    assertEquals(21, getVariable("l2_val"));
    assertEquals(11, getVariable("l1_val_again"));
  }

  @Test
  public void classmethodAndStaticmethodInheritance() throws Exception {
    execute(
        """
        class Base:
          kind = "base"

          @classmethod
          def describe(cls):
            return cls.kind

          @staticmethod
          def helper(x):
            return x + 1

          def normal(self):
            return "base_normal"

        class Sub(Base):
          kind = "sub"

          @classmethod
          def describe(cls):
            return "Sub:" + super().describe()

          @staticmethod
          def helper(x):
            return super(Sub, Sub).helper(x) * 2

        class GrandSub(Sub):
          kind = "grand"

          @classmethod
          def normal(cls):
            return "grand_cm:" + cls.kind

        class StaticOverride(Base):
          @staticmethod
          def normal():
            return "static_normal"

        base_cm = Base.describe()
        sub_cm = Sub.describe()
        sub_inst_cm = Sub().describe()
        grand_cm = GrandSub.describe()
        grand_inst_cm = GrandSub().describe()

        bound_cm = GrandSub().describe
        bound_cm_res = bound_cm()
        cls_bound_cm = GrandSub.describe
        cls_bound_cm_res = cls_bound_cm()

        base_sm = Base.helper(3)
        sub_sm = Sub.helper(3)
        sub_inst_sm = Sub().helper(3)
        grand_sm = GrandSub.helper(3)
        fn_sm = Sub.helper
        fn_sm_res = fn_sm(4)

        override_with_cm = GrandSub().normal()
        override_with_cm_cls = GrandSub.normal()
        override_with_sm = StaticOverride().normal()
        override_with_sm_cls = StaticOverride.normal()
        """);

    assertEquals("base", getVariable("base_cm"));
    assertEquals("Sub:sub", getVariable("sub_cm"));
    assertEquals("Sub:sub", getVariable("sub_inst_cm"));
    assertEquals("Sub:grand", getVariable("grand_cm"));
    assertEquals("Sub:grand", getVariable("grand_inst_cm"));
    assertEquals("Sub:grand", getVariable("bound_cm_res"));
    assertEquals("Sub:grand", getVariable("cls_bound_cm_res"));
    assertEquals(4, getVariable("base_sm"));
    assertEquals(8, getVariable("sub_sm"));
    assertEquals(8, getVariable("sub_inst_sm"));
    assertEquals(8, getVariable("grand_sm"));
    assertEquals(10, getVariable("fn_sm_res"));
    assertEquals("grand_cm:grand", getVariable("override_with_cm"));
    assertEquals("grand_cm:grand", getVariable("override_with_cm_cls"));
    assertEquals("static_normal", getVariable("override_with_sm"));
    assertEquals("static_normal", getVariable("override_with_sm_cls"));
  }

  @Test
  public void isinstanceAndIssubclassWithInheritance() throws Exception {
    execute(
        """
        class A: pass
        class B(A): pass
        class C(A): pass
        class D(B, C): pass
        class Unrelated: pass

        d = D()
        inst_checks = [
            isinstance(d, D),
            isinstance(d, B),
            isinstance(d, C),
            isinstance(d, A),
            isinstance(d, object),
            isinstance(d, Unrelated),
            isinstance(d, (Unrelated, (C,))),
            isinstance(D, type),
            isinstance(D, object),
            isinstance(None, object),
            isinstance(42, object),
            isinstance([1, 2], object),
            isinstance(type, type),
            isinstance(type, object),
        ]

        ArrayList = JavaClass("java.util.ArrayList")
        JavaListIface = JavaClass("java.util.List")
        sub_checks = [
            issubclass(D, D),
            issubclass(D, B),
            issubclass(D, C),
            issubclass(D, A),
            issubclass(D, object),
            issubclass(D, Unrelated),
            issubclass(A, D),
            issubclass(D, (Unrelated, (A,))),
            issubclass(object, object),
            issubclass(type, object),
            issubclass(object, type),
            issubclass(list, object),
            issubclass(dict, object),
            issubclass(int, object),
            issubclass(ArrayList, JavaListIface),
            issubclass(JavaListIface, ArrayList),
        ]
        """);

    assertEquals(
        List.of(
            true, true, true, true, true, false, true, true, true, true, true, true, true, true),
        getVariable(Script.PyjList.class, "inst_checks").getJavaList());
    assertEquals(
        List.of(
            true, true, true, true, true, false, false, true, true, true, false, true, true, true,
            true, false),
        getVariable(Script.PyjList.class, "sub_checks").getJavaList());
  }

  @Test
  public void exceptionInheritanceInTryExcept() throws Exception {
    execute(
        """
        class AppError:
          def __init__(self, msg):
            self.msg = msg

        class IoError(AppError):
          pass

        class TimeoutError(IoError):
          pass

        class OtherError:
          pass

        caught_base = None
        try:
          raise TimeoutError("timed out")
        except AppError as e:
          caught_base = e.msg

        caught_specific = None
        try:
          raise TimeoutError("specific")
        except TimeoutError as e:
          caught_specific = "timeout:" + e.msg
        except AppError as e:
          caught_specific = "app:" + e.msg

        caught_tuple = None
        try:
          raise IoError("disk")
        except (OtherError, AppError) as e:
          caught_tuple = e.msg
        """);

    assertEquals("timed out", getVariable("caught_base"));
    assertEquals("timeout:specific", getVariable("caught_specific"));
    assertEquals("disk", getVariable("caught_tuple"));
  }

  @Test
  public void specialMethodsAndContextManagerInheritance() throws Exception {
    execute(
        """
        class Box:
          def __init__(self, items):
            self.items = items

          def __len__(self):
            return len(self.items)

          def __getitem__(self, i):
            return self.items[i]

          def __setitem__(self, i, v):
            self.items[i] = v

          def __contains__(self, x):
            return x in self.items

          def __add__(self, other):
            return Box(self.items + other.items)

          def __call__(self, i):
            return self.items[i]

        class NamedBox(Box):
          def __init__(self, name, items):
            super().__init__(items)
            self.name = name

        nb = NamedBox("nums", [10, 20, 30])
        nb[1] = 25
        length = len(nb)
        item1 = nb[1]
        has_25 = 25 in nb
        called = nb(2)
        added = nb + NamedBox("more", [40])
        added_len = len(added)

        events = []
        class BaseCM:
          def __enter__(self):
            events.append("enter")
            return self

          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("base_exit")
            return False

        class SubCM(BaseCM):
          def __exit__(self, exc_type, exc_val, exc_tb):
            events.append("sub_exit")
            return super().__exit__(exc_type, exc_val, exc_tb)

        with SubCM() as cm:
          events.append("body")
          cm_is_sub = isinstance(cm, SubCM)
        """);

    assertEquals(3, getVariable("length"));
    assertEquals(25, getVariable("item1"));
    assertEquals(true, getVariable("has_25"));
    assertEquals(30, getVariable("called"));
    assertEquals(4, getVariable("added_len"));
    assertEquals(
        List.of("enter", "body", "sub_exit", "base_exit"),
        getVariable(Script.PyjList.class, "events").getJavaList());
    assertEquals(true, getVariable("cm_is_sub"));
  }

  @Test
  public void generatorAndAsyncMethodInheritance() throws Exception {
    execute(
        """
        class Base:
          def gen(self):
            yield 1
            yield 2

          async def compute(self, x):
            return x + 1

        class Sub(Base):
          def gen(self):
            for v in super().gen():
              yield v * 10
            yield 30

          async def compute(self, x):
            base_val = await super().compute(x)
            return base_val * 2

        gen_out = list(Sub().gen())

        coro = Sub().compute(5)
        async_out = None
        try:
          coro.send(None)
        except StopIteration as stop:
          async_out = stop.value
        """);

    assertEquals(List.of(10, 20, 30), getVariable(Script.PyjList.class, "gen_out").getJavaList());
    assertEquals(12, getVariable("async_out"));
  }

  @Test
  public void dataclassInheritance() throws Exception {
    execute(
        """
        @dataclass
        class Point2D:
          x: int
          y: int = 0

          def norm_sq(self):
            return self.x * self.x + self.y * self.y

        @dataclass
        class Point3D(Point2D):
          z: int = 5

          def norm_sq(self):
            return super().norm_sq() + self.z * self.z

        @dataclass
        class Point2DOverride(Point2D):
          y: int = 10

        class PlainSub(Point2D):
          def sum_coords(self):
            return self.x + self.y

        class CustomInitSub(Point2D):
          def __init__(self, x, y, label):
            super().__init__(x, y)
            self.label = label

        class PlainBase:
          prefix = "item"
          def tag(self):
            return self.prefix + ":" + self.name

        @dataclass
        class DataFromPlain(PlainBase):
          name: str

        p3 = Point3D(3, 4)
        p3_str = str(p3)
        p3_norm = p3.norm_sq()
        p3_kw = Point3D(x=1, z=2)
        p3_kw_str = str(p3_kw)

        po = Point2DOverride(7)
        po_str = str(po)

        ps = PlainSub(3, 4)
        ps_sum = ps.sum_coords()
        ps_type = type(ps) is PlainSub
        ps_str = str(ps)

        ci = CustomInitSub(2, 3, "hi")
        ci_res = (ci.x, ci.y, ci.label, isinstance(ci, Point2D))

        dfp = DataFromPlain("alpha")
        dfp_tag = dfp.tag()

        @dataclass(frozen=True)
        class FrozenBase:
          a: int

        @dataclass(frozen=True)
        class FrozenSub(FrozenBase):
          b: str = "x"

        f1 = FrozenSub(1, "y")
        f2 = FrozenSub(1, "y")
        f_eq = f1 == f2
        f_str = str(f1)
        """);

    assertEquals("Point3D(x=3, y=4, z=5)", getVariable("p3_str"));
    assertEquals(50, getVariable("p3_norm"));
    assertEquals("Point3D(x=1, y=0, z=2)", getVariable("p3_kw_str"));
    assertEquals("Point2DOverride(x=7, y=10)", getVariable("po_str"));
    assertEquals(7, getVariable("ps_sum"));
    assertEquals(true, getVariable("ps_type"));
    assertEquals("PlainSub(x=3, y=4)", getVariable("ps_str"));
    assertEquals(Script.PyjTuple.of(2, 3, "hi", true), getVariable("ci_res"));
    assertEquals("item:alpha", getVariable("dfp_tag"));
    assertEquals(true, getVariable("f_eq"));
    assertEquals("FrozenSub(a=1, b=y)", getVariable("f_str"));

    // Mutating frozen dataclass subclass raises FrozenInstanceError.
    assertThrows(
        Script.FrozenInstanceError.class,
        () ->
            execute(
                """
                @dataclass(frozen=True)
                class FrozenBase:
                  a: int

                @dataclass(frozen=True)
                class FrozenSub(FrozenBase):
                  b: int = 2

                fs = FrozenSub(1)
                fs.b = 3
                """));

    // Non-default field following inherited default field raises IllegalArgumentException.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                @dataclass
                class Base:
                  x: int = 1

                @dataclass
                class BadSub(Base):
                  y: int
                """));

    // Frozen/non-frozen dataclass inheritance mismatch raises IllegalArgumentException.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                @dataclass(frozen=True)
                class FrozenBase:
                  x: int

                @dataclass
                class MutableSub(FrozenBase):
                  y: int
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                @dataclass
                class MutableBase:
                  x: int

                @dataclass(frozen=True)
                class FrozenSub(MutableBase):
                  y: int
                """));
  }

  @Test
  public void inheritanceErrorCases() {
    // Non-class base.
    assertThrows(IllegalArgumentException.class, () -> execute("class Bad(123): pass"));
    assertThrows(IllegalArgumentException.class, () -> execute("class Bad(None): pass"));

    // Non-subclassable builtin or Java base.
    assertThrows(IllegalArgumentException.class, () -> execute("class Bad(list): pass"));
    assertThrows(IllegalArgumentException.class, () -> execute("class Bad(int): pass"));
    assertThrows(IllegalArgumentException.class, () -> execute("class Bad(type(None)): pass"));
    assertThrows(
        IllegalArgumentException.class,
        () -> execute("class Bad(JavaClass('java.lang.String')): pass"));

    // Duplicate base class.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A: pass
                class Bad(A, A): pass
                """));

    // Inconsistent MRO.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A: pass
                class B: pass
                class X(A, B): pass
                class Y(B, A): pass
                class Z(X, Y): pass
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A: pass
                class Bad(object, A): pass
                """));

    // Unsupported class keyword arguments.
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                class A: pass
                class Bad(A, metaclass=type): pass
                """));

    // Invalid super() calls.
    assertThrows(IllegalArgumentException.class, () -> execute("super()"));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                def f():
                  return super()
                f()
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A:
                  @staticmethod
                  def f():
                    return super()
                A.f()
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A: pass
                class B: pass
                super(A, B())
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class A: pass
                class B(A):
                  def bad(self):
                    super().x = 1
                B().bad()
                """));

    // Invalid issubclass() arguments.
    assertThrows(IllegalArgumentException.class, () -> execute("issubclass(123, object)"));
    assertThrows(IllegalArgumentException.class, () -> execute("issubclass(object, 123)"));

    // Inherited __init__ returning non-None raises error.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            execute(
                """
                class BadBase:
                  def __init__(self):
                    return 42
                class Sub(BadBase):
                  pass
                Sub()
                """));
  }

  @Test
  public void matchLiteralsSingletonsAndWildcard() throws Exception {
    execute(
        """
        def classify(v):
          match v:
            case None:
              return "none"
            case True:
              return "true"
            case False:
              return "false"
            case 0:
              return "zero"
            case -1:
              return "neg-one"
            case -2.5:
              return "neg-float"
            case "hello" " world":
              return "greeting"
            case _:
              return "other"

        r_none = classify(None)
        r_true = classify(True)
        r_false = classify(False)
        r_zero = classify(0)
        r_one = classify(1)
        r_neg = classify(-1)
        r_float = classify(-2.5)
        r_str = classify("hello world")
        r_other = classify("xyz")
        """);
    assertVariableValue("none", "r_none");
    assertVariableValue("true", "r_true");
    assertVariableValue("false", "r_false");
    assertVariableValue("zero", "r_zero");
    assertVariableValue("other", "r_one");
    assertVariableValue("neg-one", "r_neg");
    assertVariableValue("neg-float", "r_float");
    assertVariableValue("greeting", "r_str");
    assertVariableValue("other", "r_other");

    // No matching case falls through cleanly.
    execute(
        """
        x = "unchanged"
        match 99:
          case 1:
            x = "one"
          case 2:
            x = "two"
        """);
    assertVariableValue("unchanged", "x");
  }

  @Test
  public void matchDottedValuesAndCustomEq() throws Exception {
    execute(
        """
        class NestedStatus:
          RETRY = 503

        class Status:
          OK = 200
          NOT_FOUND = 404
          Nested = NestedStatus

        def handle(code):
          match code:
            case Status.OK:
              return "ok"
            case Status.NOT_FOUND:
              return "missing"
            case Status.Nested.RETRY:
              return "retry"
            case _:
              return "unknown"

        a = handle(200)
        b = handle(404)
        c = handle(503)
        d = handle(999)
        """);
    assertVariableValue("ok", "a");
    assertVariableValue("missing", "b");
    assertVariableValue("retry", "c");
    assertVariableValue("unknown", "d");

    // Custom __eq__ on subject.
    execute(
        """
        class Box:
          def __init__(self, v):
            self.v = v
          def __eq__(self, other):
            return self.v == other

        match Box(42):
          case 10:
            res = "ten"
          case 42:
            res = "forty-two"
          case _:
            res = "other"
        """);
    assertVariableValue("forty-two", "res");
  }

  @Test
  public void matchOrAsCaptureAndGuards() throws Exception {
    execute(
        """
        def describe(x):
          match x:
            case 200 | 201 as code:
              return f"ok:{code}"
            case (400 as err) | (404 as err):
              return f"client:{err}"
            case n if n >= 500:
              return f"server:{n}"
            case (v) if v < 0:
              return f"neg:{v}"
            case _:
              return "other"

        r1 = describe(200)
        r2 = describe(201)
        r3 = describe(404)
        r4 = describe(503)
        r5 = describe(-7)
        r6 = describe(302)
        """);
    assertVariableValue("ok:200", "r1");
    assertVariableValue("ok:201", "r2");
    assertVariableValue("client:404", "r3");
    assertVariableValue("server:503", "r4");
    assertVariableValue("neg:-7", "r5");
    assertVariableValue("other", "r6");

    // Subject evaluated only once, OR short-circuits, failed pattern does not bind,
    // failed guard preserves binding.
    execute(
        """
        eval_count = 0
        def get_subject():
          global eval_count
          eval_count += 1
          return 1

        unbound_check = "original"
        match get_subject():
          case 99 as unbound_check:
            res = "bad"
          case 1 | NonExistent.ATTR:
            res = "short-circuited"

        guard_var = "before"
        match 5:
          case guard_var if guard_var > 10:
            guard_res = "big"
          case _:
            guard_res = f"small:{guard_var}"
        """);
    assertVariableValue(1, "eval_count");
    assertVariableValue("original", "unbound_check");
    assertVariableValue("short-circuited", "res");
    assertVariableValue(5, "guard_var");
    assertVariableValue("small:5", "guard_res");

    // Chained `as` patterns (`x as y`, `_ as y`, `(1 as a) as b`).
    execute(
        """
        match 1:
          case (1 as a) as b:
            r1 = a + b
        match 7:
          case _ as c:
            r2 = c
        match 9:
          case d as e:
            r3 = d * 10 + e
        """);
    assertVariableValue(2, "r1");
    assertVariableValue(7, "r2");
    assertVariableValue(99, "r3");
  }

  @Test
  public void matchControlFlowScopingAndSoftKeywords() throws Exception {
    // break / continue in loop, nested match, try/finally, global/nonlocal, generator yield.
    execute(
        """
        results = []
        for i in range(6):
          match i:
            case 0:
              continue
            case 4:
              break
            case n:
              match n % 2:
                case 0:
                  results.append(f"even:{n}")
                case _:
                  results.append(f"odd:{n}")

        def fail_guard():
          raise Exception("guard boom")

        caught = False
        cleaned = False
        try:
          match 1:
            case 1 if fail_guard():
              pass
        except Exception:
          caught = True
        finally:
          cleaned = True

        g_bound = 0
        def outer():
          nl_bound = 0
          def inner(v):
            global g_bound
            nonlocal nl_bound
            match v:
              case 1 as g_bound:
                pass
              case 2 as nl_bound:
                pass
          inner(1)
          inner(2)
          return nl_bound

        nl_result = outer()

        def gen(items):
          for item in items:
            match item:
              case "skip":
                continue
              case val:
                yield val * 2

        gen_out = list(gen([1, "skip", 3]))

        # Soft keywords still work as ordinary identifiers.
        def match_fn(match, case):
          return match + case
        soft_val = match_fn(10, 20)
        match = 3
        case = 4
        soft_sum = match + case
        """);
    assertVariableValue(new Script.PyjList(List.of("odd:1", "even:2", "odd:3")), "results");
    assertVariableValue(true, "caught");
    assertVariableValue(true, "cleaned");
    assertVariableValue(1, "g_bound");
    assertVariableValue(2, "nl_result");
    assertVariableValue(new Script.PyjList(List.of(2, 6)), "gen_out");
    assertVariableValue(30, "soft_val");
    assertVariableValue(7, "soft_sum");
  }

  @Test
  public void matchValidationErrors() {
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case 1 | x:
                    pass
                """));
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case (1 as x) | (2 as y):
                    pass
                """));
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case _ | 1:
                    pass
                """));
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case x | 1:
                    pass
                """));
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case (1 | _) | 2:
                    pass
                """));
    assertThrows(
        Script.ParseException.class,
        () ->
            execute(
                """
                match 1:
                  case (1 as x) as x:
                    pass
                """));
  }

  @Test
  public void stringIndexing() throws Exception {
    execute(
        """
        s = "foobar"
        a = "foo"[0]
        b = "foo"[2]
        c = "foo"[-1]
        d = "foo"[-3]
        e = s[3]
        f = s[-2]
        """);

    assertEquals("f", getVariable("a"));
    assertEquals("o", getVariable("b"));
    assertEquals("o", getVariable("c"));
    assertEquals("f", getVariable("d"));
    assertEquals("b", getVariable("e"));
    assertEquals("a", getVariable("f"));
  }

  @Test
  public void dictMethods() throws Exception {
    execute(
        """
        d = {"a": 1, "b": 2}
        keys = set(d.keys())
        values = set(d.values())

        existing = d.setdefault("a", 99)
        added_default = d.setdefault("c", 3)
        added_none = d.setdefault("d")
        final_a = d["a"]
        final_c = d["c"]
        has_d = "d" in d
        final_d = d["d"]
        """);

    assertEquals(new Script.PyjSet(Set.of("a", "b")), getVariable("keys"));
    assertEquals(new Script.PyjSet(Set.of(1, 2)), getVariable("values"));
    assertEquals(1, getVariable("existing"));
    assertEquals(3, getVariable("added_default"));
    assertNull(env.get("added_none"));
    assertEquals(1, getVariable("final_a"));
    assertEquals(3, getVariable("final_c"));
    assertEquals(true, getVariable("has_d"));
    assertNull(env.get("final_d"));
  }

  @Test
  public void stringIterability() throws Exception {
    execute(
        """
        chars = []
        for ch in "abc":
          chars.append(ch)
        as_list = list("abc")
        as_tuple = tuple("abc")
        as_enum = list(enumerate("ab"))
        as_enum_start = list(enumerate("ab", 10))
        """);

    assertEquals(List.of("a", "b", "c"), getVariable(Script.PyjList.class, "chars").getJavaList());
    assertEquals(List.of("a", "b", "c"), getVariable(Script.PyjList.class, "as_list").getJavaList());
    assertEquals(Script.PyjTuple.of("a", "b", "c"), getVariable("as_tuple"));
    assertEquals(
        List.of(Script.PyjTuple.of(0, "a"), Script.PyjTuple.of(1, "b")),
        getVariable(Script.PyjList.class, "as_enum").getJavaList());
    assertEquals(
        List.of(Script.PyjTuple.of(10, "a"), Script.PyjTuple.of(11, "b")),
        getVariable(Script.PyjList.class, "as_enum_start").getJavaList());
  }

  @Test
  public void builtinMathCharAndEnumerate() throws Exception {
    execute(
        """
        abs_neg = abs(-5)
        abs_pos = abs(5)
        abs_zero = abs(0)
        abs_float = abs(-3.5)

        round_down = round(3.2)
        round_up = round(3.7)
        round_neg = round(-2.3)

        min_int = min(3, 1, 2)
        min_mixed = min(1.5, 2, -0.5)
        max_int = max(3, 1, 2)
        max_mixed = max(1.5, 2, -0.5)

        ord_a = ord("A")
        ord_z = ord("z")
        chr_a = chr(65)
        chr_z = chr(122)
        chr_emoji = chr(0x1F600)

        enum_default = list(enumerate(["x", "y", "z"]))
        enum_start = list(enumerate(("x", "y"), 5))
        """);

    assertEquals(5, getVariable("abs_neg"));
    assertEquals(5, getVariable("abs_pos"));
    assertEquals(0, getVariable("abs_zero"));
    assertEquals(3.5, getVariable("abs_float"));

    assertEquals(3, getVariable("round_down"));
    assertEquals(4, getVariable("round_up"));
    assertEquals(-2, getVariable("round_neg"));

    assertEquals(1, getVariable("min_int"));
    assertEquals(-0.5, getVariable("min_mixed"));
    assertEquals(3, getVariable("max_int"));
    assertEquals(2, getVariable("max_mixed"));

    assertEquals(65, getVariable("ord_a"));
    assertEquals(122, getVariable("ord_z"));
    assertEquals("A", getVariable("chr_a"));
    assertEquals("z", getVariable("chr_z"));
    assertEquals("\uD83D\uDE00", getVariable("chr_emoji"));

    assertEquals(
        List.of(
            Script.PyjTuple.of(0, "x"), Script.PyjTuple.of(1, "y"), Script.PyjTuple.of(2, "z")),
        getVariable(Script.PyjList.class, "enum_default").getJavaList());
    assertEquals(
        List.of(Script.PyjTuple.of(5, "x"), Script.PyjTuple.of(6, "y")),
        getVariable(Script.PyjList.class, "enum_start").getJavaList());
  }

  @Test
  public void customGetitemWithSlice() throws Exception {
    execute(
        """
        class SliceRecorder:
          def __getitem__(self, key):
            return (key.start, key.stop, key.step)

        r = SliceRecorder()
        s1 = r[1:5:2]
        s2 = r[:3]
        s3 = r[2:]
        s4 = r[::2]
        s5 = r[:]
        """);

    assertEquals(Script.PyjTuple.of(1, 5, 2), getVariable("s1"));
    assertEquals(Script.PyjTuple.of(null, 3, null), getVariable("s2"));
    assertEquals(Script.PyjTuple.of(2, null, null), getVariable("s3"));
    assertEquals(Script.PyjTuple.of(null, null, 2), getVariable("s4"));
    assertEquals(Script.PyjTuple.of(null, null, null), getVariable("s5"));
  }

  @Test
  public void sliceNotationForJavaListStringAndArray() throws Exception {
    execute(
        """
        Integer = JavaClass("java.lang.Integer")

        s = "abcdef"
        s_mid = s[1:4]
        s_prefix = s[:3]
        s_suffix = s[3:]
        s_neg = s[-3:-1]
        s_full = s[:]

        jl = JavaList([10, 20, 30, 40, 50])
        jl_mid = jl[1:4]
        jl_prefix = jl[:2]
        jl_suffix = jl[3:]
        jl_neg = jl[-2:]

        obj_arr = JavaArray(("a", "b", "c", "d"))
        obj_mid = obj_arr[1:3]
        obj_prefix = obj_arr[:2]
        obj_neg = obj_arr[-2:]

        int_arr = JavaArray((10, 20, 30, 40), Integer.TYPE)
        int_mid = int_arr[1:3]
        int_prefix = int_arr[:-1]

        t = (10, 20, 30, 40)
        t_mid = t[1:-1]
        """);

    assertEquals("bcd", getVariable("s_mid"));
    assertEquals("abc", getVariable("s_prefix"));
    assertEquals("def", getVariable("s_suffix"));
    assertEquals("de", getVariable("s_neg"));
    assertEquals("abcdef", getVariable("s_full"));

    assertEquals(List.of(20, 30, 40), getVariable(List.class, "jl_mid"));
    assertEquals(List.of(10, 20), getVariable(List.class, "jl_prefix"));
    assertEquals(List.of(40, 50), getVariable(List.class, "jl_suffix"));
    assertEquals(List.of(40, 50), getVariable(List.class, "jl_neg"));

    assertArrayEquals(new Object[] {"b", "c"}, getVariable(Object[].class, "obj_mid"));
    assertArrayEquals(new Object[] {"a", "b"}, getVariable(Object[].class, "obj_prefix"));
    assertArrayEquals(new Object[] {"c", "d"}, getVariable(Object[].class, "obj_neg"));

    assertArrayEquals(new int[] {20, 30}, getVariable(int[].class, "int_mid"));
    assertArrayEquals(new int[] {10, 20, 30}, getVariable(int[].class, "int_prefix"));

    assertEquals(Script.PyjTuple.of(20, 30), getVariable("t_mid"));
  }

  @Test
  public void tupleAndListConstructors() throws Exception {
    execute(
        """
        Integer = JavaClass("java.lang.Integer")
        obj_arr = JavaArray(("a", "b"))
        int_arr = JavaArray((1, 2, 3), Integer.TYPE)
        java_list = JavaList([4, 5])

        t_empty = tuple()
        t_str = tuple("abc")
        t_obj_arr = tuple(obj_arr)
        t_int_arr = tuple(int_arr)
        t_iterable = tuple(java_list)

        l_empty = list()
        l_str = list("abc")
        l_obj_arr = list(obj_arr)
        l_int_arr = list(int_arr)
        l_iterable = list(java_list)
        """);

    assertEquals(Script.PyjTuple.of(), getVariable("t_empty"));
    assertEquals(Script.PyjTuple.of("a", "b", "c"), getVariable("t_str"));
    assertEquals(Script.PyjTuple.of("a", "b"), getVariable("t_obj_arr"));
    assertEquals(Script.PyjTuple.of(1, 2, 3), getVariable("t_int_arr"));
    assertEquals(Script.PyjTuple.of(4, 5), getVariable("t_iterable"));

    assertEquals(List.of(), getVariable(Script.PyjList.class, "l_empty").getJavaList());
    assertEquals(List.of("a", "b", "c"), getVariable(Script.PyjList.class, "l_str").getJavaList());
    assertEquals(List.of("a", "b"), getVariable(Script.PyjList.class, "l_obj_arr").getJavaList());
    assertEquals(List.of(1, 2, 3), getVariable(Script.PyjList.class, "l_int_arr").getJavaList());
    assertEquals(List.of(4, 5), getVariable(Script.PyjList.class, "l_iterable").getJavaList());
  }

  @Test
  public void tupleAssignmentFromJavaArray() throws Exception {
    execute(
        """
        Integer = JavaClass("java.lang.Integer")
        a, b, c = JavaArray(("x", "y", "z"))
        i, j = JavaArray((10, 20), Integer.TYPE)
        first, second = "hello world".split()
        """);

    assertEquals("x", getVariable("a"));
    assertEquals("y", getVariable("b"));
    assertEquals("z", getVariable("c"));
    assertEquals(10, getVariable("i"));
    assertEquals(20, getVariable("j"));
    assertEquals("hello", getVariable("first"));
    assertEquals("world", getVariable("second"));
  }

  @Test
  public void tupleImmutability() throws Exception {
    var exception =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                execute(
                    """
                    t = (1, 2, 3)
                    t[0] = 99
                    """));
    assertEquals("'tuple' object does not support item assignment", exception.getMessage());

    // Mutating via explicit JavaArray() access is allowed.
    execute(
        """
        t = (1, 2, 3)
        arr = JavaArray(t)
        arr[0] = 99
        """);
    assertEquals(Script.PyjTuple.of(99, 2, 3), getVariable("t"));
  }

  @Test
  public void scriptFunctionPassedToJavaPredicate() throws Exception {
    execute(
        """
        def is_even(x):
          return x % 2 == 0

        evens = JavaList([1, 2, 3, 4, 5, 6]).stream().filter(is_even).toList()
        """);

    assertEquals(List.of(2, 4, 6), getVariable(List.class, "evens"));
  }

  public interface PublicGreeter {
    String greet(String name);
  }

  private static class PrivateGreeterImpl implements PublicGreeter {
    @Override
    public String greet(String name) {
      return "hello " + name;
    }
  }

  public static class PublicBaseAdder {
    public int add(int a, int b) {
      return a + b;
    }
  }

  private static class PrivateSubAdder extends PublicBaseAdder {}

  public static PublicGreeter createPrivateGreeter() {
    return new PrivateGreeterImpl();
  }

  public static PublicBaseAdder createPrivateAdder() {
    return new PrivateSubAdder();
  }

  @Test
  public void nonPublicClassMethodLookup() throws Exception {
    execute(
        """
        ScriptTest = JavaClass("org.pyjinn.interpreter.ScriptTest")
        greeter = ScriptTest.createPrivateGreeter()
        adder = ScriptTest.createPrivateAdder()
        greeting = greeter.greet("world")
        total = adder.add(3, 4)
        """);

    assertEquals("hello world", getVariable("greeting"));
    assertEquals(7, getVariable("total"));
  }

  @Test
  public void boundPythonMethods() throws Exception {
    execute(
        """
        class Accumulator:
          def __init__(self, value):
            self.value = value

          def add(self, x, scale=1):
            self.value += x * scale
            return self.value

        acc = Accumulator(10)
        f = acc.add
        r1 = f(5)
        r2 = f(3, scale=2)
        final_val = acc.value
        """);

    assertEquals(15, getVariable("r1"));
    assertEquals(21, getVariable("r2"));
    assertEquals(21, getVariable("final_val"));
  }

  @Test
  public void javaArrayTruthiness() throws Exception {
    execute(
        """
        Integer = JavaClass("java.lang.Integer")
        empty_obj = JavaArray(())
        non_empty_obj = JavaArray((1,))
        empty_int = JavaArray((), Integer.TYPE)
        non_empty_int = JavaArray((0,), Integer.TYPE)

        b_empty_obj = bool(empty_obj)
        b_non_empty_obj = bool(non_empty_obj)
        b_empty_int = bool(empty_int)
        b_non_empty_int = bool(non_empty_int)

        branch = "truthy" if empty_obj else "falsy"
        """);

    assertEquals(false, getVariable("b_empty_obj"));
    assertEquals(true, getVariable("b_non_empty_obj"));
    assertEquals(false, getVariable("b_empty_int"));
    assertEquals(true, getVariable("b_non_empty_int"));
    assertEquals("falsy", getVariable("branch"));
  }

  @Test
  public void functionDefDefaultArgsAndKwargs() throws Exception {
    execute(
        """
        def fmt(a, b="B", c="C", **kwargs):
          extra = kwargs.get("extra", 0)
          return f"{a}-{b}-{c}-{extra}"

        r1 = fmt("A")
        r2 = fmt("A", "B2")
        r3 = fmt("A", c="C2")
        r4 = fmt(c="C3", a="A3", extra=42)
        r5 = fmt("A", **{"b": "B4", "extra": 99})
        """);

    assertEquals("A-B-C-0", getVariable("r1"));
    assertEquals("A-B2-C-0", getVariable("r2"));
    assertEquals("A-B-C2-0", getVariable("r3"));
    assertEquals("A3-B-C3-42", getVariable("r4"));
    assertEquals("A-B4-C-99", getVariable("r5"));
  }

  @Test
  public void sliceStepForBuiltInSequences() throws Exception {
    execute(
        """
        Integer = JavaClass("java.lang.Integer")

        lst = [0, 1, 2, 3, 4, 5]
        l_step2 = lst[::2]
        l_sub_step2 = lst[1:5:2]
        l_rev = lst[::-1]
        l_rev2 = lst[::-2]
        l_rev_bounds = lst[4:1:-1]
        l_rev_bounds2 = lst[4:0:-2]
        l_rev_zero = lst[0::-1]
        l_clamped = lst[-100:100:2]
        l_clamped_rev = lst[100:-100:-2]
        l_empty_fwd = lst[4:1:1]
        l_empty_rev = lst[1:4:-1]
        l_big_step = lst[1:5:10]
        l_of_empty = [][::-1]

        t = (10, 20, 30, 40, 50)
        t_step2 = t[::2]
        t_rev = t[::-1]
        t_rev2 = t[3:0:-2]
        t_empty = t[1:3:-1]
        t_of_empty = ()[::-1]

        s = "abcdef"
        s_step2 = s[::2]
        s_sub_step2 = s[1:5:2]
        s_rev = s[::-1]
        s_rev2 = s[::-2]
        s_rev_bounds = s[4:1:-1]
        s_empty = s[3:1]
        s_empty_rev = s[1:3:-1]
        s_of_empty = ""[::-1]

        jl = JavaList([10, 20, 30, 40, 50])
        jl_step2 = jl[::2]
        jl_rev = jl[::-1]
        jl_rev2 = jl[4:0:-2]
        jl_empty = jl[3:1]

        obj_arr = JavaArray(("a", "b", "c", "d", "e"))
        obj_step2 = obj_arr[::2]
        obj_rev = obj_arr[::-1]
        obj_empty = obj_arr[3:1]

        int_arr = JavaArray((10, 20, 30, 40, 50), Integer.TYPE)
        int_step2 = int_arr[1::2]
        int_rev = int_arr[::-1]
        int_rev2 = int_arr[4:1:-2]
        int_empty = int_arr[1:3:-1]
        """);

    assertEquals(List.of(0, 2, 4), getVariable(Script.PyjList.class, "l_step2").getJavaList());
    assertEquals(List.of(1, 3), getVariable(Script.PyjList.class, "l_sub_step2").getJavaList());
    assertEquals(
        List.of(5, 4, 3, 2, 1, 0), getVariable(Script.PyjList.class, "l_rev").getJavaList());
    assertEquals(List.of(5, 3, 1), getVariable(Script.PyjList.class, "l_rev2").getJavaList());
    assertEquals(List.of(4, 3, 2), getVariable(Script.PyjList.class, "l_rev_bounds").getJavaList());
    assertEquals(List.of(4, 2), getVariable(Script.PyjList.class, "l_rev_bounds2").getJavaList());
    assertEquals(List.of(0), getVariable(Script.PyjList.class, "l_rev_zero").getJavaList());
    assertEquals(List.of(0, 2, 4), getVariable(Script.PyjList.class, "l_clamped").getJavaList());
    assertEquals(
        List.of(5, 3, 1), getVariable(Script.PyjList.class, "l_clamped_rev").getJavaList());
    assertEquals(List.of(), getVariable(Script.PyjList.class, "l_empty_fwd").getJavaList());
    assertEquals(List.of(), getVariable(Script.PyjList.class, "l_empty_rev").getJavaList());
    assertEquals(List.of(1), getVariable(Script.PyjList.class, "l_big_step").getJavaList());
    assertEquals(List.of(), getVariable(Script.PyjList.class, "l_of_empty").getJavaList());

    assertEquals(Script.PyjTuple.of(10, 30, 50), getVariable("t_step2"));
    assertEquals(Script.PyjTuple.of(50, 40, 30, 20, 10), getVariable("t_rev"));
    assertEquals(Script.PyjTuple.of(40, 20), getVariable("t_rev2"));
    assertEquals(Script.PyjTuple.of(), getVariable("t_empty"));
    assertEquals(Script.PyjTuple.of(), getVariable("t_of_empty"));

    assertEquals("ace", getVariable("s_step2"));
    assertEquals("bd", getVariable("s_sub_step2"));
    assertEquals("fedcba", getVariable("s_rev"));
    assertEquals("fdb", getVariable("s_rev2"));
    assertEquals("edc", getVariable("s_rev_bounds"));
    assertEquals("", getVariable("s_empty"));
    assertEquals("", getVariable("s_empty_rev"));
    assertEquals("", getVariable("s_of_empty"));

    assertEquals(List.of(10, 30, 50), getVariable(List.class, "jl_step2"));
    assertEquals(List.of(50, 40, 30, 20, 10), getVariable(List.class, "jl_rev"));
    assertEquals(List.of(50, 30), getVariable(List.class, "jl_rev2"));
    assertEquals(List.of(), getVariable(List.class, "jl_empty"));

    assertArrayEquals(new Object[] {"a", "c", "e"}, getVariable(Object[].class, "obj_step2"));
    assertArrayEquals(
        new Object[] {"e", "d", "c", "b", "a"}, getVariable(Object[].class, "obj_rev"));
    assertArrayEquals(new Object[] {}, getVariable(Object[].class, "obj_empty"));

    assertArrayEquals(new int[] {20, 40}, getVariable(int[].class, "int_step2"));
    assertArrayEquals(new int[] {50, 40, 30, 20, 10}, getVariable(int[].class, "int_rev"));
    assertArrayEquals(new int[] {50, 30}, getVariable(int[].class, "int_rev2"));
    assertArrayEquals(new int[] {}, getVariable(int[].class, "int_empty"));

    var jsonArray = JsonParser.parseString("[10, 20, 30, 40, 50]").getAsJsonArray();
    var jsonSliced =
        (List<?>)
            Script.ArrayIndex.getItem(jsonArray, new Script.Slice(4, 0, -2));
    assertEquals(
        List.of(50, 30),
        jsonSliced.stream().map(e -> ((JsonElement) e).getAsInt()).toList());
  }

  @Test
  public void sliceStepAssignmentAndDeletion() throws Exception {
    execute(
        """
        LinkedList = JavaClass("java.util.LinkedList")

        a = [0, 1, 2, 3, 4]
        a[::2] = [10, 20, 30]

        b = [0, 1, 2, 3, 4]
        b[4:1:-2] = (88, 99)

        c = [0, 1, 2, 3, 4]
        c[::-1] = c

        d = [0, 1, 2, 3, 4]
        d[1:3] = d

        e = [0, 1, 2, 3, 4]
        e[3:1] = [99]

        f = [0, 1, 2, 3, 4]
        f[1:4:1] = [99]

        g = [0, 1, 2, 3, 4]
        g[0:0:2] = []

        jl = JavaList([0, 1, 2, 3, 4])
        jl[::-2] = [50, 30, 10]

        del_pos = [0, 1, 2, 3, 4, 5]
        del del_pos[::2]

        del_neg = [0, 1, 2, 3, 4, 5]
        del del_neg[4:0:-2]

        del_rev1 = [0, 1, 2, 3, 4]
        del del_rev1[3:1:-1]

        del_single = [0, 1, 2, 3, 4]
        del del_single[1:4:10]

        del_empty = [0, 1, 2, 3, 4]
        del del_empty[3:1]
        del del_empty[1:3:-1]

        del_jl = JavaList([0, 1, 2, 3, 4, 5])
        del del_jl[::-2]

        del_ll = LinkedList(JavaList([0, 1, 2, 3, 4, 5]))
        del del_ll[::2]
        """);

    assertEquals(List.of(10, 1, 20, 3, 30), getVariable(Script.PyjList.class, "a").getJavaList());
    assertEquals(List.of(0, 1, 99, 3, 88), getVariable(Script.PyjList.class, "b").getJavaList());
    assertEquals(List.of(4, 3, 2, 1, 0), getVariable(Script.PyjList.class, "c").getJavaList());
    assertEquals(
        List.of(0, 0, 1, 2, 3, 4, 3, 4), getVariable(Script.PyjList.class, "d").getJavaList());
    assertEquals(List.of(0, 1, 2, 99, 3, 4), getVariable(Script.PyjList.class, "e").getJavaList());
    assertEquals(List.of(0, 99, 4), getVariable(Script.PyjList.class, "f").getJavaList());
    assertEquals(List.of(0, 1, 2, 3, 4), getVariable(Script.PyjList.class, "g").getJavaList());
    assertEquals(List.of(10, 1, 30, 3, 50), getVariable(List.class, "jl"));

    assertEquals(List.of(1, 3, 5), getVariable(Script.PyjList.class, "del_pos").getJavaList());
    assertEquals(
        List.of(0, 1, 3, 5), getVariable(Script.PyjList.class, "del_neg").getJavaList());
    assertEquals(List.of(0, 1, 4), getVariable(Script.PyjList.class, "del_rev1").getJavaList());
    assertEquals(
        List.of(0, 2, 3, 4), getVariable(Script.PyjList.class, "del_single").getJavaList());
    assertEquals(
        List.of(0, 1, 2, 3, 4), getVariable(Script.PyjList.class, "del_empty").getJavaList());
    assertEquals(List.of(0, 2, 4), getVariable(List.class, "del_jl"));
    assertEquals(List.of(1, 3, 5), getVariable(List.class, "del_ll"));
  }

  @Test
  public void sliceStepErrorsAndEdgeCases() throws Exception {
    // Zero step raises an error for built-in sequences, assignment, and deletion.
    for (String snippet :
        List.of(
            "x = [1, 2, 3][::0]",
            "x = (1, 2, 3)[::0]",
            "x = 'abc'[::0]",
            "x = JavaList([1, 2, 3])[::0]",
            "x = JavaArray(('a', 'b'))[::0]",
            "x = [1, 2, 3]\nx[::0] = []",
            "x = [1, 2, 3]\ndel x[::0]")) {
      var ex = assertThrows(IllegalArgumentException.class, () -> execute(snippet));
      assertTrue(
          ex.getMessage().contains("slice step cannot be zero"),
          "Unexpected error message for snippet `%s`: %s".formatted(snippet, ex.getMessage()));
    }

    // Extended slice assignment with mismatched size raises an error.
    for (String snippet :
        List.of(
            "x = [0, 1, 2, 3, 4]\nx[::2] = [1]",
            "x = [0, 1, 2, 3, 4]\nx[0:0:2] = [1]",
            "x = [0, 1, 2, 3, 4]\nx[::-1] = [1, 2]")) {
      var ex = assertThrows(IllegalArgumentException.class, () -> execute(snippet));
      assertTrue(
          ex.getMessage().contains("attempt to assign sequence of size"),
          "Unexpected error message for snippet `%s`: %s".formatted(snippet, ex.getMessage()));
    }

    // Custom __getitem__ still receives Slice with step=0 without error.
    execute(
        """
        class SliceRecorder:
          def __getitem__(self, key):
            return (key.start, key.stop, key.step)

        s0 = SliceRecorder()[::0]
        """);
    assertEquals(Script.PyjTuple.of(null, null, 0), getVariable("s0"));

    // Extreme step values do not overflow in resolveIndices / length.
    var minStep = new Script.Slice(null, null, Integer.MIN_VALUE).resolveIndices(5);
    assertEquals(4, minStep.start());
    assertEquals(-1, minStep.stop());
    assertEquals(Integer.MIN_VALUE, minStep.step());
    assertEquals(1, minStep.length());

    var maxStep = new Script.Slice(null, null, Integer.MAX_VALUE).resolveIndices(5);
    assertEquals(0, maxStep.start());
    assertEquals(5, maxStep.stop());
    assertEquals(Integer.MAX_VALUE, maxStep.step());
    assertEquals(1, maxStep.length());

    assertThrows(
        IllegalArgumentException.class,
        () -> new Script.Slice(null, null, 1).resolveIndices(-1));
  }

  private Object getVariable(String variableName) {
    return getVariable(Object.class, variableName);
  }

  private <T> T getVariable(Class<T> clazz, String variableName) {
    Object object = env.get(variableName);
    assertNotNull(object);
    assertInstanceOf(clazz, object);
    return clazz.cast(object);
  }

  private void assertVariableValue(Object expectedValue, String variableName) {
    Object object = env.get(variableName);
    assertEquals(expectedValue, object);
  }

  private Script.Environment execute(String source) throws Exception {
    var jsonAst = PyjinnParser.parse("script_test.pyj", source);
    script = new Script();
    script.compile(jsonAst);
    script.exec();
    env = script.mainModule().globals();
    return env;
  }

  // TODO(maxuser): Implement parity for most common str methods
}
