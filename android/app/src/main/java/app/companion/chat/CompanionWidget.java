package app.companion.chat;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

/** Home screen widget showing the character's status and last message. */
public class CompanionWidget extends AppWidgetProvider {
    public static final String PREF = "widget";

    private static int id(Context c, String name, String type) {
        return c.getResources().getIdentifier(name, type, c.getPackageName());
    }

    public static RemoteViews build(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        RemoteViews v = new RemoteViews(c.getPackageName(), id(c, "widget_companion", "layout"));
        String name = p.getString("name", "Companion");
        v.setTextViewText(id(c, "w_name", "id"), name);
        v.setTextViewText(id(c, "w_status", "id"), p.getString("status", ""));
        v.setTextViewText(id(c, "w_text", "id"), p.getString("text", "Open the app to start chatting"));
        v.setTextViewText(id(c, "w_initial", "id"), name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
        Intent launch = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        if (launch != null) {
            PendingIntent pi = PendingIntent.getActivity(c, 0, launch, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            v.setOnClickPendingIntent(id(c, "w_root", "id"), pi);
        }
        return v;
    }

    public static void refresh(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, CompanionWidget.class));
        for (int i : ids) m.updateAppWidget(i, build(c));
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int i : ids) m.updateAppWidget(i, build(c));
    }
}
