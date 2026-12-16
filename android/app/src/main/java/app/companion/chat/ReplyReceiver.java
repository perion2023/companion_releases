package app.companion.chat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.core.app.RemoteInput;

import org.json.JSONArray;
import org.json.JSONObject;

/** Handles the inline Reply box on a notification. The app picks the reply up when it opens. */
public class ReplyReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        Bundle r = RemoteInput.getResultsFromIntent(intent);
        CharSequence t = r == null ? null : r.getCharSequence("reply");
        if (t == null || t.toString().trim().isEmpty()) return;
        try {
            JSONArray rep = Notif.arr(c, "replies");
            JSONObject o = new JSONObject();
            o.put("text", t.toString());
            o.put("time", System.currentTimeMillis());
            rep.put(o);
            Notif.put(c, "replies", rep);
        } catch (Exception ignored) {
        }
        Notif.addUnread(c, Notif.prefs(c).getString("name", "Companion"), t.toString(), System.currentTimeMillis(), true);
        Notif.show(c);
    }
}
