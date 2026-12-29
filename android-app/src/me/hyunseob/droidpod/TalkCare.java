package me.hyunseob.droidpod;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;

/**
 * KakaoTalk careful mode. An account that is worked through its screen, or
 * that sends like a spam program, can be suspended. So while the mode is on
 * (the default), KakaoTalk's own screen is closed to agents the way a
 * protected app's is, and what is left is what a person does from the
 * notification shade: read a message that came in, and answer it, slowly, in
 * the rooms the owner chose. Writing to someone first goes through
 * {@link TalkSend}, to chosen friends only. Only the app's own screen changes
 * any of this.
 */
final class TalkCare {
    static final String KAKAO = "com.kakao.talk";
    /** Added to the owner's list for everything that reads, touches or opens a screen. */
    private static final String KEY_CARE = "talk_care";
    private static final String KEY_ONLY_CHOSEN = "talk_only_chosen";
    /** A file of its own: it is written whenever a room gets a message. */
    private static final String ROOMS_FILE = "talk_rooms";
    private static final String KEY_ROOMS = "rooms";

    /** The friends an agent may write to first. Of this only the names are known, from {@link TalkSheet#read}. */
    private static final String KEY_FRIENDS = "friends";
    private static TalkRooms friends;
    /** The owner's own chat, in the list of friends. No friend has this id: theirs are hashes. */
    static final String ME = "me";

    private static final String KEY_SENT = "sent";
    /** Read back from the file after a restart. Null until then. Guarded by the class. */
    private static TalkPace pace;
    /** What the file holds. Null until it was read once. Guarded by the class. */
    private static TalkRooms rooms;

    private TalkCare() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(Prefs.PREFS, Context.MODE_PRIVATE);
    }

    static boolean on(Context ctx) {
        return prefs(ctx).getBoolean(KEY_CARE, true);
    }

    static void set(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_CARE, on).commit();
        NotificationBridgeService.clearActions(null);
        Prefs.screenAppsChanged(ctx);
        Log.i("DroidPod", "talk_care=" + on);
    }

    /** Whether only chosen rooms count. Without careful mode the rooms are open on KakaoTalk's screen anyway. */
    static boolean onlyChosen(Context ctx) {
        return on(ctx) && prefs(ctx).getBoolean(KEY_ONLY_CHOSEN, false);
    }

    static void setOnlyChosen(Context ctx, boolean only) {
        prefs(ctx).edit().putBoolean(KEY_ONLY_CHOSEN, only).commit();
        NotificationBridgeService.clearActions(null);
        Log.i("DroidPod", "talk_only_chosen=" + only);
    }

    private static SharedPreferences roomsFile(Context ctx) {
        return ctx.getSharedPreferences(ROOMS_FILE, Context.MODE_PRIVATE);
    }

    static synchronized TalkRooms rooms(Context ctx) {
        if (rooms == null) rooms = TalkRooms.parse(roomsFile(ctx).getString(KEY_ROOMS, ""));
        return rooms;
    }

    static synchronized void seen(Context ctx, String id, String name, long at) {
        TalkRooms was = rooms(ctx);
        TalkRooms now = was.seen(id, name, at);
        if (now == was) return;
        rooms = now;
        roomsFile(ctx).edit().putString(KEY_ROOMS, now.saved()).apply();
    }

    static synchronized void choose(Context ctx, Collection<String> ids, boolean on) {
        rooms = rooms(ctx).choose(ids, on);
        roomsFile(ctx).edit().putString(KEY_ROOMS, rooms.saved()).commit();
        NotificationBridgeService.clearActions(null);
        // A number only: which rooms someone reads says a lot about them.
        Log.i("DroidPod", "talk_rooms chosen=" + rooms.chosenCount());
    }

    static synchronized TalkRooms friends(Context ctx) {
        if (friends == null) friends = TalkRooms.parse(roomsFile(ctx).getString(KEY_FRIENDS, ""));
        return friends;
    }

    private static void saveFriends(Context ctx, TalkRooms now) {
        friends = now;
        roomsFile(ctx).edit().putString(KEY_FRIENDS, now.saved()).commit();
    }

    /**
     * Adds names to the friends the owner can choose from. Nobody goes away and
     * nobody becomes chosen by it. Two contacts may share a name; whether two
     * friends do is seen when a message is sent, and then nothing is.
     */
    static synchronized void addFriends(Context ctx, Collection<String> names) {
        TalkRooms was = friends(ctx);
        java.util.Set<String> twice = new java.util.HashSet<>();
        for (TalkRooms.Room r : was.rooms) {
            if (r.lastAt == TalkRooms.TWICE) twice.add(r.name);
        }
        saveFriends(ctx, was.friends(names, twice, false, TalkCare::friendId)
                .first(ME, ctx.getString(R.string.tt_friends_me), was.allows(ME)));
        Log.i("DroidPod", "talk_friends known=" + friends.rooms.size());
    }

    /** Takes over KakaoTalk's own list. Read to its end, it replaces what was known; who is chosen stays chosen. */
    static synchronized void friendsRead(Context ctx, TalkSheet.Friends read) {
        TalkRooms was = friends(ctx);
        saveFriends(ctx, was.friends(read.names, read.twice, read.complete, TalkCare::friendId)
                .first(ME, ctx.getString(R.string.tt_friends_me), was.allows(ME)));
        Log.i("DroidPod", "talk_friends read=" + read.names.size() + " complete=" + read.complete);
    }

    static String friendId(String name) {
        return roomId("f:" + name);
    }

    static synchronized void chooseFriends(Context ctx, Collection<String> ids, boolean on) {
        saveFriends(ctx, friends(ctx).choose(ids, on));
        Log.i("DroidPod", "talk_friends chosen=" + friends.chosenCount());
    }

    /**
     * Takes a turn for one reply; see {@link TalkPace#take}. What went out is
     * written down, so that an app that restarts does not start a new hour.
     */
    static synchronized long take(Context ctx, String room, String text, long now) {
        long wait = pace(ctx, now).take(room, text, now);
        if (wait == 0) savePace(ctx, now);
        return wait;
    }

    static synchronized void giveBack(Context ctx, String room, String text, long at) {
        pace(ctx, at).giveBack(room, text, at);
        savePace(ctx, SystemClock.elapsedRealtime());
    }

    /** Counts a reply that went out without asking for a turn. */
    static synchronized void sent(Context ctx, String room, String text, long at) {
        pace(ctx, at).add(room, text, at);
        savePace(ctx, at);
    }

    private static TalkPace pace(Context ctx, long now) {
        if (pace == null) {
            pace = TalkPace.parse(roomsFile(ctx).getString(KEY_SENT, ""), now, System.currentTimeMillis());
        }
        return pace;
    }

    private static void savePace(Context ctx, long now) {
        roomsFile(ctx).edit().putString(KEY_SENT, pace.saved(now, System.currentTimeMillis())).commit();
    }

    /** Forgets what the process holds, for tests that swap the files underneath. */
    static synchronized void reload() {
        pace = null;
        rooms = null;
        friends = null;
    }

    /**
     * Whether an agent may know about and answer a notification.
     *
     * @param room the id from {@link #roomId}, or null for a notification that
     *     belongs to no room, such as "3 new messages"
     */
    static boolean allows(Context ctx, String pkg, String room) {
        return !KAKAO.equals(pkg) || !onlyChosen(ctx) || rooms(ctx).allows(room);
    }

    /** Longer than the hash in a reply_key: this one decides who may be read. */
    static String roomId(String conversation) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest((KAKAO + "\n" + conversation).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(32);
            for (int i = 0; i < 16; i++) out.append(String.format("%02x", d[i]));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
