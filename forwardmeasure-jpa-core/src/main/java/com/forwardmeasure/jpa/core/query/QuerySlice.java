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

import jakarta.persistence.TypedQuery;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** A page of an ordered query and its last row's continuation when more rows follow. */
public record QuerySlice<T, K>(List<T> items, K next) {
  public QuerySlice {
    items = List.copyOf(items);
  }

  /**
   * Read one ordered selection and check its following row in the same database snapshot. Only rows
   * in the page are projected. At the largest positive int size, the extra row cannot fit in JPA's
   * int result limit, so the stream supplies the lookahead.
   */
  public static <R, T, K> QuerySlice<T, K> read(
      TypedQuery<R> selection, int limit, Function<R, T> item, Function<R, K> continuation) {
    if (limit < 1) throw new IllegalArgumentException("limit must be at least 1");
    if (limit < Integer.MAX_VALUE) selection.setMaxResults(limit + 1);
    try (var stream = selection.getResultStream()) {
      return collect(stream.iterator(), limit, item, continuation);
    }
  }

  static <R, T, K> QuerySlice<T, K> collect(
      Iterator<R> rows, int limit, Function<R, T> item, Function<R, K> continuation) {
    List<T> items = new ArrayList<>();
    R last = null;
    while (items.size() < limit && rows.hasNext()) {
      last = rows.next();
      items.add(item.apply(last));
    }
    return new QuerySlice<>(
        items,
        rows.hasNext() ? Objects.requireNonNull(continuation.apply(last), "continuation") : null);
  }
}
