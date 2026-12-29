package me.hyunseob.droidpod;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

/** The settings pages of the two big permissions, opened as close to this app's own switch as the phone allows. */
final class PermissionPage {
    /**
     * The pages that hold nothing but one app's accessibility switch: Samsung's, then Android's own, which most
     * makers keep to apps of the system. Whichever this phone lets the app open is used, whoever made the phone.
     */
    private static final String[] OWN_ACCESS = {
        "com.samsung.accessibility.ACCESSIBILITY_DETAILS_SETTINGS",
        "android.settings.ACCESSIBILITY_DETAILS_SETTINGS",
    };
    /** What Android's settings scroll to and let blink. Phones that do not know it leave it alone. */
    private static final String KEY = ":settings:fragment_args_key";
    private static final String ARGS = ":settings:show_fragment_args";

    private PermissionPage() {
    }

    static Intent notifications(Context ctx) {
        String me = new ComponentName(ctx, NotificationBridgeService.class).flattenToString();
        Intent own = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me);
        Intent all = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        return blinking(Build.VERSION.SDK_INT >= 30 && opens(ctx, own) ? own : all, me);
    }

    /** Whether the phone can open this app's own accessibility page, without the lists before it. */
    static boolean hasOwnAccessPage(Context ctx) {
        return ownAccess(ctx) != null;
    }

    static Intent accessibility(Context ctx) {
        String me = new ComponentName(ctx, PhoneAccessibilityService.class).flattenToString();
        Intent own = ownAccess(ctx);
        return own != null ? own.putExtra(Intent.EXTRA_COMPONENT_NAME, me)
                : blinking(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), me);
    }

    private static Intent ownAccess(Context ctx) {
        for (String action : OWN_ACCESS) {
            Intent page = new Intent(action);
            if (opens(ctx, page)) return page;
        }
        return null;
    }

    /** Whether the page is there, and open to apps like this one. */
    private static boolean opens(Context ctx, Intent intent) {
        ResolveInfo found = ctx.getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        if (found == null || !found.activityInfo.exported) return false;
        String need = found.activityInfo.permission;
        return need == null || ctx.checkSelfPermission(need) == PackageManager.PERMISSION_GRANTED;
    }

    private static Intent blinking(Intent page, String row) {
        Bundle args = new Bundle();
        args.putString(KEY, row);
        return page.putExtra(KEY, row).putExtra(ARGS, args);
    }
}
