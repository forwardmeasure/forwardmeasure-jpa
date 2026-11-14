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

/**
 * A cursor or a page key that is not one this list issued: malformed, for another list or filter
 * set, or with values that do not fit the list's sort attributes. A REST layer answers it as a 400
 * Problem with a violation on its cursor parameter.
 */
public final class InvalidKeysetCursorException extends IllegalArgumentException {

  public InvalidKeysetCursorException(String message) {
    super(message);
  }

  public InvalidKeysetCursorException(String message, Throwable cause) {
    super(message, cause);
  }
}
