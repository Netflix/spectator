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

import nl.jqno.equalsverifier.EqualsVerifier;
import nl.jqno.equalsverifier.Warning;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class StringRangeTest {

  @Test
  public void contains() {
    StringRange range = new StringRange("cass_i", "cass_p");
    Assertions.assertTrue(range.contains("cass_i"));
    Assertions.assertTrue(range.contains("cass_ozzz"));
    Assertions.assertFalse(range.contains("cass_"));
    Assertions.assertFalse(range.contains("cass_p"));
    Assertions.assertFalse(range.contains("cass_pa"));
  }

  @Test
  public void invalidBounds() {
    Assertions.assertThrows(IllegalArgumentException.class, () -> new StringRange("b", "a"));
    Assertions.assertThrows(IllegalArgumentException.class, () -> new StringRange("a", "a"));
    Assertions.assertThrows(NullPointerException.class, () -> new StringRange(null, "a"));
    Assertions.assertThrows(NullPointerException.class, () -> new StringRange("a", null));
  }

  @Test
  public void string() {
    Assertions.assertEquals("[cass_i, cass_p)", new StringRange("cass_i", "cass_p").toString());
  }

  @Test
  public void equalsContract() {
    EqualsVerifier
        .forClass(StringRange.class)
        .suppress(Warning.NULL_FIELDS)
        .verify();
  }
}
