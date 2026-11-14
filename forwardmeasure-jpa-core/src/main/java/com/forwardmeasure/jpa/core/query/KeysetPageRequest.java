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
 * after} key, {@code limit} at most.
 *
 * <p>{@code sort} names the attributes the list is ordered by, each a non-null column (a dotted
 * path through associations is allowed). The entity's identifier is appended as the final,
 * ascending tiebreak unless {@code sort} already ends with it, so the order is total. {@code after}
 * is the previous page's {@link KeysetPage#next()}, one value per sort attribute including the
 * identifier, or null for the first page.
 */
public record KeysetPageRequest(List<SortOrder> sort, List<String> after, int limit) {

  public KeysetPageRequest {
    if (limit < 1 || limit > PageRequest.MAXIMUM_LIMIT) {
      throw new IllegalArgumentException(
          "limit must be between 1 and " + PageRequest.MAXIMUM_LIMIT);
    }
    sort = sort == null ? List.of() : List.copyOf(sort);
    after = after == null ? null : List.copyOf(after);
  }

  /** The first page, in this order. */
  public static KeysetPageRequest first(List<SortOrder> sort, int limit) {
    return new KeysetPageRequest(sort, null, limit);
  }
}
