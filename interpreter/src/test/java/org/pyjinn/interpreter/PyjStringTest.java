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
  public void maketransAndTranslate() throws Exception {
    execute(
        """
        t1 = str.maketrans({'a': '1', 98: '2', 'c': None})
        r1 = 'abcd'.translate(t1)

        t2 = str.maketrans('ab', 'cd')
        r2 = 'abc'.translate(t2)

        t3 = str.maketrans('ab', 'cd', 'be')
        r3 = 'abcde'.translate(t3)

        t4 = str.maketrans({'a': 'XYZ', 'b': 66, 'c': None})
        r4 = 'abcd'.translate(t4)

        t5 = ''.maketrans('aeiou', '12345')
        r5 = 'hello world'.translate(t5)

        t6 = str.maketrans(JavaString('ab'), JavaString('XY'), JavaString('c'))
        r6 = 'abcd'.translate(t6)

        jmap = JavaMap({97: 'A', 98: None})
        r7 = 'abc'.translate(str.maketrans(jmap))
        r8 = 'abc'.translate(jmap)

        # Strip punctuation idiom
        punct_table = str.maketrans('', '', '!,?.')
        r9 = 'Hello, world!'.translate(punct_table)

        # Custom mapping object with __getitem__
        class UpperA:
          def __getitem__(self, cp):
            if cp == 97:
              return 'A'
            return cp

        r10 = 'banana'.translate(UpperA())

        is_dict = isinstance(t2, dict)
        """);

    assertEquals(new Script.PyjDict(java.util.Map.of(97, 99, 98, 100)), getVariable("t2"));
    assertEquals("12d", getVariable("r1"));
    assertEquals("cdc", getVariable("r2"));
    assertEquals("ccd", getVariable("r3"));
    assertEquals("XYZBd", getVariable("r4"));
    assertEquals("h2ll4 w4rld", getVariable("r5"));
    assertEquals("XYd", getVariable("r6"));
    assertEquals("Ac", getVariable("r7"));
    assertEquals("Ac", getVariable("r8"));
    assertEquals("Hello world", getVariable("r9"));
    assertEquals("bAnAnA", getVariable("r10"));
    assertEquals(true, getVariable("is_dict"));

    assertThrows(IllegalArgumentException.class, () -> execute("str.maketrans('ab', 'c')"));
    assertThrows(IllegalArgumentException.class, () -> execute("str.maketrans({'ab': 'x'})"));
    assertThrows(IllegalArgumentException.class, () -> execute("str.maketrans({1.5: 'x'})"));
    assertThrows(IllegalArgumentException.class, () -> execute("str.maketrans()"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.translate({97: -1})"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.translate({97: [1]})"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.translate(123)"));
  }

  @Test
  public void formatBasicAndTraversal() throws Exception {
    execute(
        """
        f1 = '{} + {} = {}'.format(1, 2, 3)
        f2 = '{1} {0} {x}'.format('a', 'b', x='c')
        f3 = '{} and {name}'.format('first', name='second')
        f4 = '{{{}}}'.format('hi')
        f5 = 'literal {{ and }}'.format()
        f6 = '{0[1]} {d[k]} {d[0]}'.format(['x', 'y'], d={'k': 'v', 0: 'zero'})
        f7 = '{!s} {!r} {!a}'.format('hi', 'hi', 'café')
        f8 = '{}'.format(JavaString('wrapped'))

        @dataclass
        class Point:
          x: int
          y: int

        p = Point(3, 4)
        f9 = '({0.x}, {0.y})'.format(p)
        f10 = '{pts[0].x}:{pts[1].y}'.format(pts=[Point(1, 2), Point(5, 6)])

        # Java static String.format still works via str/String class
        f11 = str.format('%s-%d', JavaArray(('item', 7)))
        """);

    assertEquals("1 + 2 = 3", getVariable("f1"));
    assertEquals("b a c", getVariable("f2"));
    assertEquals("first and second", getVariable("f3"));
    assertEquals("{hi}", getVariable("f4"));
    assertEquals("literal { and }", getVariable("f5"));
    assertEquals("y v zero", getVariable("f6"));
    assertEquals("hi \"hi\" \"caf\\xe9\"", getVariable("f7"));
    assertEquals("wrapped", getVariable("f8"));
    assertEquals("(3, 4)", getVariable("f9"));
    assertEquals("1:6", getVariable("f10"));
    assertEquals("item-7", getVariable("f11"));

    assertThrows(IllegalArgumentException.class, () -> execute("'{'.format()"));
    assertThrows(IllegalArgumentException.class, () -> execute("'}'.format()"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{0} {}'.format(1, 2)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{} {0}'.format(1, 2)"));
    assertThrows(IndexOutOfBoundsException.class, () -> execute("'{} {}'.format(1)"));
    assertThrows(NoSuchElementException.class, () -> execute("'{missing}'.format(a=1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{!z}'.format('a')"));
  }

  @Test
  public void formatSpecs() throws Exception {
    execute(
        """
        s1 = '{:<5}|{:>5}|{:^5}'.format('a', 'a', 'a')
        s2 = '{:*^4}|{:*^5}|{:*^6}'.format('a', 'ab', 'ab')
        s3 = '{:.3}|{:6.3}'.format('hello', 'hello')
        s4 = '{:5}|{:5}'.format('hi', 42)
        s5 = '{:05d}|{:0=8d}|{:+08d}|{: d}'.format(42, -42, 42, 42)
        s6 = '{:,d}|{:_d}'.format(1000000, 1000000)
        s7 = '{:b}|{:08b}|{:#b}|{:#o}|{:#x}|{:#X}|{:_x}'.format(10, 10, 10, 8, 255, 255, 65535)
        s8 = '{:c}'.format(65)
        s9 = '{:.2f}|{:,.2f}|{:+.2f}|{:.1%}|{:e}'.format(3.14159, 12345.678, 3.14159, 0.256, 1234.5)
        s10 = '{:.2f}'.format(42)
        s11 = '{:{align}{width}}'.format('hi', align='^', width=6)
        s12 = '{:.{prec}f}'.format(3.14159, prec=3)
        s13 = '{!r:>8}'.format('hi')
        """);

    assertEquals("a    |    a|  a  ", getVariable("s1"));
    assertEquals("*a**|*ab**|**ab**", getVariable("s2"));
    assertEquals("hel|hel   ", getVariable("s3"));
    assertEquals("hi   |   42", getVariable("s4"));
    assertEquals("00042|-0000042|+0000042| 42", getVariable("s5"));
    assertEquals("1,000,000|1_000_000", getVariable("s6"));
    assertEquals("1010|00001010|0b1010|0o10|0xff|0XFF|ffff", getVariable("s7"));
    assertEquals("A", getVariable("s8"));
    assertEquals("3.14|12,345.68|+3.14|25.6%|1.234500e+03", getVariable("s9"));
    assertEquals("42.00", getVariable("s10"));
    assertEquals("  hi  ", getVariable("s11"));
    assertEquals("3.142", getVariable("s12"));
    assertEquals("    \"hi\"", getVariable("s13"));

    assertThrows(IllegalArgumentException.class, () -> execute("'{:s}'.format(123)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{:d}'.format('abc')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{:=5}'.format('abc')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{:,x}'.format(255)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{:.2d}'.format(42)"));
  }

  @Test
  public void formatMap() throws Exception {
    execute(
        """
        m1 = '{name} is {age:02d}'.format_map({'name': 'Alice', 'age': 7})
        m2 = '{a} + {b}'.format_map(JavaMap({'a': 1, 'b': 2}))
        m3 = '{user[name]} ({val:.{prec}f})'.format_map({'user': {'name': 'Bob'}, 'val': 2.5, 'prec': 2})

        class DefaultMap:
          def __init__(self, data):
            self.data = data
          def __getitem__(self, key):
            return self.data.get(key, '<missing:' + key + '>')

        m4 = '{a} and {b}'.format_map(DefaultMap({'a': 'found'}))
        """);

    assertEquals("Alice is 07", getVariable("m1"));
    assertEquals("1 + 2", getVariable("m2"));
    assertEquals("Bob (2.50)", getVariable("m3"));
    assertEquals("found and <missing:b>", getVariable("m4"));

    assertThrows(IllegalArgumentException.class, () -> execute("'{}'.format_map({'a': 1})"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{0}'.format_map({'0': 'a'})"));
    assertThrows(NoSuchElementException.class, () -> execute("'{missing}'.format_map({'a': 1})"));
    assertThrows(IllegalArgumentException.class, () -> execute("'{a}'.format_map(123)"));
  }

  @Test
  public void swapcaseAndExpandtabs() throws Exception {
    execute(
        """
        s1 = ''.swapcase()
        s2 = 'Hello World 123!'.swapcase()
        s3 = 'ÉcOlE'.swapcase()

        e1 = '01\\t012\\t0123\\t01234'.expandtabs()
        e2 = '01\\t012\\t0123\\t01234'.expandtabs(4)
        e3 = 'a\\tb\\nc\\td\\r\\ne\\tf'.expandtabs(4)
        e4 = 'a\\tb'.expandtabs(0)
        e5 = 'a\\tb'.expandtabs(-2)
        e6 = 'a\\tb'.expandtabs(tabsize=4)
        e7 = ''.expandtabs()
        """);

    assertEquals("", getVariable("s1"));
    assertEquals("hELLO wORLD 123!", getVariable("s2"));
    assertEquals("éCoLe", getVariable("s3"));

    assertEquals("01      012     0123    01234", getVariable("e1"));
    assertEquals("01  012 0123    01234", getVariable("e2"));
    assertEquals("a   b\nc   d\r\ne   f", getVariable("e3"));
    assertEquals("ab", getVariable("e4"));
    assertEquals("ab", getVariable("e5"));
    assertEquals("a   b", getVariable("e6"));
    assertEquals("", getVariable("e7"));

    assertThrows(IllegalArgumentException.class, () -> execute("'a'.swapcase(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a\\tb'.expandtabs('4')"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a\\tb'.expandtabs(bad=4)"));
  }

  @Test
  public void additionalCharacterPredicates() throws Exception {
    execute(
        """
        asc1 = ''.isascii()
        asc2 = 'abc123! \\n\\u007f'.isascii()
        asc3 = '\\u0080'.isascii()
        asc4 = 'café'.isascii()

        dec1 = ''.isdecimal()
        dec2 = '123'.isdecimal()
        dec3 = '\\u0660\\u0661\\u0662'.isdecimal()
        dec4 = '\\u00b2'.isdecimal()
        dec5 = '\\u00bd'.isdecimal()
        dec6 = '12a'.isdecimal()

        num1 = ''.isnumeric()
        num2 = '123'.isnumeric()
        num3 = '\\u0660\\u0661\\u0662'.isnumeric()
        num4 = '\\u00b2'.isnumeric()
        num5 = '\\u00bd'.isnumeric()
        num6 = '\\u2163'.isnumeric()
        num7 = 'A'.isnumeric()

        tit1 = ''.istitle()
        tit2 = 'Hello World'.istitle()
        tit3 = 'Hello world'.istitle()
        tit4 = 'HELLO'.istitle()
        tit5 = '123'.istitle()
        tit6 = '123Abc'.istitle()
        tit7 = "They'Re Bill'S".istitle()
        tit8 = 'Foo_Bar'.istitle()
        tit9 = 'A'.istitle()
        tit10 = 'a'.istitle()

        pr1 = ''.isprintable()
        pr2 = 'abc 123!'.isprintable()
        pr3 = ' '.isprintable()
        pr4 = 'café'.isprintable()
        pr5 = '\\t'.isprintable()
        pr6 = '\\n'.isprintable()
        pr7 = '\\u0000'.isprintable()
        pr8 = '\\u00a0'.isprintable()
        """);

    assertEquals(true, getVariable("asc1"));
    assertEquals(true, getVariable("asc2"));
    assertEquals(false, getVariable("asc3"));
    assertEquals(false, getVariable("asc4"));

    assertEquals(false, getVariable("dec1"));
    assertEquals(true, getVariable("dec2"));
    assertEquals(true, getVariable("dec3"));
    assertEquals(false, getVariable("dec4"));
    assertEquals(false, getVariable("dec5"));
    assertEquals(false, getVariable("dec6"));

    assertEquals(false, getVariable("num1"));
    assertEquals(true, getVariable("num2"));
    assertEquals(true, getVariable("num3"));
    assertEquals(true, getVariable("num4"));
    assertEquals(true, getVariable("num5"));
    assertEquals(true, getVariable("num6"));
    assertEquals(false, getVariable("num7"));

    assertEquals(false, getVariable("tit1"));
    assertEquals(true, getVariable("tit2"));
    assertEquals(false, getVariable("tit3"));
    assertEquals(false, getVariable("tit4"));
    assertEquals(false, getVariable("tit5"));
    assertEquals(true, getVariable("tit6"));
    assertEquals(true, getVariable("tit7"));
    assertEquals(true, getVariable("tit8"));
    assertEquals(true, getVariable("tit9"));
    assertEquals(false, getVariable("tit10"));

    assertEquals(true, getVariable("pr1"));
    assertEquals(true, getVariable("pr2"));
    assertEquals(true, getVariable("pr3"));
    assertEquals(true, getVariable("pr4"));
    assertEquals(false, getVariable("pr5"));
    assertEquals(false, getVariable("pr6"));
    assertEquals(false, getVariable("pr7"));
    assertEquals(false, getVariable("pr8"));

    assertThrows(IllegalArgumentException.class, () -> execute("'a'.isascii(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'1'.isdecimal(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'1'.isnumeric(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'A'.istitle(1)"));
    assertThrows(IllegalArgumentException.class, () -> execute("'a'.isprintable(1)"));
  }

  @Test
  public void fstringFormatSpecs() throws Exception {
    execute(
        """
        s = 'hi'
        word = 'hello'
        n = 42
        neg = -42
        big = 1000000
        x = 3.14159
        pct = 0.256
        js = JavaString('hi')

        f1 = f'{s:<5}|{s:>5}|{s:^5}|{s:*^6}'
        f2 = f'{s:5}|{n:5}|{word:.3}|{big:,}|{n:05}'
        f3 = f'{10:b}|{10:08b}|{10:#b}|{8:#o}|{255:#x}|{255:#X}|{65535:_x}'
        f4 = f'{neg:0=8d}|{n:+08d}|{big:_d}|{65:c}'
        f5 = f'{x:.2f}|{x:.2F}|{pct:.1%}|{n:.2f}|{1234.5:e}'
        f6 = f'{js:>5}'
        """);

    assertEquals("hi   |   hi| hi  |**hi**", getVariable("f1"));
    assertEquals("hi   |   42|hel|1,000,000|00042", getVariable("f2"));
    assertEquals("1010|00001010|0b1010|0o10|0xff|0XFF|ffff", getVariable("f3"));
    assertEquals("-0000042|+0000042|1_000_000|A", getVariable("f4"));
    assertEquals("3.14|3.14|25.6%|42.00|1.234500e+03", getVariable("f5"));
    assertEquals("   hi", getVariable("f6"));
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
