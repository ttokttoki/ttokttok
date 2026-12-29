package me.hyunseob.droidpod;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class TalkTest {
    static void run() {
        rooms();
        batches();
        pace();
        friends();
        firsts();
    }

    private static void friends() {
        java.util.Set<String> none = Collections.emptySet();
        TalkRooms f = TalkRooms.EMPTY.friends(Arrays.asList("가영", "민지", "민지", "지훈"),
                Collections.singleton("민지"), true, n -> "id-" + n);
        Check.eq(3, f.rooms.size(), "a shared name is one row");
        Check.eq(0, f.chosenCount(), "nobody is chosen by being read");
        f = f.choose(Arrays.asList("id-가영", "id-민지", "id-지훈"), true);
        Check.that(f.allows("id-가영") && f.allows("id-지훈"), "chosen");
        Check.that(!f.allows("id-민지"), "a name two friends share can never be chosen");
        Check.eq(0, f.nextBatch("").size(), "nor is it offered");
        f = TalkRooms.parse(f.saved());
        Check.eq("가영", f.rooms.get(0).name, "KakaoTalk's order survives");
        TalkRooms part = f.friends(Collections.singletonList("가영"), none, false, n -> "id-" + n);
        Check.that(part.allows("id-지훈"), "a read cut short forgets nobody");
        TalkRooms full = f.friends(Arrays.asList("가영", "지훈"), Collections.singleton("지훈"), true, n -> "id-" + n);
        Check.that(full.allows("id-가영") && !full.allows("id-지훈"), "a second friend of that name ends the choice");
        Check.eq(2, full.rooms.size(), "who is gone from KakaoTalk is gone here");
    }

    private static void firsts() {
        TalkPace p = new TalkPace();
        for (int i = 0; i < TalkPace.FIRST_PER_HOUR; i++) {
            Check.eq(0L, p.take(TalkPace.FIRST + i, "t" + i, i * 10_000L), "first message " + i);
        }
        Check.that(p.take(TalkPace.FIRST + "x", "t", 200_000) > 3_000_000L, "then no more in this hour");
        Check.eq(0L, p.take("room", "t", 200_000), "while answers still go out");
        Check.eq(0L, p.take(TalkPace.FIRST + "x", "t", 3_600_000L), "an hour later it goes on");
    }

    private static void rooms() {
        TalkRooms r = TalkRooms.EMPTY.seen("a", "가족", 10).seen("b", " 디자인\t팀\n", 20);
        Check.eq("디자인 팀", r.rooms.get(0).name, "newest first, name on one line");
        Check.that(!r.allows("a") && !r.allows("b"), "a new room is never chosen by itself");
        Check.that(!r.allows(null) && !r.allows("zz"), "no room and an unknown room are not allowed");
        r = r.choose(Collections.singletonList("a"), true).seen("a", "우리 가족", 30);
        Check.that(r.allows("a") && !r.allows("b"), "a renamed room stays chosen");
        TalkRooms back = TalkRooms.parse(r.saved());
        Check.eq(r.saved(), back.saved(), "saved and read back");
        Check.that(back.allows("a"), "the choice survives");
        Check.eq(0, TalkRooms.parse("").rooms.size(), "nothing saved");
        Check.eq(0, TalkRooms.parse("x\tnot-a-time\t1\tname\n").rooms.size(), "a damaged row chooses nothing");
        Check.that(r == r.seen("a", "우리 가족", 30), "nothing new writes nothing");
        Check.eq(1, r.find("가족", 10).size(), "found by name");
    }

    private static void batches() {
        TalkRooms r = TalkRooms.EMPTY;
        for (int i = 0; i < 250; i++) r = r.seen("id" + i, "room " + i, i);
        List<String> first = r.nextBatch("");
        Check.eq(100, first.size(), "one tap adds 100");
        Check.eq("id249", first.get(0), "the newest rooms first");
        r = r.choose(first, true);
        r = r.choose(r.nextBatch(""), true);
        Check.eq(200, r.chosenCount(), "the second tap adds 100 more");
        r = r.choose(r.nextBatch(""), true);
        Check.eq(250, r.chosenCount(), "the third adds what is left; there is no limit");
        Check.eq(0, r.nextBatch("").size(), "nothing left");
        for (int i = 0; i < 1200; i++) r = r.seen("new" + i, "n" + i, 1000 + i);
        Check.eq(TalkRooms.MAX_KNOWN, r.rooms.size(), "the list is bounded");
        Check.eq(250, r.chosenCount(), "a chosen room is never forgotten");
        r = r.choose(Arrays.asList("id0", "id1"), false);
        Check.that(!r.allows("id0") && r.allows("id2"), "switched off one by one");
    }

    private static void pace() {
        TalkPace p = new TalkPace();
        Check.eq(0L, p.take("a", "hi", 0), "the first goes out");
        Check.eq(2_000L, p.take("a", "hey", 1_000), "the next waits for the gap");
        Check.eq(0L, p.take("a", "hey", 3_000), "and then goes out");
        p.giveBack("a", "hey", 3_000);
        Check.eq(0L, p.take("a", "hey", 3_100), "a reply that never went out takes no turn");

        TalkPace minute = new TalkPace();
        for (int i = 0; i < TalkPace.PER_MINUTE; i++) Check.eq(0L, minute.take("r" + i, "t" + i, i * 3_000L), "turn " + i);
        Check.eq(30_000L, minute.take("r", "t", 30_000), "a full minute waits for its first to pass");
        Check.eq(0L, minute.take("r", "t", 60_000), "then goes on");

        TalkPace same = new TalkPace();
        for (int i = 0; i < TalkPace.SAME_TEXT_ROOMS; i++) Check.eq(0L, same.take("r" + i, "ad", i * 10_000L), "copy " + i);
        Check.that(same.take("other", "ad", 60_000) > 0, "one text does not go to ever more rooms");
        Check.eq(0L, same.take("r0", "ad", 60_000), "a room that had it may get it again");
        Check.eq(0L, same.take("other", "different", 70_000), "another text goes out");

        TalkPace hour = new TalkPace();
        for (int i = 0; i < TalkPace.PER_HOUR; i++) Check.eq(0L, hour.take("r", "t" + i, i * 7_000L), "hour " + i);
        Check.that(hour.take("r", "x", 430_000) > 3_000_000L, "a full hour waits for its first to pass");
        Check.eq(0L, hour.take("r", "x", 3_600_000L), "then goes on");

        TalkPace varied = new TalkPace();
        String[] copies = {"Sale now", "sale  now!", "SALE NOW \uD83D\uDE00", "sale, now", "sale now..."};
        for (int i = 0; i < copies.length; i++) Check.eq(0L, varied.take("r" + i, copies[i], i * 10_000L), "variant " + i);
        Check.that(varied.take("other", "Sale-now?", 60_000) > 0, "small changes do not make it another text");
        Check.that(!TalkPace.key("\uD83D\uDE00").equals(TalkPace.key("\uD83D\uDC4D")), "emoji alone still differ");

        // The phone restarted: its own clock begins at 0 again, the time of day went on.
        TalkPace before = new TalkPace();
        for (int i = 0; i < TalkPace.PER_MINUTE; i++) before.take("r" + i, "secret " + i, 1_000_000 + i * 3_000L);
        String saved = before.saved(1_028_000, 5_000_000_000L);
        Check.that(!saved.contains("secret"), "what was said is not kept");
        TalkPace after = TalkPace.parse(saved, 4_000, 5_000_004_000L);
        Check.eq(28_000L, after.take("r", "t", 4_000), "a restart keeps the count");
        Check.eq(0L, TalkPace.parse(saved, 4_000, 5_003_700_000L).take("r", "t", 4_000), "an hour later it is over");
        Check.that(TalkPace.parse(saved, 4_000, 1L).take("r", "t", 4_000) > 0, "a clock set back does not open it");
        Check.eq(0L, TalkPace.parse("x\ty\tz\nbad", 0, 0).take("r", "t", 0), "damaged lines count nothing");
        TalkPace free = new TalkPace();
        free.add("a", "hi", 0);
        Check.eq(2_000L, free.take("a", "x", 1_000), "a reply sent without a turn still counts");
    }
}
