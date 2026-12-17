package app.companion.chat;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(ApkUpdaterPlugin.class);
        registerPlugin(ChatNotifierPlugin.class);
        registerPlugin(LocalLlmPlugin.class);
        registerPlugin(VoiceCallPlugin.class);
        registerPlugin(WidgetPlugin.class);
        super.onCreate(savedInstanceState);
        fixZoom();
    }

    @Override
    public void onResume() {
        super.onResume();
        fixZoom();
    }

    /** Samsung font scaling would otherwise enlarge all text in the web view. The app has its own text size setting. */
    private void fixZoom() {
        try { getBridge().getWebView().getSettings().setTextZoom(100); } catch (Throwable t) { }
    }
}
