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
package com.forwardmeasure.jpa.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * A body of ours is written and read through the model generated from its specification, so main
 * code never spells the member names of its JSON. Each file that does spell member names is listed
 * in {@code hand-spelled-json.tsv} with every name it spells and why it may: the shape is another
 * specification's, an author's, a digest's or a log line's. A file not listed, a name not listed,
 * and an entry that no longer applies each fail.
 *
 * <p>An entry of kind {@code open} is a body of ours that is not yet converted. Nothing may be
 * added to that kind; converting the file removes its entry.
 */
class HandSpelledJsonTest {
  private static final Set<String> KINDS =
      Set.of("external", "author", "digest", "log", "open", "open-parked");

  /** A call that names a member of a JSON tree, generator or body held as a map. */
  private static final Pattern MEMBER =
      Pattern.compile(
          "\\.\\s*(?:put|set|putObject|putArray|putNull|putPOJO|withObject|withArray|withObjectProperty"
              + "|withArrayProperty|path|get|required|at|has|hasNonNull|remove|findValue"
              + "|write\\w*Field\\w*|write(?:FieldName|Name))\\(\\s*\"([\\w$@/][^\"\\\\\\s]*)\"");

  /** A member name within JSON written as text. */
  private static final Pattern TEXT = Pattern.compile("\\\\\"([\\w$.-]+)\\\\\"\\s*:");

  /** A stream read by its member names, and the names it is compared with. */
  private static final Pattern STREAMED = Pattern.compile("\\bgetCurrentName\\(|\\bcurrentName\\(");

  private static final Pattern CASE =
      Pattern.compile("(?:\\bcase\\s|,)\\s*\"([\\w$.]+)\"(?=\\s*(?:->|:|,))");
  private static final Pattern COMPARED =
      Pattern.compile("\\.equals\\(\\s*\"([\\w$.]+)\"|\"([\\w$.]+)\"\\s*\\.equals\\(");

  private static final Pattern BLOCK = Pattern.compile("\"\"\"(.*?)\"\"\"", Pattern.DOTALL);
  private static final Pattern BLOCK_MEMBER = Pattern.compile("\"([\\w$.-]+)\"\\s*:");
  private static final Pattern MAP = Pattern.compile("\\bMap\\s*\\.\\s*(?:of|entry)\\(");
  private static final Pattern JSON =
      Pattern.compile(
          "\\b(?:JsonNode|ObjectNode|ArrayNode|JsonNodeFactory|ObjectMapper|JsonMapper|JsonGenerator"
              + "|JsonParser|JsonObject|JsonElement)\\b|\\bMap<String,\\s*(?:Object|\\?|JsonNode)>");

  /** A member name held in a constant, and a reference to one. */
  private static final Pattern CONSTANT =
      Pattern.compile("\\bString\\s+([A-Z][A-Z0-9_]*)\\s*=\\s*\"([a-z_$][\\w$]*)\"\\s*;");

  private static final Pattern REFERENCE =
      Pattern.compile("(?<=[(,\\s])(?:([A-Z]\\w*)\\s*\\.\\s*)?([A-Z][A-Z0-9_]*)(?=\\s*[,)])");

  /** Comments go; literals stay as they are, so that "//" within one starts no comment. */
  private static final Pattern COMMENT =
      Pattern.compile(
          "(\"\"\".*?\"\"\"|\"[^\"\\\\\\n"
              + "]*+(?:\\\\.[^\"\\\\\\n"
              + "]*+)*+\"|'[^'\\\\\\n"
              + "]*+(?:\\\\.[^'\\\\\\n"
              + "]*+)*+')|//[^\\n"
              + "]*|/\\*.*?\\*/",
          Pattern.DOTALL);

  private record Allowed(String kind, Set<String> names, String reason) {}

  @Test
  void mainCodeSpellsNoMemberNamesOfItsOwnContracts() throws IOException {
    Map<String, Allowed> allowed = allowed();
    Map<String, Set<String>> spelled = spelled(root());
    var problems = new ArrayList<String>();
    spelled.forEach(
        (file, names) -> {
          Allowed entry = allowed.get(file);
          if (entry == null)
            problems.add(
                file
                    + " spells JSON member names "
                    + names
                    + ": use the model generated from the body's specification");
          else if (!entry.names().equals(names)) {
            var added = new TreeSet<>(names);
            added.removeAll(entry.names());
            var gone = new TreeSet<>(entry.names());
            gone.removeAll(names);
            problems.add(file + " differs from its entry: added " + added + ", gone " + gone);
          }
        });
    for (String file : allowed.keySet())
      if (!spelled.containsKey(file))
        problems.add(file + " spells no member names any more: remove its entry");
    assertEquals(List.of(), problems);
  }

  @Test
  void theScanSeesEveryWayOfSpellingAMember() {
    String quote = "\"";
    assertEquals(Set.of("a"), names("ObjectNode n; n\n  .put(" + quote + "a" + quote + ", 1);"));
    assertEquals(Set.of("a"), names("JsonNode n; n.path(" + quote + "a" + quote + ");"));
    assertEquals(Set.of("a"), names("String s = " + quote + "{\\\"a\\\": 1}" + quote + ";"));
    assertEquals(
        Set.of("a"),
        names(
            "String s = "
                + quote.repeat(3)
                + "\n{"
                + quote
                + "a"
                + quote
                + ": 1}"
                + quote.repeat(3)));
    assertEquals(
        Set.of("a", "b"),
        names("ObjectMapper m; m.write(Map.of(\"a\", f(\"x\", \"y\"), \"b\", Map.of()));"));
    assertEquals(
        Set.of("a", "b", "c"),
        names("switch (p.currentName()) { case \"a\", \"b\" -> x(); } if (n.equals(\"c\")) y();"));
    assertEquals(
        Set.of("a", "b"),
        names(
            "JsonNode n; n.path(A); Map.of(Other.B, 1);",
            "Own",
            Map.of("Own.A", "a", "Other.B", "b", "Other.A", "c")),
        "Named by a constant");
    assertEquals(Set.of(), names("switch (code) { case \"a\" -> x(); }"), "Not a stream");
    assertEquals(Set.of(), names("ObjectNode n; // n.put(\"a\", 1)\n/* n.put(\"a\", 1) */"));
    assertEquals(Set.of(), names("Map<String, String> m; m.put(\"a\", \"b\");"), "Not JSON");
  }

  private static Map<String, Set<String>> spelled(Path root) throws IOException {
    var found = new TreeMap<String, Set<String>>();
    var sources = new TreeMap<Path, String>();
    try (var files = Files.walk(root)) {
      for (Path file : files.filter(HandSpelledJsonTest::mainSource).toList())
        sources.put(file, Files.readString(file));
    }
    var constants = new TreeMap<String, String>();
    sources.forEach(
        (file, source) -> {
          for (Matcher m = CONSTANT.matcher(source); m.find(); )
            constants.put(type(file) + "." + m.group(1), m.group(2));
        });
    sources.forEach(
        (file, source) -> {
          Set<String> names = names(source, type(file), constants);
          if (!names.isEmpty())
            found.put(root.relativize(file).toString().replace('\\', '/'), names);
        });
    assertTrue(!found.isEmpty(), "The scan found no source: is " + root + " the repository?");
    return found;
  }

  private static boolean mainSource(Path file) {
    String path = file.toString().replace('\\', '/');
    return path.endsWith(".java")
        && path.contains("/src/main/")
        && !path.contains("/target/")
        && !path.contains("/node_modules/");
  }

  private static String type(Path file) {
    return file.getFileName().toString().replace(".java", "");
  }

  private static Set<String> names(String source) {
    return names(source, "", Map.of());
  }

  /** The names {@code source} spells; a constant counts where it is used, as its text would. */
  private static Set<String> names(String source, String type, Map<String, String> constants) {
    String text =
        COMMENT
            .matcher(source)
            .replaceAll(m -> m.group(1) == null ? " " : Matcher.quoteReplacement(m.group(1)));
    String code =
        REFERENCE
            .matcher(text)
            .replaceAll(
                m -> {
                  String value =
                      constants.get((m.group(1) == null ? type : m.group(1)) + "." + m.group(2));
                  return Matcher.quoteReplacement(value == null ? m.group() : '"' + value + '"');
                });
    var names = new TreeSet<String>();
    add(TEXT, code, names);
    for (Matcher block = BLOCK.matcher(code); block.find(); )
      add(BLOCK_MEMBER, block.group(1), names);
    if (JSON.matcher(code).find()) {
      add(MEMBER, code, names);
      for (Matcher map = MAP.matcher(code); map.find(); ) keys(code, map.end(), names);
    }
    if (STREAMED.matcher(code).find()) {
      for (Matcher m = Pattern.compile("\\bcase\\s[^;{]*?(?:->|:)").matcher(code); m.find(); )
        add(CASE, m.group(), names);
      for (Matcher m = COMPARED.matcher(code); m.find(); )
        names.add(m.group(1) != null ? m.group(1) : m.group(2));
    }
    return names;
  }

  private static void add(Pattern pattern, String code, Set<String> names) {
    for (Matcher m = pattern.matcher(code); m.find(); ) names.add(m.group(1));
  }

  /** The literal keys of the Map.of whose arguments start at {@code from}: every other one. */
  private static void keys(String code, int from, Set<String> names) {
    int depth = 0;
    int argument = 0;
    boolean start = true;
    for (int i = from; i < code.length(); i++) {
      char c = code.charAt(i);
      if (Character.isWhitespace(c)) continue;
      if (c == '"' || c == '\'') {
        int end = i + 1;
        while (end < code.length() && code.charAt(end) != c)
          end += code.charAt(end) == '\\' ? 2 : 1;
        if (c == '"' && start && depth == 0 && argument % 2 == 0)
          names.add(code.substring(i + 1, Math.min(end, code.length())));
        i = end;
      } else if (c == '(' || c == '{' || c == '[') depth++;
      else if (c == ')' || c == '}' || c == ']') {
        if (depth-- == 0) return;
      } else if (c == ',' && depth == 0) {
        argument++;
        start = true;
        continue;
      }
      start = false;
    }
  }

  private static Map<String, Allowed> allowed() throws IOException {
    var entries = new TreeMap<String, Allowed>();
    try (var list = HandSpelledJsonTest.class.getResourceAsStream("/hand-spelled-json.tsv")) {
      for (String line : new String(list.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
        if (line.isBlank() || line.startsWith("#")) continue;
        String[] cells = line.split("\t", -1);
        assertEquals(4, cells.length, "file, kind, names, reason: " + line);
        assertTrue(KINDS.contains(cells[1]), "Unknown kind: " + line);
        assertTrue(cells[3].length() > 15, "An entry needs its own reason: " + line);
        var names =
            java.util.Arrays.stream(cells[2].split(" "))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(null, entries.put(cells[0], new Allowed(cells[1], names, cells[3])), line);
      }
    }
    return entries;
  }

  private static Path root() {
    Path directory = Path.of("").toAbsolutePath();
    while (!Files.exists(directory.resolve(".git"))) {
      directory = directory.getParent();
      if (directory == null) throw new IllegalStateException("Not run within the repository");
    }
    return directory;
  }
}
