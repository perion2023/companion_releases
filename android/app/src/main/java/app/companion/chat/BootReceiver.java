package app.companion.chat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

/** Re-arms queued texts after the phone restarts. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        long now = System.currentTimeMillis();
        JSONArray items = Notif.arr(c, "items");
        JSONArray keep = new JSONArray();
        boolean showNow = false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            long at = o.optLong("at");
            if (at > now) {
                keep.put(o);
                Notif.setAlarm(c, o.optInt("id"), at);
            } else if (now - at < 12L * 3600 * 1000) {
                Notif.addUnread(c, o.optString("name", "Companion"), o.optString("text"), at, false);
                showNow = true;
            }
        }
        Notif.put(c, "items", keep);
        if (showNow) Notif.show(c);
    }
}
