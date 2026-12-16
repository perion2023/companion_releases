package app.companion.chat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.mediapipe.tasks.genai.llminference.LlmInference;
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.TimeUnit;

/** Runs a language model natively on the phone (MediaPipe LLM Inference), instead of WebGPU in the WebView. */
@CapacitorPlugin(name = "LocalLlm")
public class LocalLlmPlugin extends Plugin {

    private LlmInference llm;
    private volatile boolean cancelDl = false;

    private File dir() {
        File d = new File(getContext().getFilesDir(), "models");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String safeName(String n) {
        if (n == null || !n.matches("[A-Za-z0-9._-]+")) return null;
        return n;
    }

    @PluginMethod
    public void status(PluginCall call) {
        String n = safeName(call.getString("file"));
        if (n == null) { call.reject("bad file name"); return; }
        File f = new File(dir(), n), part = new File(dir(), n + ".part");
        JSObject r = new JSObject();
        r.put("exists", f.exists());
        r.put("size", f.exists() ? f.length() : 0);
        r.put("partial", part.exists() ? part.length() : 0);
        r.put("loaded", llm != null);
        call.resolve(r);
    }

    @PluginMethod
    public void cancelDownload(PluginCall call) {
        cancelDl = true;
        call.resolve();
    }

    @PluginMethod
    public void remove(PluginCall call) {
        String n = safeName(call.getString("file"));
        if (n == null) { call.reject("bad file name"); return; }
        try { if (llm != null) { llm.close(); llm = null; } } catch (Throwable t) { }
        new File(dir(), n).delete();
        new File(dir(), n + ".part").delete();
        call.resolve();
    }

    @PluginMethod
    public void download(PluginCall call) {
        String url = call.getString("url");
        String n = safeName(call.getString("file"));
        if (url == null || n == null || !url.startsWith("https://huggingface.co/")) {
            call.reject("Only huggingface.co downloads are allowed");
            return;
        }
        cancelDl = false;
        File out = new File(dir(), n), part = new File(dir(), n + ".part");
        HttpURLConnection c = null;
        try {
            long have = part.exists() ? part.length() : 0;
            String cur = url;
            int code = 0;
            for (int hop = 0; hop < 8; hop++) {
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "CompanionApp/1.0");
                if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) throw new Exception("redirect without location");
                    cur = new URL(new URL(cur), loc).toString();
                    if (!cur.startsWith("https://")) throw new Exception("redirect to a non-https address");
                    continue;
                }
                break;
            }
            if (code == 416) { // already complete
                part.renameTo(out);
                call.resolve();
                return;
            }
            if (code != 200 && code != 206) throw new Exception("server answered " + code);
            long total;
            if (code == 206) {
                String cr = c.getHeaderField("Content-Range"); // bytes a-b/total
                total = cr != null && cr.contains("/") ? Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()) : have + c.getContentLengthLong();
            } else {
                have = 0;
                total = c.getContentLengthLong();
            }
            long done = have, last = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(part, code == 206)) {
                byte[] buf = new byte[262144];
                int r;
                while ((r = in.read(buf)) > 0) {
                    if (cancelDl) throw new Exception("download cancelled");
                    fo.write(buf, 0, r);
                    done += r;
                    long now = System.currentTimeMillis();
                    if (now - last > 400) {
                        last = now;
                        JSObject p = new JSObject();
                        p.put("received", done);
                        p.put("total", total);
                        notifyListeners("dlProgress", p);
                    }
                }
            }
            if (total > 0 && part.length() != total) throw new Exception("download incomplete (" + part.length() + " of " + total + " bytes). Tap again to resume.");
            if (out.exists()) out.delete();
            if (!part.renameTo(out)) throw new Exception("could not save the model file");
            call.resolve();
        } catch (Throwable t) {
            call.reject("Download failed: " + t.getMessage() + " (tap again to resume)");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @PluginMethod
    public void load(PluginCall call) {
        String n = safeName(call.getString("file"));
        if (n == null) { call.reject("bad file name"); return; }
        File f = new File(dir(), n);
        if (!f.exists()) { call.reject("The model file is not downloaded yet"); return; }
        try {
            if (llm != null) { llm.close(); llm = null; }
            LlmInference.LlmInferenceOptions o = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(f.getAbsolutePath())
                .setMaxTokens(call.getInt("maxTokens", 1280))
                .setMaxTopK(64)
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build();
            llm = LlmInference.createFromOptions(getContext(), o);
            call.resolve();
        } catch (Throwable t) {
            llm = null;
            call.reject("Could not start the model: " + t);
        }
    }

    @PluginMethod
    public void unload(PluginCall call) {
        try { if (llm != null) llm.close(); } catch (Throwable t) { }
        llm = null;
        call.resolve();
    }

    @PluginMethod
    public void generate(PluginCall call) {
        if (llm == null) { call.reject("The model is not loaded"); return; }
        String prompt = call.getString("prompt");
        if (prompt == null) { call.reject("no prompt"); return; }
        float temp = call.getFloat("temperature", 0.8f);
        float topP = call.getFloat("topP", 0.95f);
        int topK = call.getInt("topK", 40);
        final int maxChars = call.getInt("maxChars", 700);
        LlmInferenceSession s = null;
        try {
            LlmInferenceSession.LlmInferenceSessionOptions so = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(topK).setTopP(topP).setTemperature(temp).build();
            s = LlmInferenceSession.createFromOptions(llm, so);
            s.addQueryChunk(prompt);
            final StringBuilder sb = new StringBuilder();
            final LlmInferenceSession ss = s;
            final boolean[] stopped = {false};
            var fut = s.generateResponseAsync((part, fin) -> {
                if (part != null) sb.append(part);
                if (!stopped[0] && (sb.length() >= maxChars || sb.indexOf("<|im_end|>") >= 0 || sb.indexOf("<|end|>") >= 0 || sb.indexOf("<|endoftext|>") >= 0)) {
                    stopped[0] = true;
                    try { ss.cancelGenerateResponseAsync(); } catch (Throwable x) { }
                }
            });
            try { fut.get(240, TimeUnit.SECONDS); } catch (Throwable x) { if (!stopped[0] && sb.length() == 0) throw x; }
            JSObject r = new JSObject();
            r.put("text", sb.toString());
            call.resolve(r);
        } catch (Throwable t) {
            call.reject("Generation failed: " + t);
        } finally {
            try { if (s != null) s.close(); } catch (Throwable x) { }
        }
    }
}
