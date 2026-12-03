/*
 * Copyright 2014-2022 Netflix, Inc.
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
package com.netflix.spectator.impl.matcher;

import com.netflix.spectator.impl.AsciiSet;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Matcher that does a negative lookahead. If the sub-matcher matches, then it will return
 * no match, otherwise it will return the starting the position.
 */
final class NegativeLookaheadMatcher implements Matcher, Serializable {

  private static final long serialVersionUID = 1L;

  /**
   * Maximum number of characters for a negative lookahead that will be inlined. Each
   * character adds a level of nesting to the rewritten pattern, so long lookaheads could
   * overflow the stack when processing the matcher or exceed the nesting limits of other
   * regex engines.
   */
  private static final int MAX_INLINE_LOOKAHEAD_LENGTH = 100;

  /**
   * Maximum number of alternatives an inlined lookahead may expand to. Alternatives can be
   * empty, so this is limited separately from the total length.
   */
  private static final int MAX_INLINE_LOOKAHEAD_ALTERNATIVES = 512;

  /**
   * Maximum total characters across the expanded alternatives of an inlined lookahead. The
   * rewritten pattern grows with the total length, not just the longest alternative.
   */
  private static final int MAX_INLINE_LOOKAHEAD_TOTAL_LENGTH = 512;

  private final Matcher matcher;

  /** Create a new instance. */
  NegativeLookaheadMatcher(Matcher matcher) {
    this.matcher = matcher;
  }

  Matcher matcher() {
    return matcher;
  }

  /**
   * Replaces a trailing lookahead with a match for the first differing character or the
   * end of the string. Returns null if the lookahead cannot be expanded within the limits.
   */
  Matcher complement() {
    List<Matcher> branches = PatternUtils.expandOrClauses(matcher, MAX_INLINE_LOOKAHEAD_ALTERNATIVES);
    if (branches == null) {
      return null;
    }
    List<List<CharClassMatcher>> alternatives = new ArrayList<>(branches.size());
    int total = 0;
    for (Matcher branch : branches) {
      List<CharClassMatcher> classes = new ArrayList<>();
      if (!charClasses(branch, classes) || classes.size() > MAX_INLINE_LOOKAHEAD_LENGTH) {
        return null;
      }
      total += classes.size();
      if (total > MAX_INLINE_LOOKAHEAD_TOTAL_LENGTH) {
        return null;
      }
      alternatives.add(classes);
    }
    return complement(alternatives, 0);
  }

  /** Complements the suffixes at this depth, pruning any branch with a terminal prefix. */
  private static Matcher complement(List<List<CharClassMatcher>> alternatives, int depth) {
    Map<CharClassMatcher, List<List<CharClassMatcher>>> children = new LinkedHashMap<>();
    CharClassMatcher union = new CharClassMatcher(AsciiSet.none());
    for (List<CharClassMatcher> word : alternatives) {
      if (word.size() == depth) {
        return FalseMatcher.INSTANCE;
      }
      CharClassMatcher cls = word.get(depth);
      if (!children.containsKey(cls)) {
        // Different edges must be disjoint, including after ignoring the case. Overlapping
        // classes would require intersecting their suffixes, rather than a simple tree.
        if (CharSet.of(union).overlaps(CharSet.of(cls))
            || CharSet.of(union.withIgnoreCase()).overlaps(CharSet.of(cls.withIgnoreCase()))) {
          return null;
        }
        children.put(cls, new ArrayList<>());
        union = new CharClassMatcher(union.set().union(cls.set()),
            union.foldedSet().union(cls.foldedSet()), false,
            union.nonAscii().union(cls.nonAscii()));
      }
      children.get(cls).add(word);
    }
    List<Matcher> branches = new ArrayList<>();
    branches.add(EndMatcher.INSTANCE);
    // Fold before inverting, so ignoring the case later excludes both 'a' and 'A'.
    CharClassMatcher mismatch = new CharClassMatcher(union.set().invert(),
        union.foldedSet().invert(), false, union.nonAscii().invert());
    if (!mismatch.isEmpty()) {
      branches.add(mismatch);
    }
    for (Map.Entry<CharClassMatcher, List<List<CharClassMatcher>>> entry : children.entrySet()) {
      Matcher tail = complement(entry.getValue(), depth + 1);
      if (tail == null) {
        return null;
      }
      if (!(tail instanceof FalseMatcher)) {
        branches.add(SeqMatcher.create(entry.getKey(), tail));
      }
    }
    return OrMatcher.create(branches);
  }

  /**
   * Adds a class for each code point in a sequence. Returns false for other matchers.
   * Classes include both cases when ignoring case, and keep the folded set for later use.
   */
  private static boolean charClasses(Matcher matcher, List<CharClassMatcher> classes) {
    if (matcher instanceof CharSeqMatcher) {
      CharSeqMatcher m = matcher.as();
      String pattern = m.pattern();
      for (int i = 0; i < pattern.length(); i = pattern.offsetByCodePoints(i, 1)) {
        int cp = pattern.codePointAt(i);
        AsciiSet set = cp < 128
            ? AsciiSet.fromPattern(Character.toString((char) cp))
            : AsciiSet.none();
        classes.add(new CharClassMatcher(
            m.isIgnoreCase() ? CharClassMatcher.withOtherCase(set) : set,
            CharClassMatcher.withOtherCase(set), false, CodePointRanges.of(cp)));
      }
      return true;
    } else if (matcher instanceof CharClassMatcher) {
      CharClassMatcher m = matcher.as();
      classes.add(m.isIgnoreCase()
          ? new CharClassMatcher(m.foldedSet(), m.foldedSet(), false, m.nonAscii())
          : m);
      return true;
    } else if (matcher instanceof AnyMatcher) {
      classes.add(new CharClassMatcher(AsciiSet.all(), AsciiSet.all(), false, CodePointRanges.ALL));
      return true;
    } else if (matcher instanceof TrueMatcher) {
      return true;
    } else if (matcher instanceof SeqMatcher) {
      for (Matcher m : matcher.<SeqMatcher>as().matchers()) {
        if (!charClasses(m, classes)) {
          return false;
        }
      }
      return true;
    } else {
      return false;
    }
  }

  @Override
  public int matches(String str, int start, int length) {
    int pos = matcher.matches(str, start, length);
    return (pos >= 0) ? Constants.NO_MATCH : start;
  }

  @Override
  public int minLength() {
    return 0;
  }

  @Override
  public Matcher rewrite(Function<Matcher, Matcher> f) {
    Matcher m = matcher.rewrite(f);
    return f.apply(m == matcher ? this : new NegativeLookaheadMatcher(m));
  }

  @Override
  public Matcher rewriteEnd(Function<Matcher, Matcher> f) {
    Matcher m = matcher.rewriteEnd(f);
    return f.apply(m == matcher ? this : new NegativeLookaheadMatcher(m));
  }

  @Override
  public String toString() {
    return "(?!" + matcher + ")";
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    NegativeLookaheadMatcher that = (NegativeLookaheadMatcher) o;
    return Objects.equals(matcher, that.matcher);
  }

  @Override
  public int hashCode() {
    int result = 1;
    result = 31 * result + matcher.hashCode();
    return result;
  }
}
