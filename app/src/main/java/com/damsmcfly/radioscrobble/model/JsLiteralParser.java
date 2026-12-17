/*
 * Copyright (c) 2018-2026. Stephane Treuchot
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
 * of the Software, and to permit persons to whom the Software is furnished to
 * do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES
 * OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT
 * HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
 * FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
 * OTHER DEALINGS IN THE SOFTWARE.
 */


package com.damsmcfly.radioscrobble.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Reads the object literal of a station file: "const name = { ... };".
// Supports unquoted keys, single/double quoted strings, numbers, booleans, null,
// arrays, nested objects, trailing commas, comments and regex literals (kept as text).
// Objects become LinkedHashMap (order kept), arrays List, others String / Double / Boolean / null.
final class JsLiteralParser {
  @NonNull
  private final String text;
  private int position = 0;

  private JsLiteralParser(@NonNull String text) {
    this.text = text;
  }

  // First object literal after "=" (or the first "{" if there is no "=")
  @NonNull
  static Map<String, Object> parseAssignedObject(@NonNull String source) throws IllegalArgumentException {
    final int equals = source.indexOf('=');
    final int start = source.indexOf('{', Math.max(equals, 0));
    if (start < 0) {
      throw new IllegalArgumentException("No object literal");
    }
    final JsLiteralParser parser = new JsLiteralParser(source);
    parser.position = start;
    final Object value = parser.readValue();
    if (!(value instanceof Map)) {
      throw new IllegalArgumentException("Not an object");
    }
    //noinspection unchecked
    return (Map<String, Object>) value;
  }

  @Nullable
  private Object readValue() {
    skipBlanks();
    final char c = peek();
    switch (c) {
      case '{':
        return readObject();
      case '[':
        return readArray();
      case '"':
      case '\'':
      case '`':
        return readString(c);
      case '/':
        return readRegex();
      default:
        return readWord();
    }
  }

  @NonNull
  private Map<String, Object> readObject() {
    final Map<String, Object> map = new LinkedHashMap<>();
    expect('{');
    while (true) {
      skipBlanks();
      if (peek() == '}') {
        position++;
        return map;
      }
      final String key = readKey();
      skipBlanks();
      expect(':');
      map.put(key, readValue());
      skipBlanks();
      if (peek() == ',') {
        position++;
      } else if (peek() != '}') {
        throw error("',' or '}' expected");
      }
    }
  }

  @NonNull
  private List<Object> readArray() {
    final List<Object> list = new ArrayList<>();
    expect('[');
    while (true) {
      skipBlanks();
      if (peek() == ']') {
        position++;
        return list;
      }
      list.add(readValue());
      skipBlanks();
      if (peek() == ',') {
        position++;
      } else if (peek() != ']') {
        throw error("',' or ']' expected");
      }
    }
  }

  @NonNull
  private String readKey() {
    final char c = peek();
    if ((c == '"') || (c == '\'')) {
      return readString(c);
    }
    final int start = position;
    while ((position < text.length()) &&
      (Character.isLetterOrDigit(text.charAt(position)) || (text.charAt(position) == '_') || (text.charAt(position) == '$'))) {
      position++;
    }
    if (start == position) {
      throw error("Key expected");
    }
    return text.substring(start, position);
  }

  @NonNull
  private String readString(char quote) {
    expect(quote);
    final StringBuilder builder = new StringBuilder();
    while (position < text.length()) {
      final char c = text.charAt(position++);
      if (c == quote) {
        return builder.toString();
      }
      if (c == '\\') {
        final char escaped = text.charAt(position++);
        switch (escaped) {
          case 'n':
            builder.append('\n');
            break;
          case 't':
            builder.append('\t');
            break;
          case 'u':
            builder.append((char) Integer.parseInt(text.substring(position, position + 4), 16));
            position += 4;
            break;
          default:
            builder.append(escaped);
        }
      } else {
        builder.append(c);
      }
    }
    throw error("Unterminated string");
  }

  // Regex literal kept as its source text
  @NonNull
  private String readRegex() {
    final int start = position;
    position++;
    boolean inClass = false;
    while (position < text.length()) {
      final char c = text.charAt(position++);
      if (c == '\\') {
        position++;
      } else if (c == '[') {
        inClass = true;
      } else if (c == ']') {
        inClass = false;
      } else if ((c == '/') && !inClass) {
        while ((position < text.length()) && Character.isLetter(text.charAt(position))) {
          position++;
        }
        return text.substring(start, position);
      }
    }
    throw error("Unterminated regex");
  }

  // Number, true, false, null, undefined
  @Nullable
  private Object readWord() {
    final int start = position;
    while ((position < text.length()) && ",}]\n\r\t ".indexOf(text.charAt(position)) < 0) {
      position++;
    }
    final String word = text.substring(start, position).trim();
    switch (word) {
      case "true":
        return Boolean.TRUE;
      case "false":
        return Boolean.FALSE;
      case "null":
      case "undefined":
        return null;
      default:
        try {
          return Double.parseDouble(word);
        } catch (NumberFormatException numberFormatException) {
          // Unknown expression: kept as text
          return word;
        }
    }
  }

  private void skipBlanks() {
    while (position < text.length()) {
      final char c = text.charAt(position);
      if (Character.isWhitespace(c)) {
        position++;
      } else if (text.startsWith("//", position)) {
        final int end = text.indexOf('\n', position);
        position = (end < 0) ? text.length() : end + 1;
      } else if (text.startsWith("/*", position)) {
        final int end = text.indexOf("*/", position + 2);
        position = (end < 0) ? text.length() : end + 2;
      } else {
        return;
      }
    }
  }

  private char peek() {
    if (position >= text.length()) {
      throw error("Unexpected end");
    }
    return text.charAt(position);
  }

  private void expect(char c) {
    if (peek() != c) {
      throw error("'" + c + "' expected");
    }
    position++;
  }

  @NonNull
  private IllegalArgumentException error(@NonNull String message) {
    return new IllegalArgumentException(message + " at " + position);
  }
}
