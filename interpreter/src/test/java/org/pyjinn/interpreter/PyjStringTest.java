// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.pyjinn.parser.PyjinnParser;

public class PyjStringTest {
  private Script.Environment env;

  @Test
  public void findAndRfind() throws Exception {
    execute(
        """
        f1 = 'foobarbar'.find('bar')
        f2 = 'foobarbar'.find('bar', 4)
        f3 = 'foobarbar'.find('bar', 0, 5)
        f4 = 'foobarbar'.find('bar', -6, -1)
        f5 = 'foobarbar'.find('bar', None, 6)
        f6 = 'foobarbar'.find('xyz')
        f7 = 'abc'.find('')
        f8 = 'abc'.find('', 2)
        f9 = 'abc'.find('', 3)
        f10 = 'abc'.find('', 4)
        f11 = 'abc'.find('', 2, 1)
        f12 = 'foobar'.find(JavaString('bar'))

        r1 = 'foobarbar'.rfind('bar')
        r2 = 'foobarbar'.rfind('bar', 0, 6)
        r3 = 'foobarbar'.rfind('bar', 4, 8)
        r4 = 'foobarbar'.rfind('bar', -6, -1)
        r5 = 'foobarbar'.rfind('foo', None, 3)
        r6 = 'foobarbar'.rfind('xyz')
        r7 = 'abc'.rfind('')
        r8 = 'abc'.rfind('', 0, 2)
        r9 = 'abc'.rfind('', 2, 1)
        r10 = 'abc'.rfind('', 4, 10)
        r11 = 'ababa'.rfind('ba', 0, 4)
        r12 = 'ababa'.rfind('ba', 2, 4)
        r13 = 'foobarbar'.rfind(JavaString('bar'))
        """);

    assertEquals(3, getVariable("f1"));
    assertEquals(6, getVariable("f2"));
    assertEquals(-1, getVariable("f3"));
    assertEquals(3, getVariable("f4"));
    assertEquals(3, getVariable("f5"));
    assertEquals(-1, getVariable("f6"));
    assertEquals(0, getVariable("f7"));
    assertEquals(2, getVariable("f8"));
    assertEquals(3, getVariable("f9"));
    assertEquals(-1, getVariable("f10"));
    assertEquals(-1, getVariable("f11"));
    assertEquals(3, getVariable("f12"));

    assertEquals(6, getVariable("r1"));
    assertEquals(3, getVariable("r2"));
    assertEquals(-1, getVariable("r3"));
    assertEquals(3, getVariable("r4"));
    assertEquals(0, getVariable("r5"));
    assertEquals(-1, getVariable("r6"));
    assertEquals(3, getVariable("r7"));
    assertEquals(2, getVariable("r8"));
    assertEquals(-1, getVariable("r9"));
    assertEquals(-1, getVariable("r10"));
    assertEquals(1, getVariable("r11"));
    assertEquals(-1, getVariable("r12"));
    assertEquals(6, getVariable("r13"));

    var ex = assertThrows(IllegalArgumentException.class, () -> execute("'abc'.find(123)"));
    assertTrue(ex.getMessage().contains("str.find"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.rfind(None)"));
  }

  @Test
  public void indexAndRindex() throws Exception {
    execute(
        """
        i1 = 'foobarbar'.index('bar')
        i2 = 'foobarbar'.index('bar', 4)
        i3 = 'foobarbar'.index('bar', -6, -1)
        r1 = 'foobarbar'.rindex('bar')
        r2 = 'foobarbar'.rindex('bar', 0, 6)
        r3 = 'foobarbar'.rindex('a', -5, -1)
        """);

    assertEquals(3, getVariable("i1"));
    assertEquals(6, getVariable("i2"));
    assertEquals(3, getVariable("i3"));
    assertEquals(6, getVariable("r1"));
    assertEquals(3, getVariable("r2"));
    assertEquals(7, getVariable("r3"));

    assertThrows(NoSuchElementException.class, () -> execute("'foobar'.index('xyz')"));
    assertThrows(NoSuchElementException.class, () -> execute("'foobar'.index('bar', 0, 5)"));
    assertThrows(NoSuchElementException.class, () -> execute("'foobar'.rindex('xyz')"));
    assertThrows(NoSuchElementException.class, () -> execute("'foobar'.rindex('foo', 1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'foobar'.index(42)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'foobar'.rindex(42)"));
  }

  @Test
  public void count() throws Exception {
    execute(
        """
        c1 = 'banana'.count('an')
        c2 = 'aaaa'.count('aa')
        c3 = 'banana'.count('a', 2)
        c4 = 'banana'.count('a', 2, 5)
        c5 = 'banana'.count('a', -4, -1)
        c6 = 'banana'.count('z')
        c7 = 'abc'.count('')
        c8 = 'abc'.count('', 1, 2)
        c9 = 'abc'.count('', 3)
        c10 = 'abc'.count('', 4)
        c11 = 'abc'.count('', 2, 1)
        c12 = 'banana'.count(JavaString('na'))
        """);

    assertEquals(2, getVariable("c1"));
    assertEquals(2, getVariable("c2"));
    assertEquals(2, getVariable("c3"));
    assertEquals(1, getVariable("c4"));
    assertEquals(1, getVariable("c5"));
    assertEquals(0, getVariable("c6"));
    assertEquals(4, getVariable("c7"));
    assertEquals(2, getVariable("c8"));
    assertEquals(1, getVariable("c9"));
    assertEquals(0, getVariable("c10"));
    assertEquals(0, getVariable("c11"));
    assertEquals(2, getVariable("c12"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.count()"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.count(123)"));
  }

  @Test
  public void removeprefixAndRemovesuffix() throws Exception {
    execute(
        """
        p1 = 'TestHook'.removeprefix('Test')
        p2 = 'BaseTestCase'.removeprefix('Test')
        p3 = 'abab'.removeprefix('ab')
        p4 = 'abc'.removeprefix('')
        p5 = ''.removeprefix('a')
        p6 = 'ab'.removeprefix('abc')
        p7 = 'TestHook'.removeprefix(JavaString('Test'))

        s1 = 'MiscTests'.removesuffix('Tests')
        s2 = 'TmpDirMixin'.removesuffix('Tests')
        s3 = 'abab'.removesuffix('ab')
        s4 = 'abc'.removesuffix('')
        s5 = ''.removesuffix('a')
        s6 = 'ab'.removesuffix('abc')
        s7 = 'MiscTests'.removesuffix(JavaString('Tests'))
        """);

    assertEquals("Hook", getVariable("p1"));
    assertEquals("BaseTestCase", getVariable("p2"));
    assertEquals("ab", getVariable("p3"));
    assertEquals("abc", getVariable("p4"));
    assertEquals("", getVariable("p5"));
    assertEquals("ab", getVariable("p6"));
    assertEquals("Hook", getVariable("p7"));

    assertEquals("Misc", getVariable("s1"));
    assertEquals("TmpDirMixin", getVariable("s2"));
    assertEquals("ab", getVariable("s3"));
    assertEquals("abc", getVariable("s4"));
    assertEquals("", getVariable("s5"));
    assertEquals("ab", getVariable("s6"));
    assertEquals("Misc", getVariable("s7"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.removeprefix(None)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.removesuffix(123)"));
  }

  @Test
  public void split() throws Exception {
    execute(
        """
        s1 = '  foo\\tbar   baz  '.split()
        s2 = '  foo  bar  baz  '.split(None, 1)
        s3 = '  foo  bar  baz  '.split(None, 0)
        s4 = '  foo  '.split(None, 1)
        s5 = '   \\t\\n '.split()
        s6 = ''.split()
        s7 = 'a,b,c'.split(',')
        s8 = 'a,b,c'.split(',', 1)
        s9 = 'a,b,c'.split(',', 0)
        s10 = 'a,b,c'.split(',', -1)
        s11 = 'a,,b'.split(',', 1)
        s12 = ',a,'.split(',')
        s13 = ''.split(',')
        s14 = 'aaa'.split('aa')
        s15 = 'a.b.c'.split('.', 1)
        s16 = 'foo[xyz]bar[xyz]baz'.split(JavaString('[xyz]'), 1)
        s17 = 'a\\u00a0b'.split()
        is_list = isinstance(s1, list)
        eq_list = ('a/b/c'.split('/', 1) == ['a', 'b/c'])
        eq_rsplit = ('a b c'.split() == 'a b c'.rsplit())
        mutable = 'a,b'.split(',')
        mutable.append('c')
        """);

    assertEquals(new Script.PyjList(List.of("foo", "bar", "baz")), getVariable("s1"));
    assertEquals(new Script.PyjList(List.of("foo", "bar  baz  ")), getVariable("s2"));
    assertEquals(new Script.PyjList(List.of("foo  bar  baz  ")), getVariable("s3"));
    assertEquals(new Script.PyjList(List.of("foo")), getVariable("s4"));
    assertEquals(new Script.PyjList(List.of()), getVariable("s5"));
    assertEquals(new Script.PyjList(List.of()), getVariable("s6"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c")), getVariable("s7"));
    assertEquals(new Script.PyjList(List.of("a", "b,c")), getVariable("s8"));
    assertEquals(new Script.PyjList(List.of("a,b,c")), getVariable("s9"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c")), getVariable("s10"));
    assertEquals(new Script.PyjList(List.of("a", ",b")), getVariable("s11"));
    assertEquals(new Script.PyjList(List.of("", "a", "")), getVariable("s12"));
    assertEquals(new Script.PyjList(List.of("")), getVariable("s13"));
    assertEquals(new Script.PyjList(List.of("", "a")), getVariable("s14"));
    assertEquals(new Script.PyjList(List.of("a", "b.c")), getVariable("s15"));
    assertEquals(new Script.PyjList(List.of("foo", "bar[xyz]baz")), getVariable("s16"));
    assertEquals(new Script.PyjList(List.of("a", "b")), getVariable("s17"));
    assertEquals(true, getVariable("is_list"));
    assertEquals(true, getVariable("eq_list"));
    assertEquals(true, getVariable("eq_rsplit"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c")), getVariable("mutable"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.split('')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.split(123)"));
  }

  @Test
  public void rsplit() throws Exception {
    execute(
        """
        r1 = '  foo\\tbar   baz  '.rsplit()
        r2 = '  foo  bar  baz  '.rsplit(None, 1)
        r3 = '  foo  bar  baz  '.rsplit(None, 0)
        r4 = '  foo  '.rsplit(None, 1)
        r5 = '   \\t\\n '.rsplit()
        r6 = ''.rsplit()
        r7 = 'a,b,c'.rsplit(',')
        r8 = 'a,b,c'.rsplit(',', 1)
        r9 = 'a,b,c'.rsplit(',', 0)
        r10 = 'a,b,c'.rsplit(',', -1)
        r11 = 'a,,b'.rsplit(',', 1)
        r12 = ',a,'.rsplit(',')
        r13 = ''.rsplit(',')
        r14 = 'aaa'.rsplit('aa')
        r15 = 'a.b.c'.rsplit('.', 1)
        r16 = 'foo[xyz]bar[xyz]baz'.rsplit(JavaString('[xyz]'), 1)
        is_list = isinstance(r1, list)
        eq_list = ('a/b/c'.rsplit('/', 1) == ['a/b', 'c'])
        """);

    assertEquals(new Script.PyjList(List.of("foo", "bar", "baz")), getVariable("r1"));
    assertEquals(new Script.PyjList(List.of("  foo  bar", "baz")), getVariable("r2"));
    assertEquals(new Script.PyjList(List.of("  foo  bar  baz")), getVariable("r3"));
    assertEquals(new Script.PyjList(List.of("foo")), getVariable("r4"));
    assertEquals(new Script.PyjList(List.of()), getVariable("r5"));
    assertEquals(new Script.PyjList(List.of()), getVariable("r6"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c")), getVariable("r7"));
    assertEquals(new Script.PyjList(List.of("a,b", "c")), getVariable("r8"));
    assertEquals(new Script.PyjList(List.of("a,b,c")), getVariable("r9"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c")), getVariable("r10"));
    assertEquals(new Script.PyjList(List.of("a,", "b")), getVariable("r11"));
    assertEquals(new Script.PyjList(List.of("", "a", "")), getVariable("r12"));
    assertEquals(new Script.PyjList(List.of("")), getVariable("r13"));
    assertEquals(new Script.PyjList(List.of("a", "")), getVariable("r14"));
    assertEquals(new Script.PyjList(List.of("a.b", "c")), getVariable("r15"));
    assertEquals(new Script.PyjList(List.of("foo[xyz]bar", "baz")), getVariable("r16"));
    assertEquals(true, getVariable("is_list"));
    assertEquals(true, getVariable("eq_list"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.rsplit('')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.rsplit(123)"));
  }

  @Test
  public void splitlines() throws Exception {
    execute(
        """
        s1 = ''.splitlines()
        s2 = '\\n'.splitlines()
        s3 = '\\n'.splitlines(True)
        s4 = 'ab c\\n\\nde fg\\rkl\\r\\n'.splitlines()
        s5 = 'ab c\\n\\nde fg\\rkl\\r\\n'.splitlines(True)
        s6 = 'a\\nb\\r\\nc\\rd'.splitlines(keepends=True)
        s7 = 'a\\nb\\r\\nc\\rd'.splitlines(keepends=False)
        s8 = 'a\\nb'.splitlines(1)
        s9 = 'a\\nb'.splitlines(0)
        s10 = 'a\\u000bb\\u000cc\\u0085d\\u2028e\\u2029f'.splitlines()
        is_list = isinstance(s4, list)
        """);

    assertEquals(new Script.PyjList(List.of()), getVariable("s1"));
    assertEquals(new Script.PyjList(List.of("")), getVariable("s2"));
    assertEquals(new Script.PyjList(List.of("\n")), getVariable("s3"));
    assertEquals(new Script.PyjList(List.of("ab c", "", "de fg", "kl")), getVariable("s4"));
    assertEquals(
        new Script.PyjList(List.of("ab c\n", "\n", "de fg\r", "kl\r\n")), getVariable("s5"));
    assertEquals(new Script.PyjList(List.of("a\n", "b\r\n", "c\r", "d")), getVariable("s6"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c", "d")), getVariable("s7"));
    assertEquals(new Script.PyjList(List.of("a\n", "b")), getVariable("s8"));
    assertEquals(new Script.PyjList(List.of("a", "b")), getVariable("s9"));
    assertEquals(new Script.PyjList(List.of("a", "b", "c", "d", "e", "f")), getVariable("s10"));
    assertEquals(true, getVariable("is_list"));

    assertThrows(
        IllegalArgumentException.class, () -> execute("'a\\nb'.splitlines(invalid=True)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a\\nb'.splitlines('yes')"));
  }

  @Test
  public void partitionAndRpartition() throws Exception {
    execute(
        """
        p1 = 'a=b=c'.partition('=')
        p2 = 'abc'.partition('=')
        p3 = 'a::b::c'.partition('::')
        p4 = 'a=b'.partition(JavaString('='))
        k, sep, v = 'host:8080'.partition(':')

        r1 = 'a=b=c'.rpartition('=')
        r2 = 'abc'.rpartition('=')
        r3 = 'a::b::c'.rpartition('::')
        r4 = 'a=b'.rpartition(JavaString('='))
        is_tuple = isinstance(p1, tuple) and isinstance(r1, tuple)
        """);

    assertEquals(new Script.PyjTuple(new Object[] {"a", "=", "b=c"}), getVariable("p1"));
    assertEquals(new Script.PyjTuple(new Object[] {"abc", "", ""}), getVariable("p2"));
    assertEquals(new Script.PyjTuple(new Object[] {"a", "::", "b::c"}), getVariable("p3"));
    assertEquals(new Script.PyjTuple(new Object[] {"a", "=", "b"}), getVariable("p4"));
    assertEquals("host", getVariable("k"));
    assertEquals(":", getVariable("sep"));
    assertEquals("8080", getVariable("v"));

    assertEquals(new Script.PyjTuple(new Object[] {"a=b", "=", "c"}), getVariable("r1"));
    assertEquals(new Script.PyjTuple(new Object[] {"", "", "abc"}), getVariable("r2"));
    assertEquals(new Script.PyjTuple(new Object[] {"a::b", "::", "c"}), getVariable("r3"));
    assertEquals(new Script.PyjTuple(new Object[] {"a", "=", "b"}), getVariable("r4"));
    assertEquals(true, getVariable("is_tuple"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.partition('')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.rpartition('')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.partition(123)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.rpartition(None)"));
  }

  @Test
  public void capitalizeAndTitle() throws Exception {
    execute(
        """
        c1 = 'hello world'.capitalize()
        c2 = 'fOO bAR'.capitalize()
        c3 = ''.capitalize()
        c4 = '123abc'.capitalize()
        c5 = 'éCOLE'.capitalize()

        t1 = 'hello world'.title()
        t2 = "they're bill's friends".title()
        t3 = '123abc 456def'.title()
        t4 = 'FOO_BAR'.title()
        t5 = ''.title()
        t6 = 'café au lait'.title()
        """);

    assertEquals("Hello world", getVariable("c1"));
    assertEquals("Foo bar", getVariable("c2"));
    assertEquals("", getVariable("c3"));
    assertEquals("123abc", getVariable("c4"));
    assertEquals("École", getVariable("c5"));

    assertEquals("Hello World", getVariable("t1"));
    assertEquals("They'Re Bill'S Friends", getVariable("t2"));
    assertEquals("123Abc 456Def", getVariable("t3"));
    assertEquals("Foo_Bar", getVariable("t4"));
    assertEquals("", getVariable("t5"));
    assertEquals("Café Au Lait", getVariable("t6"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.capitalize(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.title(1)"));
  }

  @Test
  public void ljustRjustCenter() throws Exception {
    execute(
        """
        l1 = 'hi'.ljust(5)
        l2 = 'hi'.ljust(5, '-')
        l3 = 'hello'.ljust(3, '-')
        l4 = 'hi'.ljust(4, JavaString('.'))

        r1 = 'hi'.rjust(5)
        r2 = 'hi'.rjust(5, '-')
        r3 = 'hello'.rjust(3, '-')

        c1 = 'a'.center(5)
        c2 = 'a'.center(5, '*')
        c3 = 'a'.center(4, '*')
        c4 = 'ab'.center(5, '*')
        c5 = 'ab'.center(4, '*')
        c6 = 'hello'.center(3, '*')
        """);

    assertEquals("hi   ", getVariable("l1"));
    assertEquals("hi---", getVariable("l2"));
    assertEquals("hello", getVariable("l3"));
    assertEquals("hi..", getVariable("l4"));

    assertEquals("   hi", getVariable("r1"));
    assertEquals("---hi", getVariable("r2"));
    assertEquals("hello", getVariable("r3"));

    assertEquals("  a  ", getVariable("c1"));
    assertEquals("**a**", getVariable("c2"));
    assertEquals("*a**", getVariable("c3"));
    assertEquals("**ab*", getVariable("c4"));
    assertEquals("*ab*", getVariable("c5"));
    assertEquals("hello", getVariable("c6"));

    assertThrows(IllegalArgumentException.class, () -> execute("'a'.ljust(5, '--')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.rjust(5, '')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.center(5, None)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.ljust('5')"));
  }

  @Test
  public void zfill() throws Exception {
    execute(
        """
        z1 = '42'.zfill(5)
        z2 = '-42'.zfill(5)
        z3 = '+42'.zfill(5)
        z4 = '+'.zfill(3)
        z5 = '-'.zfill(3)
        z6 = ''.zfill(3)
        z7 = '42'.zfill(1)
        z8 = '42'.zfill(-2)
        z9 = 'abc'.zfill(5)
        """);

    assertEquals("00042", getVariable("z1"));
    assertEquals("-0042", getVariable("z2"));
    assertEquals("+0042", getVariable("z3"));
    assertEquals("+00", getVariable("z4"));
    assertEquals("-00", getVariable("z5"));
    assertEquals("000", getVariable("z6"));
    assertEquals("42", getVariable("z7"));
    assertEquals("42", getVariable("z8"));
    assertEquals("00abc", getVariable("z9"));

    assertThrows(IllegalArgumentException.class, () -> execute("'42'.zfill()"));
    assertThrows(IllegalArgumentException.class, () -> execute("'42'.zfill('5')"));
  }

  @Test
  public void characterPredicates() throws Exception {
    execute(
        """
        d1 = '12345'.isdigit()
        d2 = '123a'.isdigit()
        d3 = ''.isdigit()
        d4 = '-5'.isdigit()

        a1 = 'abcXYZ'.isalpha()
        a2 = 'café'.isalpha()
        a3 = 'abc123'.isalpha()
        a4 = 'abc '.isalpha()
        a5 = ''.isalpha()

        an1 = 'abc123'.isalnum()
        an2 = 'café42'.isalnum()
        an3 = 'abc_123'.isalnum()
        an4 = 'abc 123'.isalnum()
        an5 = ''.isalnum()

        sp1 = ' \\t\\n\\r\\f\\u000b'.isspace()
        sp2 = '\\u00a0'.isspace()
        sp3 = ' a '.isspace()
        sp4 = ''.isspace()

        lo1 = 'abc'.islower()
        lo2 = 'abc123!'.islower()
        lo3 = 'abcD'.islower()
        lo4 = '123!'.islower()
        lo5 = ''.islower()

        up1 = 'ABC'.isupper()
        up2 = 'ABC123!'.isupper()
        up3 = 'ABCd'.isupper()
        up4 = '123!'.isupper()
        up5 = ''.isupper()
        """);

    assertEquals(true, getVariable("d1"));
    assertEquals(false, getVariable("d2"));
    assertEquals(false, getVariable("d3"));
    assertEquals(false, getVariable("d4"));

    assertEquals(true, getVariable("a1"));
    assertEquals(true, getVariable("a2"));
    assertEquals(false, getVariable("a3"));
    assertEquals(false, getVariable("a4"));
    assertEquals(false, getVariable("a5"));

    assertEquals(true, getVariable("an1"));
    assertEquals(true, getVariable("an2"));
    assertEquals(false, getVariable("an3"));
    assertEquals(false, getVariable("an4"));
    assertEquals(false, getVariable("an5"));

    assertEquals(true, getVariable("sp1"));
    assertEquals(true, getVariable("sp2"));
    assertEquals(false, getVariable("sp3"));
    assertEquals(false, getVariable("sp4"));

    assertEquals(true, getVariable("lo1"));
    assertEquals(true, getVariable("lo2"));
    assertEquals(false, getVariable("lo3"));
    assertEquals(false, getVariable("lo4"));
    assertEquals(false, getVariable("lo5"));

    assertEquals(true, getVariable("up1"));
    assertEquals(true, getVariable("up2"));
    assertEquals(false, getVariable("up3"));
    assertEquals(false, getVariable("up4"));
    assertEquals(false, getVariable("up5"));

    assertThrows(IllegalArgumentException.class, () -> execute("'1'.isdigit(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.isalpha(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.isalnum(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("' '.isspace(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.islower(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'A'.isupper(1)"));
  }

  @Test
  public void startswithAndEndswithEdgeCases() throws Exception {
    execute(
        """
        s1 = 'foobarbaz'.startswith('baz', -3)
        s2 = 'foobarbaz'.startswith('bar', -6, -3)
        s3 = 'foobarbaz'.startswith('foo', None, 3)
        s4 = 'foobarbaz'.startswith('', 9)
        s5 = 'foobarbaz'.startswith('', 10)
        s6 = 'foobarbaz'.startswith('foo', 5, 2)

        e1 = 'foobarbaz'.endswith('bar', 0, -3)
        e2 = 'foobarbaz'.endswith('bar', -6, -3)
        e3 = 'foobarbaz'.endswith('foo', None, 3)
        e4 = 'foobarbaz'.endswith('', 9)
        e5 = 'foobarbaz'.endswith('', 10)
        e6 = 'foobarbaz'.endswith('baz', 5, 2)
        """);

    assertEquals(true, getVariable("s1"));
    assertEquals(true, getVariable("s2"));
    assertEquals(true, getVariable("s3"));
    assertEquals(true, getVariable("s4"));
    assertEquals(false, getVariable("s5"));
    assertEquals(false, getVariable("s6"));

    assertEquals(true, getVariable("e1"));
    assertEquals(true, getVariable("e2"));
    assertEquals(true, getVariable("e3"));
    assertEquals(true, getVariable("e4"));
    assertEquals(false, getVariable("e5"));
    assertEquals(false, getVariable("e6"));

    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.startswith(None)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'abc'.endswith(None)"));
  }

  @Test
  public void javaStringFallbackStillWorks() throws Exception {
    execute(
        """
        m1 = 'abc123'.matches('[a-z]+[0-9]+')
        m2 = 'foo123bar456'.replaceAll('[0-9]+', '#')
        m3 = 'Hello'.equalsIgnoreCase('HELLO')
        m4 = 'abcdef'.substring(2, 5)
        """);

    assertEquals(true, getVariable("m1"));
    assertEquals("foo#bar#", getVariable("m2"));
    assertEquals(true, getVariable("m3"));
    assertEquals("cde", getVariable("m4"));
  }

  private Object getVariable(String variableName) {
    Object object = env.get(variableName);
    assertNotNull(object);
    return object;
  }

  private Script.Environment execute(String source) throws Exception {
    var jsonAst = PyjinnParser.parse("pyj_string_test.pyj", source);
    var script = new Script();
    script.compile(jsonAst);
    script.exec();
    env = script.mainModule().globals();
    return env;
  }
}
