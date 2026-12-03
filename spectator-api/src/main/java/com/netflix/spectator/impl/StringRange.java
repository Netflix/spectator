/*
 * Copyright 2014-2026 Netflix, Inc.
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
package com.netflix.spectator.impl;

import java.util.Objects;

/**
 * Range of strings with an inclusive lower bound and exclusive upper bound, using
 * {@link String#compareTo(String)} order.
 *
 * <p><b>This class is an internal implementation detail only intended for use within
 * spectator. It is subject to change without notice.</b></p>
 */
public final class StringRange {

  private final String lower;
  private final String upper;

  /**
   * Create a new instance.
   *
   * @param lower
   *     Inclusive lower bound.
   * @param upper
   *     Exclusive upper bound. Must be greater than the lower bound.
   */
  public StringRange(String lower, String upper) {
    this.lower = Preconditions.checkNotNull(lower, "lower");
    this.upper = Preconditions.checkNotNull(upper, "upper");
    Preconditions.checkArg(lower.compareTo(upper) < 0, "lower must be less than upper");
  }

  /** Inclusive lower bound of the range. */
  public String lower() {
    return lower;
  }

  /** Exclusive upper bound of the range. */
  public String upper() {
    return upper;
  }

  /** Returns true if the value is within the range. */
  public boolean contains(String value) {
    return lower.compareTo(value) <= 0 && value.compareTo(upper) < 0;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (!(o instanceof StringRange)) return false;
    StringRange other = (StringRange) o;
    return lower.equals(other.lower) && upper.equals(other.upper);
  }

  @Override
  public int hashCode() {
    return Objects.hash(lower, upper);
  }

  @Override
  public String toString() {
    return "[" + lower + ", " + upper + ")";
  }
}
