package me.hyunseob.droidpod;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works KakaoTalk's own share sheet, the one that opens when any app shares a
 * text into it. This is the only place where DroidPod touches KakaoTalk's
 * screen while careful mode is on, in one fixed order that no caller can
 * change: search one friend, pick the one row that carries exactly that name,
 * check who is picked, press send once. The owner's own chat has a button that
 * sends at once. Nothing it reads ever leaves the phone.
 *
 * <p>Whatever looks different from what is expected ends the attempt before the
 * send button is pressed. Written against KakaoTalk 26.11.
 */
final class TalkSheet {
    private static final String ID = TalkCare.KAKAO + ":id/";
    private static final String SHARE = TalkCare.KAKAO + ".activity.RecentExcludeIntentFilterActivity";
    /** The headings above friends. Channels, rooms and suggestions have others. */
    private static final Set<String> FRIENDS = new HashSet<>(Arrays.asList("친구", "Friends"));
    private static final Set<String> FAVORITES = new HashSet<>(Arrays.asList("즐겨찾기", "Favorites"));
    /** The button that sends to the owner's own chat. */
    private static final Set<String> ME = new HashSet<>(Arrays.asList("나에게", "To Me", "Me"));
    private static final long POLL_MS = 120;
    private static final long OPEN_MS = 7_000;
    private static final long STEP_MS = 3_000;
    private static final int RESULT_PAGES = 5;
    /** Enough for the largest friend list there is, at about ten friends a page. */
    private static final int LIST_PAGES = 1_200;

    private final PhoneAccessibilityService ax;
    private final long deadline;

    TalkSheet(PhoneAccessibilityService ax, long deadline) {
        this.ax = ax;
        this.deadline = deadline;
    }

    /** One line of a list: a heading, or somebody's name. */
    private static final class Line {
        final boolean heading;
        final String text;
        /** What a tap goes to. */
        final AccessibilityNodeInfo row;

        Line(boolean heading, String text, AccessibilityNodeInfo row) {
            this.heading = heading;
            this.text = text;
            this.row = row;
        }
    }

    /** Who watches a read of the friend list. */
    interface Watch {
        void found(int friends);

        /** Whether the owner has had enough; what was read so far is kept. */
        boolean stopped();
    }

    /** What the friend list held. */
    static final class Friends {
        final List<String> names = new ArrayList<>();
        /** Names that more than one friend carries. Nobody can tell them apart, so nothing is sent to them. */
        final Set<String> twice = new HashSet<>();
        /** Whether the end of the list was reached. */
        boolean complete;
    }

    // ---- What KakaoTalk shows ------------------------------------------------------------------

    /** KakaoTalk's window, or null while another one is in front. */
    private AccessibilityNodeInfo root() {
        AccessibilityNodeInfo root = ax.getRootInActiveWindow();
        return root != null && root.getPackageName() != null
                && TalkCare.KAKAO.contentEquals(root.getPackageName()) ? root : null;
    }

    private static void collect(AccessibilityNodeInfo n, String id, List<AccessibilityNodeInfo> out) {
        if (n == null) return;
        if ((ID + id).equals(n.getViewIdResourceName())) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), id, out);
    }

    private static List<AccessibilityNodeInfo> all(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        collect(root, id, out);
        return out;
    }

    private static AccessibilityNodeInfo first(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> found = all(root, id);
        return found.isEmpty() ? null : found.get(0);
    }

    private static String textOf(AccessibilityNodeInfo n) {
        return n == null || n.getText() == null ? "" : TalkRooms.clean(n.getText().toString());
    }

    /** The headings and names of a list, top to bottom. */
    private static List<Line> lines(AccessibilityNodeInfo list) {
        List<Line> out = new ArrayList<>();
        lines(list, null, out);
        return out;
    }

    private static void lines(AccessibilityNodeInfo n, AccessibilityNodeInfo row, List<Line> out) {
        if (n == null) return;
        String id = n.getViewIdResourceName();
        // A room is a row of another kind, whatever its name is.
        if ((ID + "chat_room_list_item").equals(id)) return;
        if (n.isClickable()) row = n;
        String text = textOf(n);
        if (!text.isEmpty() && (ID + "title").equals(id)) out.add(new Line(true, text, null));
        if (!text.isEmpty() && (ID + "name").equals(id) && row != null) out.add(new Line(false, text, row));
        for (int i = 0; i < n.getChildCount(); i++) lines(n.getChild(i), row, out);
    }

    private interface Look<T> {
        /** What was waited for, or null while it is not there. */
        T at(AccessibilityNodeInfo root);
    }

    private <T> T await(long ms, Look<T> look) throws BridgeException {
        long end = Math.min(deadline, SystemClock.uptimeMillis() + ms);
        while (true) {
            if (InputPauseGuard.blocked(ax)) throw BridgeException.guarded("paused", "똑똑이 was paused on the phone.");
            AccessibilityNodeInfo root = root();
            T found = root == null ? null : look.at(root);
            if (found != null || SystemClock.uptimeMillis() >= end) return found;
            SystemClock.sleep(POLL_MS);
        }
    }

    private static BridgeException changed(String step) {
        return BridgeException.notSent("talk_screen_changed",
                "KakaoTalk's share screen did not look as expected (" + step + "). Nothing was sent.");
    }

    // ---- Steps ---------------------------------------------------------------------------------

    /**
     * Opens the sheet with this text in it. A sheet that is still open keeps the
     * text it was opened with, whatever is shared next, and nothing on it says
     * which text that is. So KakaoTalk has to be out of the way first, and starts
     * from an empty task.
     */
    private void open(String text) throws BridgeException {
        if (!leave()) throw changed("still open");
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .setClassName(TalkCare.KAKAO, SHARE)
                .putExtra(Intent.EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        InputPauseGuard.beforeInput(ax);
        try {
            ax.startActivity(share);
        } catch (ActivityNotFoundException | SecurityException e) {
            throw BridgeException.notSent("app_not_found", "KakaoTalk is not installed, or it does not take shared text.");
        }
        if (await(OPEN_MS, root -> first(root, "edit_text")) == null) throw changed("open");
    }

    private boolean tap(AccessibilityNodeInfo n) throws BridgeException {
        InputPauseGuard.beforeInput(ax);
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    /** Leaves KakaoTalk the way it was: without the sheet, and not in front. */
    void close() {
        // Whoever paused is using the phone now.
        if (InputPauseGuard.blocked(ax)) return;
        for (int i = 0; i < 4; i++) {
            AccessibilityNodeInfo root = root();
            if (root == null || first(root, "edit_text") == null && first(root, "submit_button") == null) break;
            ax.performGlobalAction(PhoneAccessibilityService.GLOBAL_ACTION_BACK);
            SystemClock.sleep(350);
        }
        // What reads the screen next must not find KakaoTalk still there.
        leave();
    }

    /** Goes to the home screen. Returns whether KakaoTalk is out of sight. */
    private boolean leave() {
        ax.sendIdleHome();
        long end = SystemClock.uptimeMillis() + 1_500;
        while (root() != null && SystemClock.uptimeMillis() < end) SystemClock.sleep(POLL_MS);
        return root() == null;
    }

    /** Called right before the send button is pressed; what it throws ends the attempt. */
    interface LastCheck {
        void run() throws BridgeException;
    }

    /**
     * Sends message to the friend called name.
     *
     * @return whether the sheet closed after the press, which is KakaoTalk taking the message
     */
    boolean send(String name, String message, LastCheck last) throws BridgeException {
        open(message);
        AccessibilityNodeInfo field = await(STEP_MS, root -> first(root, "edit_text"));
        if (field == null || !tap(field)) throw changed("search");
        Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name);
        AccessibilityNodeInfo now = await(STEP_MS, root -> first(root, "edit_text"));
        if (now == null) throw changed("search");
        InputPauseGuard.beforeInput(ax);
        if (!now.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) throw changed("search");

        AccessibilityNodeInfo row = find(name);
        if (row == null) {
            throw BridgeException.notSent("friend_not_found",
                    "KakaoTalk's friend list has nobody with exactly this name now. Nothing was sent.");
        }
        if (!tap(row)) throw changed("pick");
        AccessibilityNodeInfo send = await(STEP_MS, root -> {
            AccessibilityNodeInfo b = first(root, "submit_button");
            return b != null && b.isEnabled() && !all(root, "name_text").isEmpty() ? b : null;
        });
        if (send == null) throw changed("picked");
        last.run();
        // Read again, at the last moment, who is about to get it.
        AccessibilityNodeInfo root = root();
        List<AccessibilityNodeInfo> picked = root == null ? new ArrayList<>() : all(root, "name_text");
        AccessibilityNodeInfo button = root == null ? null : first(root, "submit_button");
        if (picked.size() != 1 || !textOf(picked.get(0)).equals(name) || button == null || !button.isEnabled()) {
            throw changed("recipient");
        }
        return press(button, "submit_button");
    }

    /** Sends message to the owner's own chat. Its button sends at once, so it is pressed last of all. */
    boolean sendToMe(String message, LastCheck last) throws BridgeException {
        open(message);
        if (await(STEP_MS, TalkSheet::me) == null) throw changed("me");
        last.run();
        AccessibilityNodeInfo root = root();
        AccessibilityNodeInfo button = root == null ? null : me(root);
        if (button == null) throw changed("me");
        return press(button, "bottom_menu_list");
    }

    /** The one button for the owner's own chat, or null. */
    private static AccessibilityNodeInfo me(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo found = null;
        for (AccessibilityNodeInfo b : all(first(root, "bottom_menu_list"), "container")) {
            CharSequence says = b.getContentDescription();
            if (says == null || !ME.contains(says.toString().trim())) continue;
            if (found != null || !b.isClickable() || !b.isEnabled()) return null;
            found = b;
        }
        return found;
    }

    /** The one press that sends. Returns whether what was pressed went away with the sheet. */
    private boolean press(AccessibilityNodeInfo button, String sheet) throws BridgeException {
        InputPauseGuard.beforeInput(ax);
        if (!button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            throw BridgeException.unknown("talk_unconfirmed",
                    "KakaoTalk did not confirm the press on its send button. Do not send it again; ask the owner to look.");
        }
        long end = Math.min(deadline, SystemClock.uptimeMillis() + STEP_MS);
        while (SystemClock.uptimeMillis() < end) {
            AccessibilityNodeInfo after = ax.getRootInActiveWindow();
            if (after != null && first(after, sheet) == null) return true;
            SystemClock.sleep(POLL_MS);
        }
        return false;
    }

    /** The row of the one friend with this name, or null when there is none. */
    private AccessibilityNodeInfo find(String name) throws BridgeException {
        String wanted = name;
        // The field first: until it says the name, the list is still the one from before.
        if (await(STEP_MS, root -> textOf(first(root, "edit_text")).equals(wanted) ? root : null) == null) {
            throw changed("search");
        }
        boolean[] friends = {false};
        for (int page = 0; page < RESULT_PAGES; page++) {
            boolean before = friends[0];
            List<AccessibilityNodeInfo> hits = await(page == 0 ? STEP_MS : 500, root -> {
                friends[0] = before;
                List<AccessibilityNodeInfo> out = new ArrayList<>();
                for (Line l : lines(first(root, "search_list"))) {
                    if (l.heading) friends[0] = FRIENDS.contains(l.text);
                    else if (friends[0] && l.text.equals(wanted)) out.add(l.row);
                }
                return out.isEmpty() ? null : out;
            });
            if (hits != null && hits.size() > 1) {
                throw BridgeException.notSent("friend_unclear",
                        "More than one friend has exactly this name. Nothing was sent.");
            }
            if (hits != null) return hits.get(0);
            AccessibilityNodeInfo root = root();
            AccessibilityNodeInfo list = root == null ? null : first(root, "search_list");
            if (list == null || !list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return null;
        }
        return null;
    }

    /** Reads the names of all friends. The owner asked for it and is watching. */
    Friends read(Watch watch) throws BridgeException {
        // The sheet needs a text to open. It is closed again and never sent.
        open("똑똑이");
        AccessibilityNodeInfo tab = await(STEP_MS, root -> {
            for (AccessibilityNodeInfo chip : all(root, "chip")) {
                if (FRIENDS.contains(textOf(chip))) return chip;
            }
            return null;
        });
        if (tab == null || !tab.isChecked() && !tap(tab)) throw changed("friends");
        List<String> rows = new ArrayList<>();
        List<String> last = new ArrayList<>();
        boolean end = false;
        for (int page = 0; page < LIST_PAGES && !end && SystemClock.uptimeMillis() < deadline; page++) {
            List<String> seen = new ArrayList<>(last);
            boolean start = page == 0;
            // A page that did not move yet looks like the one before.
            List<String> now = await(page == 0 ? STEP_MS : 1_500, root -> {
                List<String> keys = keys(first(root, "list"));
                boolean ready = start ? keys.stream().anyMatch(k -> !k.startsWith(HEADING)) : !keys.equals(seen);
                return keys.isEmpty() || !ready ? null : keys;
            });
            if (now == null) {
                // Still the same page. That is the end only if the list says so, not when somebody went elsewhere.
                end = page > 0 && atEnd();
                break;
            }
            rows.addAll(now.subList(ListMerge.merge(last, now).fresh, now.size()));
            last = now;
            watch.found(sort(rows).names.size());
            if (watch.stopped()) break;
            AccessibilityNodeInfo root = root();
            AccessibilityNodeInfo list = root == null ? null : first(root, "list");
            if (list == null) break;
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                end = atEnd();
                break;
            }
        }
        if (rows.isEmpty()) throw changed("friends");
        Friends out = sort(rows);
        out.complete = end;
        return out;
    }

    /** Whether the list is still there and cannot go further down. */
    private boolean atEnd() {
        AccessibilityNodeInfo root = root();
        AccessibilityNodeInfo list = root == null ? null : first(root, "list");
        return list != null
                && !list.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }

    static final String HEADING = "\u0001";

    private static List<String> keys(AccessibilityNodeInfo list) {
        List<String> out = new ArrayList<>();
        for (Line l : lines(list)) out.add(l.heading ? HEADING + l.text : l.text);
        return out;
    }

    /** Friends out of the rows of the list. A favorite is listed again among the friends, and counts once. */
    static Friends sort(List<String> rows) {
        Map<String, Integer> friends = new LinkedHashMap<>();
        Set<String> favorites = new HashSet<>();
        int in = 0;
        for (String r : rows) {
            if (r.startsWith(HEADING)) {
                String heading = r.substring(HEADING.length());
                in = FRIENDS.contains(heading) ? 1 : FAVORITES.contains(heading) ? 2 : 0;
            } else if (in == 1) {
                friends.merge(r, 1, Integer::sum);
            } else if (in == 2 && !favorites.add(r)) {
                friends.merge(r, 2, Integer::sum);
            }
        }
        for (String f : favorites) friends.putIfAbsent(f, 1);
        Friends out = new Friends();
        for (Map.Entry<String, Integer> e : friends.entrySet()) {
            out.names.add(e.getKey());
            if (e.getValue() > 1) out.twice.add(e.getKey());
        }
        return out;
    }
}
