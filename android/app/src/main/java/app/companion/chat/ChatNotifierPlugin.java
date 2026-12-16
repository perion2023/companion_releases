package app.companion.chat;

import android.Manifest;
import android.os.Build;
import android.util.Base64;

import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/** Lets the web app queue texts that arrive as real notifications while the app is closed. */
@CapacitorPlugin(
        name = "ChatNotifier",
        permissions = {@Permission(strings = {Manifest.permission.POST_NOTIFICATIONS}, alias = "notifications")}
)
public class ChatNotifierPlugin extends Plugin {

    @Override
    protected void handleOnResume() {
        Notif.foreground = true;
        Notif.clearUnread(getContext());
    }

    @Override
    protected void handleOnPause() {
        Notif.foreground = false;
    }

    private void status(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", NotificationManagerCompat.from(getContext()).areNotificationsEnabled());
        call.resolve(r);
    }

    @PluginMethod
    public void checkStatus(PluginCall call) {
        status(call);
    }

    @PluginMethod
    public void requestPermission(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            status(call);
            return;
        }
        requestPermissionForAlias("notifications", call, "permResult");
    }

    @PermissionCallback
    private void permResult(PluginCall call) {
        status(call);
    }

    @PluginMethod
    public void setAvatar(PluginCall call) {
        String data = call.getString("data");
        if (data == null) {
            call.reject("No image data");
            return;
        }
        try {
            int comma = data.indexOf(',');
            if (comma >= 0) data = data.substring(comma + 1);
            byte[] bytes = Base64.decode(data, Base64.DEFAULT);
            File f = new File(getContext().getFilesDir(), "avatar.png");
            try (FileOutputStream fo = new FileOutputStream(f)) {
                fo.write(bytes);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject("Could not save the picture: " + e.getMessage());
        }
    }

    @PluginMethod
    public void schedule(PluginCall call) {
        Integer id = call.getInt("id");
        Long at = call.getLong("at");
        String name = call.getString("name", "Companion");
        String text = call.getString("text", "");
        if (id == null || at == null || text.isEmpty()) {
            call.reject("id, at and text are required");
            return;
        }
        try {
            Notif.scheduleItem(getContext(), id, at, name, text);
            call.resolve();
        } catch (Exception e) {
            call.reject("Could not schedule: " + e.getMessage());
        }
    }

    @PluginMethod
    public void cancelAll(PluginCall call) {
        Notif.cancelAll(getContext());
        call.resolve();
    }

    @PluginMethod
    public void clear(PluginCall call) {
        Notif.clearUnread(getContext());
        call.resolve();
    }

    @PluginMethod
    public void takeReplies(PluginCall call) {
        JSONArray rep = Notif.arr(getContext(), "replies");
        Notif.put(getContext(), "replies", new JSONArray());
        JSObject r = new JSObject();
        try {
            r.put("replies", new JSArray(rep.toString()));
        } catch (Exception e) {
            r.put("replies", new JSArray());
        }
        call.resolve(r);
    }

    @PluginMethod
    public void pending(PluginCall call) {
        JSObject r = new JSObject();
        r.put("count", Notif.arr(getContext(), "items").length());
        call.resolve(r);
    }

    @PluginMethod
    public void showNow(PluginCall call) {
        String name = call.getString("name", "Companion");
        String text = call.getString("text", "hey, this is what my texts will look like");
        Notif.addUnread(getContext(), name, text, System.currentTimeMillis(), false);
        boolean fg = Notif.foreground;
        Notif.foreground = false;
        Notif.show(getContext());
        Notif.foreground = fg;
        call.resolve();
    }
}
