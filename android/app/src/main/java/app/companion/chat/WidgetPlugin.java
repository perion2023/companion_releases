package app.companion.chat;

import android.content.Context;
import android.content.SharedPreferences;

import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/** Lets the web app push the latest status and message to the home screen widget. */
@CapacitorPlugin(name = "CompanionWidget")
public class WidgetPlugin extends Plugin {
    @PluginMethod
    public void update(PluginCall call) {
        try {
            SharedPreferences.Editor e = getContext().getSharedPreferences(CompanionWidget.PREF, Context.MODE_PRIVATE).edit();
            e.putString("name", call.getString("name", "Companion"));
            e.putString("status", call.getString("status", ""));
            e.putString("text", call.getString("text", ""));
            e.apply();
            CompanionWidget.refresh(getContext());
            call.resolve();
        } catch (Throwable t) {
            call.reject(String.valueOf(t));
        }
    }
}
