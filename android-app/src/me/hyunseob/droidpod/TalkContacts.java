package me.hyunseob.droidpod;

import android.content.Context;
import android.database.Cursor;
import android.provider.ContactsContract.Contacts;
import java.util.ArrayList;
import java.util.List;

/**
 * The names in the phone's contacts, for the page where the owner chooses whom
 * an agent may write to first. KakaoTalk calls a friend what the contacts call
 * them. Only names are read, only when the owner asks on the phone, and nothing
 * an agent can call leads here.
 */
final class TalkContacts {
    private TalkContacts() {}

    /** Everybody with a phone number, in the order of the contacts app. */
    static List<String> names(Context ctx) {
        List<String> out = new ArrayList<>();
        try (Cursor c = ctx.getContentResolver().query(Contacts.CONTENT_URI,
                new String[] {Contacts.DISPLAY_NAME_PRIMARY}, Contacts.HAS_PHONE_NUMBER + "=1", null,
                Contacts.SORT_KEY_PRIMARY)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(0);
                if (name != null) out.add(name);
            }
        }
        return out;
    }
}
