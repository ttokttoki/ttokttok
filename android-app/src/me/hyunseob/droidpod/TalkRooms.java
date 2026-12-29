package me.hyunseob.droidpod;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The KakaoTalk rooms the owner has seen a message from, and which of them an
 * agent may read and answer. Immutable; plain Java, so it runs in the JVM tests.
 */
final class TalkRooms {
    /** How many rooms one tap adds. The next tap adds as many again; there is no limit on the total. */
    static final int BATCH = 100;
    /** How many rooms are remembered. Only rooms nobody chose are ever forgotten. */
    static final int MAX_KNOWN = 1000;
    private static final int MAX_NAME = 60;
    /** In place of a time, for a name two friends share: it can never be chosen. */
    static final long TWICE = -1;
    private static final char FIELD = '\t';
    private static final char ROW = '\n';

    static final class Room {
        final String id;
        final String name;
        /** Unix milliseconds of the newest message. */
        final long lastAt;
        final boolean chosen;

        Room(String id, String name, long lastAt, boolean chosen) {
            this.id = id;
            this.name = name;
            this.lastAt = lastAt;
            this.chosen = chosen;
        }
    }

    static final TalkRooms EMPTY = new TalkRooms(Collections.<Room>emptyList());

    /** Newest message first. */
    final List<Room> rooms;

    private TalkRooms(List<Room> rooms) {
        this.rooms = Collections.unmodifiableList(rooms);
    }

    static TalkRooms parse(String saved) {
        List<Room> out = new ArrayList<>();
        for (String row : saved.split(String.valueOf(ROW))) {
            String[] f = row.split(String.valueOf(FIELD), 4);
            if (f.length != 4 || f[0].isEmpty()) continue;
            try {
                out.add(new Room(f[0], f[3], Long.parseLong(f[1]), "1".equals(f[2])));
            } catch (NumberFormatException ignored) {
                // A damaged row is a room nobody has chosen.
            }
        }
        return new TalkRooms(out);
    }

    String saved() {
        StringBuilder out = new StringBuilder();
        for (Room r : rooms) {
            out.append(r.id).append(FIELD).append(r.lastAt).append(FIELD)
                    .append(r.chosen ? '1' : '0').append(FIELD).append(r.name).append(ROW);
        }
        return out.toString();
    }

    private Room find(String id) {
        for (Room r : rooms) {
            if (r.id.equals(id)) return r;
        }
        return null;
    }

    boolean allows(String id) {
        Room r = id == null ? null : find(id);
        return r != null && r.chosen;
    }

    int chosenCount() {
        int n = 0;
        for (Room r : rooms) {
            if (r.chosen) n++;
        }
        return n;
    }

    /** The list after a message in room id. A room never becomes chosen by itself. */
    TalkRooms seen(String id, String name, long at) {
        Room was = find(id);
        String clean = clean(name);
        if (clean.isEmpty()) clean = was != null ? was.name : "";
        if (id.isEmpty() || clean.isEmpty()) return this;
        if (was != null && was.lastAt >= at && was.name.equals(clean)) return this;
        List<Room> out = new ArrayList<>(rooms.size() + 1);
        for (Room r : rooms) {
            if (r != was) out.add(r);
        }
        out.add(new Room(id, clean, was == null ? at : Math.max(at, was.lastAt), was != null && was.chosen));
        out.sort((a, b) -> Long.compare(b.lastAt, a.lastAt));
        // The oldest room nobody chose makes way; a chosen one is never forgotten.
        for (int i = out.size() - 1; i >= 0 && out.size() > MAX_KNOWN; i--) {
            if (!out.get(i).chosen) out.remove(i);
        }
        return new TalkRooms(out);
    }

    /** What gives a name its id. */
    interface Ids {
        String of(String name);
    }

    /**
     * The friends of a fresh read of the friend list, in its order. Who was
     * chosen stays chosen, unless a second friend has the name now. A read that
     * did not reach the end keeps the friends it did not see.
     */
    TalkRooms friends(Collection<String> names, Set<String> twice, boolean complete, Ids ids) {
        List<Room> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : names) {
            String name = clean(raw);
            String id = name.isEmpty() ? "" : ids.of(name);
            if (name.isEmpty() || !seen.add(id)) continue;
            boolean shared = twice.contains(raw);
            out.add(new Room(id, name, shared ? TWICE : 0, !shared && allows(id)));
        }
        if (!complete) {
            for (Room r : rooms) {
                if (seen.add(r.id)) out.add(r);
            }
        }
        return new TalkRooms(out);
    }

    /** This list with one entry at the top. */
    TalkRooms first(String id, String name, boolean chosen) {
        List<Room> out = new ArrayList<>(rooms.size() + 1);
        out.add(new Room(id, name, 0, chosen));
        for (Room r : rooms) {
            if (!r.id.equals(id)) out.add(r);
        }
        return new TalkRooms(out);
    }

    /** This list with the rooms in ids switched. */
    TalkRooms choose(Collection<String> ids, boolean on) {
        Set<String> want = new HashSet<>(ids);
        List<Room> out = new ArrayList<>(rooms.size());
        for (Room r : rooms) {
            boolean stays = r.chosen == on || !want.contains(r.id) || on && r.lastAt == TWICE;
            out.add(stays ? r : new Room(r.id, r.name, r.lastAt, on));
        }
        return new TalkRooms(out);
    }

    /** The rooms whose name contains query, newest message first; all of them for an empty one. */
    List<Room> find(String query, int max) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<Room> out = new ArrayList<>();
        for (Room r : rooms) {
            if (out.size() >= max) break;
            if (q.isEmpty() || r.name.toLowerCase(Locale.ROOT).contains(q)) out.add(r);
        }
        return out;
    }

    /** The next {@link #BATCH} rooms among those query finds that are not chosen yet. */
    List<String> nextBatch(String query) {
        List<String> out = new ArrayList<>();
        for (Room r : find(query, Integer.MAX_VALUE)) {
            if (out.size() >= BATCH) break;
            if (!r.chosen && r.lastAt != TWICE) out.add(r.id);
        }
        return out;
    }

    static String clean(String name) {
        String s = name == null ? "" : name.replaceAll("\\s+", " ").trim();
        if (s.length() <= MAX_NAME) return s;
        int end = Character.isHighSurrogate(s.charAt(MAX_NAME - 1)) ? MAX_NAME - 1 : MAX_NAME;
        return s.substring(0, end);
    }
}
