/*
 * Copyright 2014-2024 Netflix, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.netflix.spectator.atlas.impl;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class ParserTest {

  private static String zeroPad(int i) {
    StringBuilder builder = new StringBuilder();
    Parser.zeroPad(Integer.toHexString(i), builder);
    return builder.toString();
  }

  @Test
  public void escape() {
    for (char i = 0; i < Short.MAX_VALUE; ++i) {
      String str = Character.toString(i);
      final String expected;
      if ("(".equals(str)) {
        // A standalone parenthesis is structural and is always escaped when used as a value.
        expected = "\\u0028";
      } else if (")".equals(str)) {
        expected = "\\u0029";
      } else {
        // A single char is at the edge, so chars that trim removes (<= ' ') are escaped too
        expected = Parser.isSpecial(i) || i <= ' ' ? "\\u" + zeroPad(i) : str;
      }
      Assertions.assertEquals(expected, Parser.escape(str));
    }
  }

  @Test
  public void unescape() {
    for (char i = 0; i < Short.MAX_VALUE; ++i) {
      String str = Character.toString(i);
      String escaped = "\\u" + zeroPad(i);
      Assertions.assertEquals(str, Parser.unescape(escaped));
    }
  }

  @Test
  public void unescapeTooShort() {
    String str = "foo\\u000";
    Assertions.assertEquals(str, Parser.unescape(str));
  }

  @Test
  public void unescapeUnknownType() {
    String str = "foo\\x0000";
    Assertions.assertEquals(str, Parser.unescape(str));
  }

  @Test
  public void unescapeInvalid() {
    String str = "foo\\uzyff";
    Assertions.assertEquals(str, Parser.unescape(str));
  }

  private void assertRoundTrip(String value) {
    Assertions.assertEquals(value, Parser.unescape(Parser.escape(value)));
  }

  @Test
  public void escapeBackslashBeginningUnicodeEscape() {
    // A value literally containing "\\u002c" must have its backslash escaped so unescape does
    // not decode it back into a comma. Cover the escape both mid-string and at the end.
    Assertions.assertEquals("a\\u005cu002cb", Parser.escape("a\\u002cb"));
    Assertions.assertEquals("x\\u005cu002c", Parser.escape("x\\u002c"));
    assertRoundTrip("a\\u002cb");
    assertRoundTrip("\\u002c");
  }

  @Test
  public void escapeControlCharsAtEdges() {
    // String.trim removes every char <= ' ' at the edges when the expression is read, so
    // control characters that are not whitespace for Java must be escaped there.
    Assertions.assertEquals("\\u0001foo", Parser.escape("\u0001foo"));
    Assertions.assertEquals("foo\\u0001", Parser.escape("foo\u0001"));
    Assertions.assertEquals("\\u0001\\u0002foo\\u001f\\u0000", Parser.escape("\u0001\u0002foo\u001f\u0000"));
    Assertions.assertEquals("\\u0001\\u0002", Parser.escape("\u0001\u0002"));
    // In the middle they are kept
    Assertions.assertEquals("a\u0001b", Parser.escape("a\u0001b"));
    // The whole leading/trailing run of edge chars is escaped (as Atlas does), so a control
    // char next to a space at the edge is escaped even though the escaped space now shields it
    Assertions.assertEquals("\\u0020\\u0001a", Parser.escape(" \u0001a"));
    for (String v : new String[] {"\u0001foo", "foo\u0001", "\u0001", "\u0001 \u0002", "a\u0001b",
        "\u0000\u001f x \u0001"}) {
      assertRoundTrip(v);
      // Reading the expression back keeps the value
      Query q = Parser.parseQuery("k," + Parser.escape(v) + ",:eq");
      Assertions.assertEquals(new Query.Equal("k", v), q);
    }
  }

  @Test
  public void escapeUnicodeSpaceWithControlCharAtEdge() {
    // U+2003 is whitespace for Java but is not removed by trim; a control char next to it
    // at the edge is.
    Assertions.assertEquals("\\u2003\\u0001a", Parser.escape("\u2003\u0001a"));
    Assertions.assertEquals("a\\u0001\\u2003", Parser.escape("a\u0001\u2003"));
    assertRoundTrip("\u2003\u0001a");
    Assertions.assertEquals(new Query.Equal("k", "\u2003\u0001a"),
        Parser.parseQuery("k," + Parser.escape("\u2003\u0001a") + ",:eq"));
  }

  @Test
  public void escapeControlCharsAtEdgesInInListAndKey() {
    String a = "\u0001a";
    String b = "b\u0002";
    String in = "k,(," + Parser.escape(a) + "," + Parser.escape(b) + ",),:in";
    Assertions.assertEquals(new Query.In("k", new java.util.HashSet<>(java.util.Arrays.asList(a, b))),
        Parser.parseQuery(in));

    String key = "\u0001key\u0003";
    Assertions.assertEquals(new Query.Equal(key, "v"),
        Parser.parseQuery(Parser.escape(key) + ",v,:eq"));
  }

  @Test
  public void escapeBackslashNotBeginningUnicodeEscape() {
    // Backslashes that do not begin a unicode escape are left readable (e.g. regex-style "\\d").
    Assertions.assertEquals("\\d", Parser.escape("\\d"));
    assertRoundTrip("\\d");
    assertRoundTrip("C:\\users\\foo");
  }

  @Test
  public void escapeBackslashAdjacentToSpecialChar() {
    // A literal backslash immediately before a character that escape() renders as a \\uXXXX
    // sequence (here the comma -> \\u002c) must stay a literal backslash and round-trip; it
    // must not be merged with the following escape when unescaping.
    Assertions.assertEquals("\\\\u002c", Parser.escape("\\,"));
    assertRoundTrip("\\,");
  }

  @Test
  public void escapeIncompleteUnicodeEscape() {
    // Trailing or non-hex sequences are not unicode escapes: escape() leaves them unchanged
    // (so this also pins the length boundary, e.g. "\\u002" has too few chars) and they
    // round-trip.
    for (String v : new String[] {"foo\\u", "foo\\u00", "foo\\u002", "foo\\uzzzz"}) {
      Assertions.assertEquals(v, Parser.escape(v));
      assertRoundTrip(v);
    }
  }

  @Test
  public void escapeRoundTripSpecialChars() {
    assertRoundTrip("a,b");
    assertRoundTrip("a:b");
    assertRoundTrip("a b");
    assertRoundTrip("(");
    assertRoundTrip(")");
  }

  @Test
  public void escapeSupplementaryCodePoint() {
    // Characters above the BMP are not special, so escape() passes them through unchanged
    // (they are never routed through escapeCodePoint) and they round-trip via unescape. This
    // is why the surrogate-pair handling needed in the Atlas Strings escaper is not required
    // here.
    String emoji = "a😀b"; // U+1F600
    Assertions.assertEquals(emoji, Parser.escape(emoji));
    assertRoundTrip(emoji);
    // Adjacent to a special character that does get escaped.
    assertRoundTrip("a😀,b");
  }

  @Test
  public void unescapeSupplementaryCodePoint() {
    // An above-BMP character encoded as a surrogate pair of \\uXXXX escapes (the form produced
    // by the Atlas Strings escaper) must unescape back to the original code point.
    Assertions.assertEquals("😀", Parser.unescape("\\ud83d\\ude00")); // U+1F600
    Assertions.assertEquals("a😀b", Parser.unescape("a\\ud83d\\ude00b"));
  }
}
