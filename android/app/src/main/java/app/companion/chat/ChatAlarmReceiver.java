package app.companion.chat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/** Fires when a queued text is due. Shows it as a notification unless the app is open. */
public class ChatAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        int id = intent.getIntExtra("id", -1);
        JSONArray items = Notif.arr(c, "items");
        JSONArray rest = new JSONArray();
        JSONObject hit = null;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            if (o.optInt("id") == id) hit = o;
            else rest.put(o);
        }
        Notif.put(c, "items", rest);
        if (hit == null || Notif.foreground) return;
        Notif.addUnread(c, hit.optString("name", "Companion"), hit.optString("text"), System.currentTimeMillis(), false);
        Notif.show(c);
    }
}
