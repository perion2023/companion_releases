package app.companion.chat;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.Person;
import androidx.core.app.RemoteInput;
import androidx.core.graphics.drawable.IconCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** Shared helpers: stores queued texts, sets alarms, and shows chat-style notifications. */
public class Notif {
    static final String CH = "messages";
    static final String PREFS = "chat_notifier";
    static final int NID = 1001;
    static volatile boolean foreground = false;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static JSONArray arr(Context c, String key) {
        try {
            return new JSONArray(prefs(c).getString(key, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static void put(Context c, String key, JSONArray a) {
        prefs(c).edit().putString(key, a.toString()).apply();
    }

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Messages", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Texts from your companion");
            c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    static PendingIntent alarmIntent(Context c, int id) {
        Intent i = new Intent(c, ChatAlarmReceiver.class).setAction("app.companion.chat.ALARM").putExtra("id", id);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void setAlarm(Context c, int id, long at) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = alarmIntent(c, id);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    static void cancelAlarm(Context c, int id) {
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(alarmIntent(c, id));
    }

    static void scheduleItem(Context c, int id, long at, String name, String text) throws Exception {
        JSONArray items = arr(c, "items");
        JSONArray out = new JSONArray();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null && o.optInt("id") != id) out.put(o);
        }
        JSONObject n = new JSONObject();
        n.put("id", id);
        n.put("at", at);
        n.put("name", name);
        n.put("text", text);
        out.put(n);
        put(c, "items", out);
        setAlarm(c, id, at);
    }

    static void cancelAll(Context c) {
        JSONArray items = arr(c, "items");
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null) cancelAlarm(c, o.optInt("id"));
        }
        put(c, "items", new JSONArray());
    }

    static void addUnread(Context c, String name, String text, long time, boolean self) {
        try {
            prefs(c).edit().putString("name", name).apply();
            JSONArray u = arr(c, "unread");
            JSONObject o = new JSONObject();
            o.put("text", text);
            o.put("time", time);
            o.put("self", self);
            u.put(o);
            JSONArray keep = new JSONArray();
            for (int i = Math.max(0, u.length() - 8); i < u.length(); i++) keep.put(u.get(i));
            put(c, "unread", keep);
        } catch (Exception ignored) {
        }
    }

    static void clearUnread(Context c) {
        put(c, "unread", new JSONArray());
        try {
            NotificationManagerCompat.from(c).cancel(NID);
        } catch (Exception ignored) {
        }
    }

    static Bitmap circle(Bitmap src, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        int w = src.getWidth(), h = src.getHeight(), s = Math.min(w, h);
        Rect from = new Rect((w - s) / 2, (h - s) / 2, (w + s) / 2, (h + s) / 2);
        cv.drawBitmap(src, from, new Rect(0, 0, size, size), p);
        return out;
    }

    static Bitmap avatar(Context c) {
        Bitmap b = null;
        File f = new File(c.getFilesDir(), "avatar.png");
        if (f.exists()) b = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (b == null) {
            b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(0xFF2F6F5E);
        }
        return circle(b, 192);
    }

    /** Builds one conversation-style notification from all unread texts. */
    static void show(Context c) {
        try {
            if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return;
            ensureChannel(c);
            String name = prefs(c).getString("name", "Companion");
            Person her = new Person.Builder().setName(name).setKey("her").setIcon(IconCompat.createWithBitmap(avatar(c))).build();
            Person me = new Person.Builder().setName("You").setKey("me").build();
            NotificationCompat.MessagingStyle st = new NotificationCompat.MessagingStyle(me);
            JSONArray u = arr(c, "unread");
            boolean lastSelf = false;
            long lastTime = System.currentTimeMillis();
            for (int i = 0; i < u.length(); i++) {
                JSONObject o = u.optJSONObject(i);
                if (o == null) continue;
                lastSelf = o.optBoolean("self");
                lastTime = o.optLong("time", lastTime);
                st.addMessage(o.optString("text"), lastTime, lastSelf ? me : her);
            }
            Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            PendingIntent content = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            RemoteInput ri = new RemoteInput.Builder("reply").setLabel("Reply").build();
            Intent rIntent = new Intent(c, ReplyReceiver.class).setAction("app.companion.chat.REPLY");
            int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent rp = PendingIntent.getBroadcast(c, 1, rIntent, PendingIntent.FLAG_UPDATE_CURRENT | mutable);
            NotificationCompat.Action reply = new NotificationCompat.Action.Builder(R.drawable.ic_stat_chat, "Reply", rp)
                    .addRemoteInput(ri)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setAllowGeneratedReplies(true)
                    .build();
            NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                    .setSmallIcon(R.drawable.ic_stat_chat)
                    .setColor(0xFF2F6F5E)
                    .setStyle(st)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(content)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setOnlyAlertOnce(lastSelf)
                    .setWhen(lastTime)
                    .addAction(reply);
            NotificationManagerCompat.from(c).notify(NID, b.build());
        } catch (SecurityException ignored) {
        }
    }
}
