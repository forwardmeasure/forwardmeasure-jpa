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
import java.util.Objects;

/**
 * One page of a keyset-paged list. {@code next} is the last row's key (its sort values, the
 * identifier last, as strings) when another page follows, and null on the last page: pass it as the
 * next request's {@code after}.
 */
public record KeysetPage<T>(List<T> items, List<String> next) {

  public KeysetPage {
    items = List.copyOf(Objects.requireNonNull(items, "items"));
    next = next == null ? null : List.copyOf(next);
  }

  public boolean hasNext() {
    return next != null;
  }

  /**
   * The identifier of this page's last row when another page follows, null on the last page: for
   * {@link KeysetPageRequest#afterRow}.
   */
  public String nextRow() {
    return next == null ? null : next.get(next.size() - 1);
  }
}
