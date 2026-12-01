// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import io.github.dlbbld.otbchess.advice.AdviceChats.Chat;
import io.github.dlbbld.otbchess.advice.AdviceChats.From;

/** The advice chats (E-006): kept in memory for a browser tab, and deleted - data protection. */
class TestAdviceChats {

  private final AtomicLong now = new AtomicLong(1_000_000);
  private final AdviceChats chats = new AdviceChats(now::get, 3);

  @Test
  void aChatIsFoundByItsKeyOnly() {
    final Chat chat = chats.open(null);
    assertEquals(24, chat.key().length());
    assertSame(chat, chats.open(chat.key()));
    // A key the server did not give opens a new chat with a key of the server's own.
    final Chat other = chats.open("a-key-the-visitor-made-up");
    assertNotSame(chat, other);
    assertNotEquals("a-key-the-visitor-made-up", other.key());
    assertNotEquals(chat.key(), other.key());
    assertEquals(2, chats.size());
  }

  @Test
  void restoringABoundChatRequiresBothTheSessionKeyAndItsTab() {
    final Chat original = chats.open(null, "first");
    original.add(Adviser.APP, From.PLAYER, "first tab question");
    assertSame(original, chats.open(original.key(), "first"));
    assertTrue(chats.open(original.key(), "second").messages(Adviser.APP).isEmpty());
    assertTrue(chats.open(original.key()).messages(Adviser.APP).isEmpty());
  }

  @Test
  void aChatThatIsNotUsedForTheIdleTimeIsDeleted() {
    final Chat used = chats.open(null);
    final Chat idle = chats.open(null);
    idle.add(Adviser.ARBITER, From.PLAYER, "What is the touch-move rule?");

    now.addAndGet(20 * 60_000);
    chats.open(used.key()); // used again
    now.addAndGet(10 * 60_000);

    assertEquals(1, chats.purgeIdle(AdviceSettings.DEFAULT_IDLE_MS));
    assertSame(used, chats.open(used.key()));
    // The key of the deleted chat opens a new, empty one.
    final Chat again = chats.open(idle.key());
    assertNotSame(idle, again);
    assertEquals(List.of(), again.messages(Adviser.ARBITER));
  }

  @Test
  void pastTheLimitTheChatUsedLongestAgoGoes() {
    final Chat first = chats.open(null);
    now.incrementAndGet();
    final Chat second = chats.open(null);
    now.incrementAndGet();
    final Chat third = chats.open(null);
    now.incrementAndGet();
    chats.open(first.key()); // the first is now the one used last
    now.incrementAndGet();

    chats.open(null);
    assertEquals(3, chats.size());
    assertSame(first, chats.open(first.key()));
    assertSame(third, chats.open(third.key()));
    assertNotSame(second, chats.open(second.key()));
  }

  @Test
  void aConversationKeepsItsNewestMessages() {
    final Chat chat = chats.open(null);
    for (int i = 0; i < AdviceChats.MAX_MESSAGES + 5; i++) {
      chat.add(Adviser.APP, From.PLAYER, "question " + i);
    }
    final var messages = chat.messages(Adviser.APP);
    assertEquals(AdviceChats.MAX_MESSAGES, messages.size());
    assertEquals("question 5", messages.get(0).text());
    assertEquals(List.of(), chat.messages(Adviser.ARBITER));
  }

  @Test
  void deletingAConversationKeepsALateAnswerOut() {
    final Chat chat = chats.open(null);
    chat.add(Adviser.APP, From.PLAYER, "How do I flip the board?");
    final int generation = chat.generation(Adviser.APP);
    chat.delete(Adviser.APP);
    assertFalse(chat.addReply(Adviser.APP, generation, null, "With the Flip Board button."));
    assertEquals(List.of(), chat.messages(Adviser.APP));
    assertTrue(chat.addReply(Adviser.APP, chat.generation(Adviser.APP), null, "With the Flip Board button."));
  }

  @Test
  void aRequestIsGrantedForOneAdviserAndOneSituation() {
    final Chat chat = chats.open(null);
    assertFalse(chat.isGranted(Adviser.ARBITER, "move 1"));
    chat.grant(Adviser.ARBITER, "move 1");
    assertTrue(chat.isGranted(Adviser.ARBITER, "move 1"));
    assertFalse(chat.isGranted(Adviser.ARBITER, "move 2"));
    assertFalse(chat.isGranted(Adviser.APP, "move 1"));
    chat.withdraw(Adviser.ARBITER);
    assertFalse(chat.isGranted(Adviser.ARBITER, "move 1"));
  }

  @Test
  void oneQuestionAtATimePerAdviser() {
    final Chat chat = chats.open(null);
    assertTrue(chat.startWaiting(Adviser.ARBITER));
    assertFalse(chat.startWaiting(Adviser.ARBITER));
    assertTrue(chat.startWaiting(Adviser.APP));
    chat.stopWaiting(Adviser.ARBITER);
    assertTrue(chat.startWaiting(Adviser.ARBITER));
  }
}
