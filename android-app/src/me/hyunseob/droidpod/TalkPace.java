package me.hyunseob.droidpod;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * How fast KakaoTalk replies may go out in careful mode, so that an agent
 * never sends the way a spam program does. Plain Java; the caller brings the clock.
 */
final class TalkPace {
    static final long GAP_MS = 3_000;
    static final int PER_MINUTE = 10;
    static final int PER_HOUR = 60;
    /** To how many rooms one text may go within {@link #SAME_TEXT_MS}. */
    static final int SAME_TEXT_ROOMS = 5;
    static final long SAME_TEXT_MS = 10 * 60_000L;
    private static final long HOUR_MS = 3_600_000L;
    /** Starts the room of a message that answers nothing. Of those far fewer go out. */
    static final String FIRST = "first-";
    static final int FIRST_PER_HOUR = 10;

    private static final class Sent {
        final long at;
        final String room;
        /** {@link #key} of what was said, never the words. */
        final String text;

        Sent(long at, String room, String text) {
            this.at = at;
            this.room = room;
            this.text = text;
        }
    }

    private final ArrayDeque<Sent> sent = new ArrayDeque<>();

    /**
     * Takes a turn for one reply, or says how long to wait for the next one.
     * Taken before the send, so two calls at once cannot both pass.
     *
     * @return 0 when the reply may go out now, else milliseconds to wait
     */
    synchronized long take(String room, String message, long now) {
        String text = key(message);
        for (Iterator<Sent> it = sent.iterator(); it.hasNext(); ) {
            if (now - it.next().at >= HOUR_MS) it.remove();
        }
        long wait = 0;
        int minute = 0;
        long firstInMinute = 0;
        long firstSameText = 0;
        int firsts = 0;
        long firstOfFirsts = 0;
        Set<String> rooms = new HashSet<>();
        for (Sent s : sent) {
            long age = now - s.at;
            wait = Math.max(wait, GAP_MS - age);
            if (age < 60_000L && minute++ == 0) firstInMinute = s.at;
            if (s.room.startsWith(FIRST) && firsts++ == 0) firstOfFirsts = s.at;
            if (age < SAME_TEXT_MS && s.text.equals(text)) {
                if (rooms.isEmpty()) firstSameText = s.at;
                rooms.add(s.room);
            }
        }
        if (minute >= PER_MINUTE) wait = Math.max(wait, firstInMinute + 60_000L - now);
        if (sent.size() >= PER_HOUR) wait = Math.max(wait, sent.peekFirst().at + HOUR_MS - now);
        if (room.startsWith(FIRST) && firsts >= FIRST_PER_HOUR) wait = Math.max(wait, firstOfFirsts + HOUR_MS - now);
        if (rooms.size() >= SAME_TEXT_ROOMS && !rooms.contains(room)) {
            wait = Math.max(wait, firstSameText + SAME_TEXT_MS - now);
        }
        if (wait > 0) return wait;
        sent.addLast(new Sent(now, room, text));
        return 0;
    }

    /** Counts a reply that went out without asking. */
    synchronized void add(String room, String message, long now) {
        sent.addLast(new Sent(now, room, key(message)));
        while (sent.size() > PER_HOUR) sent.removeFirst();
    }

    /**
     * What two messages have in common when only spacing, punctuation, emoji or
     * upper case tell them apart, as in one text sent around with small changes.
     */
    static String key(String message) {
        StringBuilder plain = new StringBuilder();
        message.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit)
                .forEach(plain::appendCodePoint);
        String s = plain.length() > 0 ? plain.toString() : message.trim();
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(16);
            for (int i = 0; i < 8; i++) out.append(String.format("%02x", d[i]));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One line per reply: the time of day clock's time, the room, the text's key. */
    synchronized String saved(long now, long clock) {
        StringBuilder out = new StringBuilder();
        for (Sent s : sent) {
            if (now - s.at >= HOUR_MS) continue;
            out.append(clock - (now - s.at)).append('\t').append(s.room).append('\t').append(s.text).append('\n');
        }
        return out.toString();
    }

    /** Reads {@link #saved} back, onto a clock that may have started over with the phone. */
    static TalkPace parse(String saved, long now, long clock) {
        TalkPace p = new TalkPace();
        for (String line : saved.split("\n")) {
            String[] f = line.split("\t");
            if (f.length != 3) continue;
            try {
                // A clock set back since then must not put a reply in the future.
                long age = Math.max(0, clock - Long.parseLong(f[0]));
                if (age < HOUR_MS) p.sent.addLast(new Sent(now - age, f[1], f[2]));
            } catch (NumberFormatException ignored) {
                // A damaged line counts nothing.
            }
        }
        return p;
    }

    /** Gives back the turn of a reply that never went out. */
    synchronized void giveBack(String room, String message, long at) {
        String text = key(message);
        for (Iterator<Sent> it = sent.descendingIterator(); it.hasNext(); ) {
            Sent s = it.next();
            if (s.at == at && s.room.equals(room) && s.text.equals(text)) {
                it.remove();
                return;
            }
        }
    }
}
