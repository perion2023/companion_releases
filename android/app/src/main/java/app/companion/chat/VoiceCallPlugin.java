package app.companion.chat;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/** Voice calls: speech recognition (prefers on-device) and text to speech. */
@CapacitorPlugin(
    name = "VoiceCall",
    permissions = { @Permission(strings = { Manifest.permission.RECORD_AUDIO }, alias = "mic") }
)
public class VoiceCallPlugin extends Plugin {

    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String pendingText = null;
    private float pendingRate = 1f;
    private float pendingPitch = 1f;
    private String pendingVoice = "";

    @PluginMethod
    public void ensure(PluginCall call) {
        if (getPermissionState("mic") == PermissionState.GRANTED) {
            call.resolve();
        } else {
            requestPermissionForAlias("mic", call, "micCb");
        }
    }

    @PermissionCallback
    private void micCb(PluginCall call) {
        if (getPermissionState("mic") == PermissionState.GRANTED) call.resolve();
        else call.reject("Microphone permission was denied");
    }

    @PluginMethod
    public void listen(final PluginCall call) {
        final boolean offline = call.getBoolean("offline", true);
        getActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(getContext())) {
                        call.reject("Speech recognition is not available on this phone");
                        return;
                    }
                    if (sr == null) {
                        sr = SpeechRecognizer.createSpeechRecognizer(getContext());
                        sr.setRecognitionListener(new RecognitionListener() {
                            @Override public void onReadyForSpeech(Bundle params) { }
                            @Override public void onBeginningOfSpeech() { notifyListeners("sttState", new JSObject().put("state", "speech")); }
                            @Override public void onRmsChanged(float rmsdB) { }
                            @Override public void onBufferReceived(byte[] buffer) { }
                            @Override public void onEndOfSpeech() { }
                            @Override public void onError(int error) {
                                JSObject o = new JSObject();
                                o.put("code", error);
                                notifyListeners("sttError", o);
                            }
                            @Override public void onResults(Bundle results) {
                                ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                                JSObject o = new JSObject();
                                o.put("text", (r != null && !r.isEmpty()) ? r.get(0) : "");
                                notifyListeners("stt", o);
                            }
                            @Override public void onPartialResults(Bundle partial) {
                                ArrayList<String> r = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                                if (r != null && !r.isEmpty()) {
                                    JSObject o = new JSObject();
                                    o.put("text", r.get(0));
                                    notifyListeners("sttPartial", o);
                                }
                            }
                            @Override public void onEvent(int eventType, Bundle params) { }
                        });
                    }
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                    i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline);
                    i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                    sr.startListening(i);
                    call.resolve();
                } catch (Throwable t) {
                    call.reject(String.valueOf(t));
                }
            }
        });
    }

    @PluginMethod
    public void stopListening(final PluginCall call) {
        getActivity().runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try { if (sr != null) sr.cancel(); } catch (Throwable t) { }
                call.resolve();
            }
        });
    }

    private void doSpeak(String text, float rate, float pitch, String voice) {
        if (voice != null && !voice.isEmpty()) {
            try {
                Set<Voice> vs = tts.getVoices();
                if (vs != null) {
                    for (Voice v : vs) {
                        if (v.getName().equals(voice)) { tts.setVoice(v); break; }
                    }
                }
            } catch (Throwable t) { }
        }
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + System.currentTimeMillis());
    }

    private void initTts() {
        if (tts != null) return;
        tts = new TextToSpeech(getContext(), new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS) {
                    ttsReady = false;
                    notifyListeners("ttsDone", new JSObject());
                    return;
                }
                ttsReady = true;
                try { tts.setLanguage(Locale.getDefault()); } catch (Throwable t) { }
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String utteranceId) { }
                    @Override public void onDone(String utteranceId) { notifyListeners("ttsDone", new JSObject()); }
                    @Override public void onError(String utteranceId) { notifyListeners("ttsDone", new JSObject()); }
                });
                if (pendingText != null) {
                    doSpeak(pendingText, pendingRate, pendingPitch, pendingVoice);
                    pendingText = null;
                }
            }
        });
    }

    @PluginMethod
    public void voices(PluginCall call) {
        JSObject res = new JSObject();
        if (tts == null) { initTts(); res.put("ready", false); call.resolve(res); return; }
        if (!ttsReady) { res.put("ready", false); call.resolve(res); return; }
        JSArray arr = new JSArray();
        try {
            Set<Voice> vs = tts.getVoices();
            String lang = Locale.getDefault().getLanguage();
            if (vs != null) {
                for (Voice v : vs) {
                    if (!v.getLocale().getLanguage().equals(lang)) continue;
                    JSObject o = new JSObject();
                    o.put("name", v.getName());
                    o.put("locale", v.getLocale().toString());
                    o.put("net", v.isNetworkConnectionRequired());
                    arr.put(o);
                }
            }
        } catch (Throwable t) { }
        res.put("ready", true);
        res.put("list", arr);
        call.resolve(res);
    }

    @PluginMethod
    public void speak(final PluginCall call) {
        final String text = call.getString("text", "");
        final float rate = call.getFloat("rate", 1f);
        final float pitch = call.getFloat("pitch", 1f);
        final String voice = call.getString("voice", "");
        if (text.trim().isEmpty()) { notifyListeners("ttsDone", new JSObject()); call.resolve(); return; }
        if (tts == null) {
            pendingText = text; pendingRate = rate; pendingPitch = pitch; pendingVoice = voice;
            initTts();
            call.resolve();
            return;
        }
        if (!ttsReady) { pendingText = text; pendingRate = rate; pendingPitch = pitch; pendingVoice = voice; call.resolve(); return; }
        doSpeak(text, rate, pitch, voice);
        call.resolve();
    }

    @PluginMethod
    public void stopSpeaking(PluginCall call) {
        try { if (tts != null) tts.stop(); } catch (Throwable t) { }
        call.resolve();
    }

    @Override
    protected void handleOnDestroy() {
        try { if (sr != null) sr.destroy(); } catch (Throwable t) { }
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Throwable t) { }
    }
}
