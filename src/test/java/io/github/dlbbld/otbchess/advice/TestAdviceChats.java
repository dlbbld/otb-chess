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
import io.github.dlbbld.otbchess.advice.AdviceChats.Message;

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

  // ===== Review of 2026-12-22: expiry, the opponent's exchange, the current pause =====

  @Test
  void anExpiredChatIsEmptiedAtOnceAndKeepsNothingAddedLater() {
    final Chat chat = chats.open(null, "t");
    chat.add(Adviser.ARBITER, From.PLAYER, "Before the expiry");
    chat.grant(Adviser.ARBITER, "game");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS);
    assertEquals(1, chats.purgeIdle(AdviceSettings.DEFAULT_IDLE_MS));
    assertTrue(chat.isExpired());
    assertEquals(List.of(), chat.messages(Adviser.ARBITER));
    assertFalse(chat.isGranted(Adviser.ARBITER, "game"));
    chat.add(Adviser.ARBITER, From.OPPONENT, "Shown after the expiry");
    assertEquals(List.of(), chat.messages(Adviser.ARBITER));
    assertFalse(chats.keep(chat));
  }

  @Test
  void renewingAnExpiredChatGivesAFreshChatForTheSameTab() {
    final Chat chat = chats.open(null, "t");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS);
    chats.purgeIdle(AdviceSettings.DEFAULT_IDLE_MS);
    final Chat renewed = chats.renew(chat);
    assertNotSame(chat, renewed);
    assertNotEquals(chat.key(), renewed.key());
    assertEquals(List.of(), renewed.messages(Adviser.ARBITER));
    // The tab restores it with its credential, and only with it.
    assertSame(renewed, chats.open(renewed.key(), "t"));
    assertNotSame(renewed, chats.open(renewed.key(), "other"));
  }

  @Test
  void renewingAKeptChatKeepsItAndCountsAsUse() {
    final Chat chat = chats.open(null, "t");
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS - 1000);
    assertSame(chat, chats.renew(chat));
    now.addAndGet(AdviceSettings.DEFAULT_IDLE_MS - 1000);
    assertEquals(0, chats.purgeIdle(AdviceSettings.DEFAULT_IDLE_MS));
    assertSame(chat, chats.open(chat.key(), "t"));
  }

  @Test
  void aChatDeletedToMakeRoomIsEmptied() {
    final Chat oldest = chats.open(null);
    oldest.add(Adviser.APP, From.PLAYER, "old");
    now.incrementAndGet();
    chats.open(null);
    now.incrementAndGet();
    chats.open(null);
    now.incrementAndGet();
    chats.open(null);
    assertTrue(oldest.isExpired());
    assertEquals(List.of(), oldest.messages(Adviser.APP));
  }

  @Test
  void aHeardMessageDoesNotComeIntoAConversationDeletedSinceItWasBound() {
    final Chat chat = chats.open(null);
    final int generation = chat.generation(Adviser.ARBITER);
    chat.delete(Adviser.ARBITER);
    assertFalse(chat.addHeard(Adviser.ARBITER, generation, new Message(From.OPPONENT_REPLY, "late", "White", 1)));
    assertEquals(List.of(), chat.messages(Adviser.ARBITER));
    assertTrue(chat.addHeard(Adviser.ARBITER, chat.generation(Adviser.ARBITER),
        new Message(From.OPPONENT_REPLY, "late", "White", 1)));
  }

  @Test
  void theAdviserIsGivenTheOpponentsExchangeOfTheCurrentPauseOnly() {
    final Chat chat = chats.open(null);
    chat.add(Adviser.ARBITER, From.PLAYER, "own");
    chat.add(Adviser.ARBITER, new Message(From.OPPONENT, "p1", "White", 11));
    chat.add(Adviser.ARBITER, new Message(From.OPPONENT_REPLY, "r1", "White", 11));
    chat.add(Adviser.ARBITER, From.ADVISER, "answer");
    chat.add(Adviser.ARBITER, new Message(From.OPPONENT, "p2", "White", 12));
    chat.add(Adviser.ARBITER, new Message(From.OPPONENT_PENALTY, "pen2", "White", 12));
    assertEquals(List.of("own", "answer", "p2", "pen2"), texts(chat.context(Adviser.ARBITER, 12)));
    assertEquals(List.of("own", "answer"), texts(chat.context(Adviser.ARBITER, 0)));
    assertEquals(List.of("own", "answer"), texts(chat.context(Adviser.ARBITER, 99)));
    // What the player sees is all of it.
    assertEquals(6, chat.messages(Adviser.ARBITER).size());
  }

  private static List<String> texts(List<Message> messages) {
    return messages.stream().map(Message::text).toList();
  }
}
