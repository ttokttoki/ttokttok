package me.hyunseob.droidpod;

import android.content.Context;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Writes to a KakaoTalk friend first, without a message to answer. Only to the
 * friends the owner chose on the phone, one message at a time, at the pace of
 * {@link TalkPace}. {@link TalkSheet} does the tapping.
 */
final class TalkSend {
    private static final Set<String> KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "to", "message", "operation_id")));
    /** What an agent may call the owner's own chat. */
    private static final Set<String> ME = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "나에게", "나", "나한테", "내게", "나와의 채팅", "me", "myself")));
    private static final int MAX_MESSAGE = 1_000;
    private static final int MAX_MATCHES = 10;
    private static final OperationLog operations = new OperationLog(200);

    private TalkSend() {
    }

    static JSONObject send(Context ctx, PhoneAccessibilityService ax, JSONObject p, String client, long deadline)
            throws Exception {
        PhoneAccessibilityService.validateOptions(p, KEYS, true, "phone.sendTalk", null);
        String to = TalkRooms.clean(p.optString("to", ""));
        String message = p.optString("message", "").trim();
        if (to.isEmpty()) throw BridgeException.notSent("invalid_args", "to is required: the friend's name.");
        if (message.isEmpty()) throw BridgeException.notSent("invalid_args", "message is required.");
        if (message.length() > MAX_MESSAGE) {
            throw BridgeException.notSent("invalid_args", "message is longer than " + MAX_MESSAGE + " characters.");
        }
        String opId = p.optString("operation_id", "").trim();
        if (opId.isEmpty()) return once(ctx, ax, to, message, deadline);
        String print = TalkPace.key(to) + message.hashCode() + "." + message.length();
        OperationLog.Claim claim = operations.begin(client, opId, print);
        if (claim.state == OperationLog.DONE) return new JSONObject(claim.result).put("duplicate_operation", true);
        if (claim.state == OperationLog.IN_FLIGHT) {
            throw BridgeException.unknown("in_flight", "The first call with this operation_id is still running.");
        }
        if (claim.state == OperationLog.CONFLICT) {
            throw BridgeException.notSent("operation_id_conflict",
                    "This operation_id was already used for a different message; nothing was sent.");
        }
        JSONObject result = null;
        try {
            result = once(ctx, ax, to, message, deadline);
            return result;
        } catch (BridgeException e) {
            if (BridgeException.UNKNOWN.equals(e.outcome)) result = e.toJson(true);
            throw e;
        } finally {
            operations.finish(client, opId, print, result == null ? null : result.toString());
        }
    }

    /** The one chosen friend that to means: the full name, or a part that only one of them has. */
    static TalkRooms.Room pick(TalkRooms friends, String to) throws BridgeException {
        if (ME.contains(to.toLowerCase(java.util.Locale.ROOT))) {
            for (TalkRooms.Room r : friends.rooms) {
                if (r.chosen && r.id.equals(TalkCare.ME)) return r;
            }
            throw BridgeException.notSent("friend_not_chosen",
                    "The owner has not switched on their own chat (나에게) for first messages. Nothing was sent.");
        }
        List<TalkRooms.Room> near = new ArrayList<>();
        for (TalkRooms.Room r : friends.find(to, Integer.MAX_VALUE)) {
            if (!r.chosen || r.id.equals(TalkCare.ME)) continue;
            if (r.name.equals(to)) return r;
            near.add(r);
        }
        if (near.size() == 1) return near.get(0);
        if (near.isEmpty()) {
            throw BridgeException.notSent("friend_not_chosen",
                    "The owner has not chosen a KakaoTalk friend with this name for first messages. Nothing was sent.");
        }
        JSONArray names = new JSONArray();
        for (TalkRooms.Room r : near.subList(0, Math.min(MAX_MATCHES, near.size()))) names.put(r.name);
        throw BridgeException.notSent("friend_unclear",
                "Several chosen friends match this name. Nothing was sent.").put("matches", names);
    }

    private static void allowed(Context ctx, TalkRooms.Room friend) throws BridgeException {
        if (Prefs.sensitiveGuardEnabled(ctx) && Prefs.sensitiveApps(ctx).covers(TalkCare.KAKAO)) {
            throw BridgeException.blockedApp(TalkCare.KAKAO);
        }
        if (!TalkCare.friends(ctx).allows(friend.id)) {
            throw BridgeException.notSent("friend_not_chosen", "The owner took this friend off the list. Nothing was sent.");
        }
    }

    private static JSONObject once(Context ctx, PhoneAccessibilityService ax, String to, String message, long deadline)
            throws Exception {
        TalkRooms.Room friend = pick(TalkCare.friends(ctx), to);
        allowed(ctx, friend);
        ax.guardInput(false);
        long now = SystemClock.elapsedRealtime();
        String turn = TalkPace.FIRST + friend.id;
        long waitMs = TalkCare.take(ctx, turn, message, now);
        if (waitMs > 0) {
            long seconds = (waitMs + 999) / 1000;
            throw BridgeException.notSent("sending_too_fast",
                            "KakaoTalk messages are spaced out. Nothing was sent; try again in " + seconds + "s.")
                    .put("retry_after_seconds", seconds);
        }
        TalkSheet sheet = new TalkSheet(ax, deadline);
        boolean pressed = false;
        try {
            TalkSheet.LastCheck last = () -> allowed(ctx, friend);
            boolean taken = TalkCare.ME.equals(friend.id) ? sheet.sendToMe(message, last)
                    : sheet.send(friend.name, message, last);
            pressed = true;
            if (!taken) {
                throw BridgeException.unknown("talk_unconfirmed",
                        "The send button was pressed, but KakaoTalk's share screen stayed open. "
                                + "Do not send it again; ask the owner to look.");
            }
            return new JSONObject().put("outcome", BridgeException.SENT).put("package", TalkCare.KAKAO)
                    .put("to", friend.name);
        } catch (BridgeException e) {
            if (BridgeException.UNKNOWN.equals(e.outcome) && !"paused".equals(e.code)) pressed = true;
            // Only the send button delivers. What stopped before it, however late, sent nothing.
            if (!pressed && BridgeException.UNKNOWN.equals(e.outcome)) {
                throw BridgeException.guarded(e.code, "똑똑이 was paused on the phone. Nothing was sent.");
            }
            throw e;
        } finally {
            if (!pressed) TalkCare.giveBack(ctx, turn, message, now);
            sheet.close();
        }
    }
}
