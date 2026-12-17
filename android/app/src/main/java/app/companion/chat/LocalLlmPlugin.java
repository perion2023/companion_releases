package app.companion.chat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.mediapipe.tasks.genai.llminference.LlmInference;
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier;
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifierResult;
import com.google.mediapipe.tasks.components.containers.Category;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import org.nehuatl.llamacpp.LlamaAndroid;
import kotlin.Unit;

/** Runs a language model natively on the phone (MediaPipe LLM Inference), instead of WebGPU in the WebView. */
@CapacitorPlugin(name = "LocalLlm")
public class LocalLlmPlugin extends Plugin {

    private LlmInference llm;
    private volatile boolean cancelDl = false;
    private ImageClassifier classifier;
    private LlamaAndroid gl;
    private Integer gid;
    private volatile StringBuilder gsb = new StringBuilder();
    private volatile boolean gstream = false;
    private volatile long gt0 = 0, gfirst = 0;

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
        r.put("loaded", llm != null || gid != null);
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
        try { if (gl != null && gid != null) { gl.releaseContext(gid); gid = null; } } catch (Throwable t) { }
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
        final Intent svc = new Intent(getContext(), DownloadService.class);
        boolean svcOn = false;
        try {
            if (Build.VERSION.SDK_INT >= 26) getContext().startForegroundService(svc); else getContext().startService(svc);
            svcOn = true;
        } catch (Throwable ignore) { }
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
                        if (total > 0) {
                            try {
                                NotificationManager nmg = (NotificationManager) getContext().getSystemService(Context.NOTIFICATION_SERVICE);
                                nmg.notify(DownloadService.ID, DownloadService.build(getContext(), "Downloading the AI model: " + (done * 100 / total) + "%", (int) (done * 100 / total)));
                            } catch (Throwable ignore) { }
                        }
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
            try { getContext().stopService(svc); } catch (Throwable ignore) { }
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
            long t0 = System.currentTimeMillis();
            String used = "cpu";
            boolean wantGpu = Boolean.TRUE.equals(call.getBoolean("gpu", false));
            if (wantGpu) {
                try {
                    llm = LlmInference.createFromOptions(getContext(), LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(f.getAbsolutePath()).setMaxTokens(call.getInt("maxTokens", 1280)).setMaxTopK(64)
                        .setPreferredBackend(LlmInference.Backend.GPU).build());
                    used = "gpu";
                } catch (Throwable g) { llm = null; used = "cpu (gpu failed: " + g.getMessage() + ")"; }
            }
            if (llm == null) {
                llm = LlmInference.createFromOptions(getContext(), LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(f.getAbsolutePath()).setMaxTokens(call.getInt("maxTokens", 1280)).setMaxTopK(64)
                    .setPreferredBackend(LlmInference.Backend.CPU).build());
            }
            JSObject lr = new JSObject();
            lr.put("backend", used);
            lr.put("ms", System.currentTimeMillis() - t0);
            call.resolve(lr);
        } catch (Throwable t) {
            llm = null;
            call.reject("Could not start the model: " + t);
        }
    }

    private static final String CLS_URL = "https://storage.googleapis.com/mediapipe-models/image_classifier/efficientnet_lite0/float32/1/efficientnet_lite0.tflite";

    /** Rough on-device label guess for a photo (not real vision). */
    @PluginMethod
    public void classify(final PluginCall call) {
        final String b64 = call.getString("data");
        if (b64 == null) { call.reject("no image"); return; }
        new Thread(() -> {
            try {
                File f = new File(dir(), "classifier.tflite");
                if (!f.exists() || f.length() < 1000000) {
                    File part = new File(dir(), "classifier.part");
                    HttpURLConnection c = (HttpURLConnection) new URL(CLS_URL).openConnection();
                    c.setConnectTimeout(20000); c.setReadTimeout(30000);
                    try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[65536]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    if (!part.renameTo(f)) throw new Exception("could not save classifier");
                }
                if (classifier == null) {
                    BaseOptions bo = BaseOptions.builder().setModelAssetPath(f.getAbsolutePath()).build();
                    ImageClassifier.ImageClassifierOptions o = ImageClassifier.ImageClassifierOptions.builder()
                        .setBaseOptions(bo).setMaxResults(4).build();
                    classifier = ImageClassifier.createFromOptions(getContext(), o);
                }
                byte[] raw = Base64.decode(b64, Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                if (bmp == null) throw new Exception("bad image");
                MPImage mp = new BitmapImageBuilder(bmp).build();
                ImageClassifierResult r = classifier.classify(mp);
                JSONArray arr = new JSONArray();
                if (!r.classificationResult().classifications().isEmpty()) {
                    for (Category cat : r.classificationResult().classifications().get(0).categories()) {
                        JSONObject o2 = new JSONObject();
                        o2.put("name", cat.categoryName());
                        o2.put("score", cat.score());
                        arr.put(o2);
                    }
                }
                JSObject res = new JSObject();
                res.put("labels", arr);
                call.resolve(res);
            } catch (Throwable t) {
                call.reject(String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            }
        }).start();
    }


    /** Loads a GGUF model with llama.cpp (roleplay and other community models). */
    @PluginMethod
    public void ggufLoad(final PluginCall call) {
        final String n = safeName(call.getString("file"));
        if (n == null) { call.reject("bad file name"); return; }
        final File f = new File(dir(), n);
        if (!f.exists()) { call.reject("The model file is not downloaded yet"); return; }
        final int ctx = call.getInt("ctx", 2048);
        new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                try { if (llm != null) { llm.close(); llm = null; } } catch (Throwable x) { }
                if (gl != null && gid != null) { try { gl.releaseContext(gid); } catch (Throwable x) { } gid = null; }
                if (gl == null) gl = new LlamaAndroid(getContext().getContentResolver());
                String uri = Uri.fromFile(f).toString();
                ParcelFileDescriptor pfd = getContext().getContentResolver().openFileDescriptor(Uri.parse(uri), "r");
                if (pfd == null) throw new Exception("cannot open the model file");
                int fd = pfd.detachFd();
                Map<String, Object> cfg = new HashMap<>();
                cfg.put("model", uri);
                cfg.put("model_fd", fd);
                cfg.put("use_mmap", false);
                cfg.put("use_mlock", false);
                cfg.put("n_ctx", ctx);
                cfg.put("embedding", false);
                cfg.put("n_batch", 512);
                cfg.put("n_threads", Math.max(4, Math.min(6, Runtime.getRuntime().availableProcessors() - 2)));
                cfg.put("n_gpu_layers", 0);
                cfg.put("vocab_only", false);
                cfg.put("lora", "");
                cfg.put("lora_scaled", 1.0);
                cfg.put("rope_freq_base", 0.0);
                cfg.put("rope_freq_scale", 0.0);
                Map<String, Object> res = gl.startEngine(cfg, s -> {
                    gsb.append(s);
                    if (gfirst == 0 && gt0 > 0) gfirst = System.currentTimeMillis() - gt0;
                    if (gstream) { JSObject pe = new JSObject(); pe.put("text", gsb.toString()); notifyListeners("genPartial", pe); }
                    return Unit.INSTANCE;
                });
                if (res == null) throw new Exception("llama.cpp could not start this model (not enough memory, or an unsupported file)");
                gid = ((Number) res.get("contextId")).intValue();
                JSObject r = new JSObject();
                r.put("backend", "llama.cpp cpu");
                r.put("ms", System.currentTimeMillis() - t0);
                call.resolve(r);
            } catch (Throwable t) {
                gid = null;
                call.reject("Could not start the model: " + t);
            }
        }).start();
    }

    @PluginMethod
    public void ggufGenerate(final PluginCall call) {
        if (gl == null || gid == null) { call.reject("The model is not loaded"); return; }
        final String prompt = call.getString("prompt");
        if (prompt == null) { call.reject("no prompt"); return; }
        final double temp = call.getDouble("temperature", 0.8);
        final double topP = call.getDouble("topP", 0.95);
        final int topK = call.getInt("topK", 40);
        final int maxTok = call.getInt("maxTokens", 110);
        final boolean stream = Boolean.TRUE.equals(call.getBoolean("stream", false));
        new Thread(() -> {
            try {
                gsb = new StringBuilder();
                gfirst = 0;
                gt0 = System.currentTimeMillis();
                gstream = stream;
                Map<String, Object> p = new HashMap<>();
                p.put("prompt", prompt);
                p.put("emit_partial_completion", true);
                p.put("temperature", temp);
                p.put("top_p", topP);
                p.put("top_k", topK);
                p.put("min_p", 0.05);
                p.put("n_predict", maxTok);
                p.put("penalty_repeat", 1.1);
                p.put("penalty_last_n", 128);
                List<String> stops = new ArrayList<>();
                stops.add("<|eot_id|>");
                stops.add("<|end_of_text|>");
                stops.add("<|im_end|>");
                p.put("stop", stops);
                Map<String, Object> res = gl.launchCompletion(gid, p);
                gstream = false;
                if (res == null) throw new Exception("generation failed or the model was busy");
                String out = gsb.toString();
                int cut = out.indexOf("<|eot_id|>");
                if (cut >= 0) out = out.substring(0, cut);
                JSObject r = new JSObject();
                r.put("text", out);
                r.put("ms", System.currentTimeMillis() - gt0);
                r.put("firstMs", gfirst);
                call.resolve(r);
            } catch (Throwable t) {
                gstream = false;
                call.reject("Generation failed: " + t);
            }
        }).start();
    }

    @PluginMethod
    public void unload(PluginCall call) {
        try { if (llm != null) llm.close(); } catch (Throwable t) { }
        llm = null;
        try { if (gl != null && gid != null) gl.releaseContext(gid); } catch (Throwable t) { }
        gid = null;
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
        final boolean stream = Boolean.TRUE.equals(call.getBoolean("stream", false));
        final long tStart = System.currentTimeMillis();
        final long[] tFirst = {0};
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
                if (part != null) { sb.append(part); if (tFirst[0] == 0 && sb.length() > 0) tFirst[0] = System.currentTimeMillis() - tStart; }
                if (stream && part != null) { JSObject pe = new JSObject(); pe.put("text", sb.toString()); notifyListeners("genPartial", pe); }
                if (!stopped[0] && (sb.length() >= maxChars || sb.indexOf("<|im_end|>") >= 0 || sb.indexOf("<|end|>") >= 0 || sb.indexOf("<|endoftext|>") >= 0)) {
                    stopped[0] = true;
                    try { ss.cancelGenerateResponseAsync(); } catch (Throwable x) { }
                }
            });
            try { fut.get(240, TimeUnit.SECONDS); } catch (Throwable x) { if (!stopped[0] && sb.length() == 0) throw x; }
            JSObject r = new JSObject();
            r.put("text", sb.toString());
            r.put("ms", System.currentTimeMillis() - tStart);
            r.put("firstMs", tFirst[0]);
            call.resolve(r);
        } catch (Throwable t) {
            call.reject("Generation failed: " + t);
        } finally {
            try { if (s != null) s.close(); } catch (Throwable x) { }
        }
    }
}
