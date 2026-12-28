// SPDX-FileCopyrightText: 2026 Zextras <https://www.zextras.com>
//
// SPDX-License-Identifier: AGPL-3.0-only

package com.zextras.carbonio.chats.core.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zextras.carbonio.chats.core.annotations.UnitTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@UnitTest
class SearchTextUtilsTest {

  @Test
  @DisplayName("Lowercases, splits on runs of non-word characters")
  void normalizes() {
    assertEquals(
        List.of("hello", "world", "a_b", "perché"),
        SearchTextUtils.toSearchWords("Hello,World!  a_b (perché) #"));
  }

  @Test
  @DisplayName("Apostrophes, at-signs and dots split words")
  void symbolsSplit() {
    assertEquals(List.of("well", "known"), SearchTextUtils.toSearchWords("well-known"));
    assertEquals(List.of("100"), SearchTextUtils.toSearchWords("100%"));
    assertEquals(List.of("ultimo"), SearchTextUtils.toSearchWords("l'ultimo"));
    assertEquals(
        List.of("mario", "zextras", "com"), SearchTextUtils.toSearchWords("mario@zextras.com"));
  }

  @Test
  @DisplayName("Only punctuation or blank gives no words")
  void noWords() {
    assertEquals(List.of(), SearchTextUtils.toSearchWords(",.;:-?! %"));
    assertEquals(List.of(), SearchTextUtils.toSearchWords(""));
    assertEquals(List.of(), SearchTextUtils.toSearchWords(null));
  }

  @Test
  @DisplayName("Duplicate words are dropped, first appearance wins")
  void dedupes() {
    assertEquals(List.of("beta", "alpha"), SearchTextUtils.toSearchWords("Beta alpha BETA alpha"));
    assertEquals(List.of("a"), SearchTextUtils.toSearchWords("a a a"));
  }

  @Test
  @DisplayName("Words contained in another word of the query are dropped")
  void dropsContainedWords() {
    assertEquals(List.of("meeting"), SearchTextUtils.toSearchWords("meet meeting eti"));
    assertEquals(List.of("meeting"), SearchTextUtils.toSearchWords("meeting meet"));
    assertEquals(List.of("budget", "meeting"), SearchTextUtils.toSearchWords("budget m meeting b"));
    assertEquals(List.of("abc", "xyz"), SearchTextUtils.toSearchWords("a abc x xyz b c z"));
  }

  @Test
  @DisplayName("Words that merely share letters are kept")
  void keepsUnrelatedWords() {
    assertEquals(List.of("ab", "ba"), SearchTextUtils.toSearchWords("ab ba"));
  }

  @Test
  @DisplayName("Keeps only the first 10 distinct words")
  void capsTheWords() {
    assertEquals(
        List.of("w01", "w02", "w03", "w04", "w05", "w06", "w07", "w08", "w09", "w10"),
        SearchTextUtils.toSearchWords("w01 w02 w01 w03 w04 w05 w06 w07 w08 w09 w10 w11 w12"));
  }

  @Test
  @DisplayName("Escapes LIKE metacharacters")
  void escapes() {
    assertEquals("a\\_b\\%c\\\\", SearchTextUtils.escapeLike("a_b%c\\"));
  }
}
