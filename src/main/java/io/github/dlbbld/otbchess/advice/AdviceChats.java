// Copyright (C) 2026 Daniel Baechli
// SPDX-License-Identifier: GPL-3.0-only
package io.github.dlbbld.otbchess.advice;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import io.github.dlbbld.otbchess.game.ConductLadder;

/**
 * The advice chats of the visitors. A browser tab restores its chat with the server key and its separate tab
 * credential. Opening a window that inherits session storage does not transfer the tab credential.
 *
 * <p>
 * Data protection: the chats are kept in the memory of the server only - never in a file, a log or the usage log. A
 * chat goes when its visitor deletes it, when it has not been used for the idle time, and when the server stops.
 */
public final class AdviceChats {

  /** As many messages as one conversation keeps; the oldest go first. */
  public static final int MAX_MESSAGES = 200;
  /** As many chats as are kept; past it the chat that was used longest ago goes. */
  public static final int MAX_CHATS = 5000;

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final char[] BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
  private static final int KEY_LENGTH = 24;

  /** Who wrote a message. */
  public enum From {
    PLAYER("player"),
    ADVISER("adviser"),
    /** The arbiter's penalty for an offense: a notice, a warning, the loss of the game, the end of the talk. */
    PENALTY("penalty"),
    /**
     * The opponent's question to the arbiter, heard at the board: sent while the arbiter had stopped the clocks for a
     * call. {@link Message#who()} names the opponent.
     */
    OPPONENT("opponent"),
    /** The arbiter's answer to such a question of the opponent. */
    OPPONENT_REPLY("opponent-reply"),
    /** The arbiter's penalty for such a question of the opponent. */
    OPPONENT_PENALTY("opponent-penalty");

    private final String wireName;

    From(String wireName) {
      this.wireName = wireName;
    }

    public String wireName() {
      return wireName;
    }
  }

  /**
   * @param who     for a message of the opponent's exchange with the arbiter, the opponent as the record names them
   *                ("White" or "Black"); {@code null} otherwise
   * @param heardIn for a message of the opponent's exchange, the pause for a call its question was asked in
   *                ({@code GameSession#getCallPauseId}); 0 otherwise
   */
  public record Message(From from, String text, String who, long heardIn) {

    public Message(From from, String text) {
      this(from, text, null, 0);
    }

    public Message(From from, String text, String who) {
      this(from, text, who, 0);
    }

    /** @return whether the message belongs to the opponent's exchange with the arbiter, heard during a pause */
    public boolean ofOpponent() {
      return from == From.OPPONENT || from == From.OPPONENT_REPLY || from == From.OPPONENT_PENALTY;
    }
  }

  /** The two conversations of one browser tab, and what its visitor may currently do in them. */
  public static final class Chat {
    private final String key;
    private final String tab;
    private final Map<Adviser, List<Message>> messages = new EnumMap<>(Adviser.class);
    // Advice must be requested before it is asked for: what each request was granted for.
    private final Map<Adviser, Object> grants = new EnumMap<>(Adviser.class);
    private final Set<Adviser> waiting = EnumSet.noneOf(Adviser.class);
    // Counts the deletions of a conversation, so that an answer on its way does not come back into a deleted one.
    private final Map<Adviser, Integer> generations = new EnumMap<>(Adviser.class);
    // Offenses towards the arbiter where there is no game they belong to (the start screen, waiting for an
    // opponent). Kept apart from the messages: deleting the chat does not erase them.
    private final ConductLadder conduct = new ConductLadder();
    private boolean arbiterEndedConversation;
    // Deleted for being idle, or to make room: emptied at once, and it keeps nothing added later.
    private boolean expired;
    // The questions put to the advisers in all. Kept apart from the messages: deleting the chat does not reset it.
    private int questions;
    // Read and written without the chat's lock: the registry reads it while it locks its entry (purgeIdle, keep).
    private volatile long lastUsedMs;

    private Chat(String key, String tab, long nowMs) {
      this.key = key;
      this.tab = tab;
      this.lastUsedMs = nowMs;
    }

    public String key() {
      return key;
    }

    public synchronized List<Message> messages(Adviser adviser) {
      return List.copyOf(messages.getOrDefault(adviser, List.of()));
    }

    public synchronized void add(Adviser adviser, From from, String text) {
      add(adviser, new Message(from, text));
    }

    public synchronized void add(Adviser adviser, Message message) {
      if (expired) {
        return;
      }
      final List<Message> conversation = messages.computeIfAbsent(adviser, a -> new ArrayList<>());
      conversation.add(message);
      while (conversation.size() > MAX_MESSAGES) {
        conversation.remove(0);
      }
    }

    /**
     * Adds what came back for a question - the arbiter's penalty, the answer, or both, either may be {@code null} -
     * unless the conversation was deleted since {@code generation} was read.
     */
    public synchronized boolean addReply(Adviser adviser, int generation, String penalty, String answer) {
      if (generation(adviser) != generation) {
        return false;
      }
      if (penalty != null) {
        add(adviser, From.PENALTY, penalty);
      }
      if (answer != null) {
        add(adviser, From.ADVISER, answer);
      }
      return true;
    }

    /**
     * Adds a message of the opponent's exchange heard in a pause, unless this conversation was deleted since
     * {@code generation} was read: the opponent's reply on its way does not come back into a deleted chat either.
     */
    public synchronized boolean addHeard(Adviser adviser, int generation, Message message) {
      if (expired || generation(adviser) != generation) {
        return false;
      }
      add(adviser, message);
      return true;
    }

    /**
     * @param pause the pause for a call the question is asked in, or 0 outside one
     * @return what the adviser is given of the conversation: the visitor's own exchange, and of the opponent's only
     *         what was said in that pause - nothing of earlier pauses or earlier games
     */
    public synchronized List<Message> context(Adviser adviser, long pause) {
      return messages.getOrDefault(adviser, List.of()).stream()
          .filter(m -> !m.ofOpponent() || pause != 0 && m.heardIn() == pause).toList();
    }

    /** The chat is deleted for being idle or to make room: nothing of it is kept, also where it is still referred to. */
    synchronized void expire() {
      expired = true;
      messages.clear();
      grants.clear();
      waiting.clear();
    }

    public synchronized boolean isExpired() {
      return expired;
    }

    /** @return the stages of this visitor's offenses towards the arbiter outside a game */
    public ConductLadder conduct() {
      return conduct;
    }

    /** The arbiter ends the conversation with this visitor, for as long as the chat lives. */
    public synchronized void endArbiterConversation() {
      arbiterEndedConversation = true;
    }

    public synchronized boolean hasArbiterEndedConversation() {
      return arbiterEndedConversation;
    }

    /** Counts a question that is passed to an adviser. */
    public synchronized void countQuestion() {
      questions++;
    }

    /** @return how many questions this chat has put to the advisers, deleted ones included */
    public synchronized int questions() {
      return questions;
    }

    /** Deletes one conversation. */
    public synchronized void delete(Adviser adviser) {
      messages.remove(adviser);
      generations.merge(adviser, 1, Integer::sum);
    }

    public synchronized int generation(Adviser adviser) {
      return generations.getOrDefault(adviser, 0);
    }

    /**
     * Notes that advice was requested and granted.
     *
     * @param situation what the request was granted for - a move of a game, or nothing in particular; the grant holds
     *                  as long as the visitor is in an equal situation
     */
    public synchronized void grant(Adviser adviser, Object situation) {
      grants.put(adviser, Objects.requireNonNull(situation));
    }

    public synchronized void withdraw(Adviser adviser) {
      grants.remove(adviser);
    }

    public synchronized boolean isGranted(Adviser adviser, Object situation) {
      return situation.equals(grants.get(adviser));
    }

    /** @return false when an answer of this adviser is still outstanding: one question at a time */
    public synchronized boolean startWaiting(Adviser adviser) {
      return waiting.add(adviser);
    }

    public synchronized boolean isWaiting(Adviser adviser) {
      return waiting.contains(adviser);
    }

    public synchronized void stopWaiting(Adviser adviser) {
      waiting.remove(adviser);
    }

    private long lastUsedMs() {
      return lastUsedMs;
    }

    private void touch(long nowMs) {
      lastUsedMs = nowMs;
    }
  }

  private final Map<String, Chat> chats = new ConcurrentHashMap<>();
  private final LongSupplier clock;
  private final int maxChats;

  public AdviceChats() {
    this(System::currentTimeMillis, MAX_CHATS);
  }

  public AdviceChats(LongSupplier clock, int maxChats) {
    this.clock = clock;
    this.maxChats = maxChats;
  }

  /**
   * The chat of the key - or a new chat with a new key when the key is missing or no longer known (the chat was
   * deleted for being idle, or the server was restarted). A key is never chosen by the visitor.
   */
  public Chat open(String key) {
    return open(key, null);
  }

  public Chat open(String key, String tab) {
    final long now = clock.getAsLong();
    final Chat known = key == null ? null : chats.get(key);
    if (known != null && Objects.equals(known.tab, tab)) {
      known.touch(now);
      return known;
    }
    while (chats.size() >= maxChats) {
      chats.values().stream().min(Comparator.comparingLong(Chat::lastUsedMs)).ifPresent(oldest -> {
        if (chats.remove(oldest.key(), oldest)) {
          oldest.expire();
        }
      });
    }
    Chat created;
    do {
      created = new Chat(newKey(), tab, now);
    } while (chats.putIfAbsent(created.key(), created) != null);
    return created;
  }

  /** Deletes the chats that were not used for {@code idleMs}, and empties them at once. @return how many */
  public int purgeIdle(long idleMs) {
    final long now = clock.getAsLong();
    int purged = 0;
    for (final Chat chat : chats.values()) {
      final boolean[] gone = { false };
      // Atomic with keep(): a chat that is just being used is not deleted on the time read before.
      chats.computeIfPresent(chat.key(), (key, kept) -> {
        if (kept == chat && now - kept.lastUsedMs() >= idleMs) {
          gone[0] = true;
          return null;
        }
        return kept;
      });
      if (gone[0]) {
        chat.expire();
        purged++;
      }
    }
    return purged;
  }

  /** @return whether the chat is still kept - neither deleted for being idle nor to make room - and counts it as used */
  public boolean keep(Chat chat) {
    final long now = clock.getAsLong();
    final boolean[] kept = { false };
    chats.computeIfPresent(chat.key(), (key, known) -> {
      if (known == chat) {
        known.touch(now);
        kept[0] = true;
      }
      return known;
    });
    return kept[0];
  }

  /**
   * @return the chat, counted as used, while it is kept; else a new, empty chat for the same browser tab - the one an
   *         open page of that tab now continues in
   */
  public Chat renew(Chat chat) {
    return keep(chat) ? chat : open(null, chat.tab);
  }

  public int size() {
    return chats.size();
  }

  private static String newKey() {
    final char[] chars = new char[KEY_LENGTH];
    for (int i = 0; i < chars.length; i++) {
      chars[i] = BASE32[RANDOM.nextInt(BASE32.length)];
    }
    return new String(chars);
  }
}
