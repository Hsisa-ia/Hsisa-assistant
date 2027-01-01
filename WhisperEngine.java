package ma.hsisa.assistant;

import android.content.Context;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.net.*;

public class WhisperEngine {
    public interface Progress { void onProgress(String msg); }

    private static final String BASE =
        "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-medium/resolve/main/";
    private static final String[] FILES = {
        "medium-encoder.int8.onnx",
        "medium-decoder.int8.onnx",
        "medium-tokens.txt"
    };

    private final File dir;
    private OfflineRecognizer recognizer;

    public WhisperEngine(Context ctx) {
        dir = new File(ctx.getFilesDir(), "whisper-medium");
        if (!dir.exists()) dir.mkdirs();
    }

    public boolean isDownloaded() {
        for (String f : FILES) {
            File file = new File(dir, f);
            if (!file.exists() || file.length() < 1000) return false;
        }
        return true;
    }

    public boolean download(Progress progress) {
        try {
            for (String f : FILES) {
                File out = new File(dir, f);
                if (out.exists() && out.length() > 1000) continue;
                File tmp = new File(dir, f + ".part");
                HttpURLConnection conn = (HttpURLConnection)
                        new URL(BASE + f).openConnection();
                conn.setInstanceFollowRedirects(true);
                long total = conn.getContentLengthLong();
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[65536];
                    long done = 0;
                    int n, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (total > 0 && progress != null) {
                            int pct = (int) (done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                progress.onProgress("كنحمل Whisper " + pct + "%");
                            }
                        }
                    }
                }
                if (!tmp.renameTo(out)) return false;
            }
            return isDownloaded();
        } catch (Exception e) {
            if (progress != null) progress.onProgress("فشل التحميل: " + e.getMessage());
            return false;
        }
    }

    public boolean load() {
        if (recognizer != null) return true;
        if (!isDownloaded()) return false;
        try {
            OfflineWhisperModelConfig whisper = OfflineWhisperModelConfig.builder()
                    .setEncoder(new File(dir, FILES[0]).getAbsolutePath())
                    .setDecoder(new File(dir, FILES[1]).getAbsolutePath())
                    .setLanguage("ar")
                    .setTask("transcribe")
                    .build();
            OfflineModelConfig model = OfflineModelConfig.builder()
                    .setWhisper(whisper)
                    .setTokens(new File(dir, FILES[2]).getAbsolutePath())
                    .setNumThreads(4)
                    .setDebug(false)
                    .build();
            OfflineRecognizerConfig config = OfflineRecognizerConfig.builder()
                    .setOfflineModelConfig(model)
                    .setDecodingMethod("greedy_search")
                    .build();
            recognizer = new OfflineRecognizer(config);
            return true;
        } catch (Throwable e) {
            recognizer = null;
            return false;
        }
    }

    public String transcribe(float[] samples) {
        if (recognizer == null) return "";
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, 16000);
            recognizer.decode(stream);
            String text = recognizer.getResult(stream).getText();
            return text == null ? "" : text.trim();
        } finally {
            stream.release();
        }
    }
}
