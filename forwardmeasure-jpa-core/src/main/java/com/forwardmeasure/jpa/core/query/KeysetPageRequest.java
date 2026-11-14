/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.jpa.core.query;

import java.util.List;

/**
 * A page of a list read by its keys instead of by offset: the rows that sort after the {@code
 * after} key (or after the {@code afterRow} row), {@code limit} at most.
 *
 * <p>{@code sort} names the attributes the list is ordered by, each a non-null column (a dotted
 * path through associations is allowed). The entity's identifier is appended as the final,
 * ascending tiebreak unless {@code sort} already ends with it, so the order is total. {@code after}
 * is the previous page's {@link KeysetPage#next()}, one value per sort attribute including the
 * identifier; {@code afterRow} is the previous page's {@link KeysetPage#nextRow()}. Both are null
 * for the first page.
 */
public record KeysetPageRequest(
    List<SortOrder> sort, List<String> after, String afterRow, int limit) {

  public KeysetPageRequest {
    if (limit < 1 || limit > PageRequest.MAXIMUM_LIMIT) {
      throw new IllegalArgumentException(
          "limit must be between 1 and " + PageRequest.MAXIMUM_LIMIT);
    }
    if (after != null && afterRow != null) {
      throw new IllegalArgumentException("A page resumes after a key or after a row, not both");
    }
    sort = sort == null ? List.of() : List.copyOf(sort);
    after = after == null ? null : List.copyOf(after);
  }

  /** The page after this key: the previous page's {@link KeysetPage#next()}, or null. */
  public KeysetPageRequest(List<SortOrder> sort, List<String> after, int limit) {
    this(sort, after, null, limit);
  }

  /** The first page, in this order. */
  public static KeysetPageRequest first(List<SortOrder> sort, int limit) {
    return new KeysetPageRequest(sort, null, null, limit);
  }

  /**
   * The page after the row with this identifier (the previous page's {@link KeysetPage#nextRow()},
   * or null for the first page), wherever that row now sorts. For a list sorted by long text, whose
   * key would not fit in a cursor: the cursor carries only the identifier, and the row supplies its
   * sort values. The row must still exist, whether or not the list's specification still selects it
   * (a soft-deleted row still anchors the next page).
   */
  public static KeysetPageRequest afterRow(List<SortOrder> sort, String identifier, int limit) {
    return new KeysetPageRequest(sort, null, identifier, limit);
  }
}
