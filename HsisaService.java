package ma.hsisa.assistant;

import android.accessibilityservice.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.*;
import android.speech.*;
import android.util.Base64;
import android.view.*;
import android.view.accessibility.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class HsisaService extends AccessibilityService {
    public static HsisaService instance;
    private WindowManager wm;
    private Button mic;
    private SpeechRecognizer sr;
    private SpeechRecognizer nameSr;
    private boolean always = false, autoTikTok = false, forceOnce = false, executed = false;
    private boolean numbersShown = false;
    private boolean naming = false;
    private boolean searching = false, searchFailed = false;
    private int runToken = 0;
    private int listenToken = 0;
    private int placeCount = 0;
    private String placePkg = "", placeSig = "";
    private String pendingText;
    private OfflineRecognizer whisper;
    private final java.util.concurrent.ExecutorService asr =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean whisperReady = false;
    private volatile boolean recording = false;
    private volatile boolean whisperBusy = false;
    private static final String MODEL_BASE =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-medium/resolve/main/";
    private static final String[] MODEL_FILES = {
            "medium-encoder.int8.onnx",
            "medium-decoder.int8.onnx",
            "medium-tokens.txt"
    };
    private final Runnable pendingRun = () -> {
        if (pendingText != null && !executed) {
            executed = true;
            toast(pendingText);
            run(pendingText);
            if (sr != null) sr.cancel();
            this.handler.postDelayed(this::listenOnce, 150);
        }
    };
    private final List<String> placeQueue = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listenRunnable = this::listenOnce;
    private final List<View> badges = new ArrayList<>();
    private final List<float[]> myButtons = new ArrayList<>();
    private final List<View> savedDots = new ArrayList<>();
    private final List<View> elementViews = new ArrayList<>();
    private View placeDot, placePanel;

    @Override public void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        mic = new Button(this);
        mic.setText("🎤"); mic.setTextSize(22);
        setMicColor(false);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                170, 170, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.END; p.x = 30; p.y = 260;
        mic.setOnClickListener(v -> {
            if (!always) startAlways();
            else if (musicPlaying() && !whisperReady) { forceOnce = true; listenOnce(); }
            else stopAlways();
        });
        wm.addView(mic, p);
        handler.postDelayed(this::startAlways, 1000);
    }

    private void setMicColor(boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(on ? Color.rgb(46,204,113) : Color.rgb(0,150,136));
        mic.setBackground(bg);
    }

    private void startAlways() {
        if (always) return;
        always = true; setMicColor(true);
        toast("كنسمعك، غير هضر");
        listenOnce(); // سمع Google: خفيف، بلا تحميل
    }

    private void stopAlways() {
        always = false; autoTikTok = false; setMicColor(false);
        recording = false;
        handler.removeCallbacks(listenRunnable);
        if (sr != null) { sr.cancel(); sr.destroy(); sr = null; }
        toast("طفيت السماع");
    }

    private boolean musicPlaying() {
        String p = pkg();
        if (!(p.contains("musically") || p.contains("tiktok") || p.contains("spotify")
                || p.contains("lark") || p.contains("music"))) return false;
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        return am != null && am.isMusicActive();
    }

    private void muteBeep(boolean mute) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        int dir = mute ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE;
        try {
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0);
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0);
        } catch (Exception ignored) {}
    }

    private String stripFillers(String n) {
        String[] fillers = {"دخل", "ادخل", "عند", "سير", "مشي", "دير", "برك", "على",
                "صوني", "فتح", "حل", "بغيت", "عافاك", "ليا", "ليه", "ليها", "في", "ل",
                "رقم", "نمره", "النمره", "واحد"};
        StringBuilder sb = new StringBuilder();
        for (String word : n.split(" ")) {
            boolean filler = false;
            for (String f : fillers) if (word.equals(f)) { filler = true; break; }
            if (!filler) sb.append(word).append(' ');
        }
        return sb.toString().trim();
    }

    private AccessibilityNodeInfo appRoot() {
        try {
            for (AccessibilityWindowInfo win : getWindows()) {
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null || root.getPackageName() == null) continue;
                String p = root.getPackageName().toString().toLowerCase();
                if (p.equals(getPackageName()) || isKeyboardPkg(p)) continue;
                if (win.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) return root;
            }
        } catch (Exception ignored) {}
        return getRootInActiveWindow();
    }

    private String sigCache = "";
    private long sigTime = 0;

    private String screenSignature() {
        if (SystemClock.uptimeMillis() - sigTime < 500) return sigCache;
        Set<String> words = new TreeSet<>();
        collectHeader(appRoot(), words);
        sigTime = SystemClock.uptimeMillis();
        sigCache = String.join(" ", words);
        return sigCache;
    }

    private void collectHeader(AccessibilityNodeInfo node, Set<String> words) {
        if (node == null) return;
        Rect r = new Rect(); node.getBoundsInScreen(r);
        int h = realSize().y;
        boolean header = r.top < h * 0.18 && r.bottom > 0;
        boolean footer = r.bottom > h * 0.90;
        if ((header || footer) && node.isVisibleToUser()) {
            String s = norm(String.valueOf(node.getText()) + " " + node.getContentDescription());
            for (String word : s.split(" ")) {
                if (word.length() >= 2 && !word.matches("[0-9:]+")) words.add(word);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++)
            collectHeader(node.getChild(i), words);
    }

    private boolean sameAppFamily(String savedPkg, String nowPkg) {
        if (savedPkg.equals(nowPkg)) return true;
        String[] families = {"whatsapp", "instagram", "facebook", "katana",
                "telegram", "musically", "tiktok", "discord", "youtube"};
        for (String family : families)
            if (savedPkg.contains(family) && nowPkg.contains(family)) return true;
        return false;
    }

    private boolean tapAllowedHere(String value) {
        String[] p = value.split(",");
        if (p.length < 3 || p[2].isEmpty()) return true;
        if (!sameAppFamily(p[2], pkg())) return false;
        if (p.length < 4 || p[3].isEmpty()) return true;
        String[] words = dec(p[3]).split(" ");
        Set<String> now = new HashSet<>(Arrays.asList(screenSignature().split(" ")));
        int hit = 0;
        for (String w : words) if (now.contains(w)) hit++;
        return hit >= words.length * 0.6;
    }

    private int countTapButtons(boolean allowedOnly) {
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        Set<String> seen = new HashSet<>();
        int count = 0;
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3 || !parts[1].equals("TAP")) continue;
            String[] xy = parts[2].split(",");
            String key = parts[0] + xy[0] + "," + xy[1];
            if (seen.contains(key)) continue;
            seen.add(key);
            if (!allowedOnly || tapAllowedHere(parts[2])) count++;
        }
        return count;
    }

    private String customMatch(String n) {
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        String stripped = stripFillers(n);
        String sentence = clean(n);
        String shortName = clean(stripped);
        String noType = clean(stripped.replaceFirst("^(سيرفر|فويس) ", ""));
        int num = numberIn(n);
        String nowPkg = pkg();
        String bestLine = null; double bestScore = 0.59; boolean bestIsElement = false;
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3) continue;
            boolean isElement = parts[1].equals("ELEMENT");
            boolean isButton = isElement || parts[1].equals("TAP");
            if (parts[1].equals("TAP") && !tapAllowedHere(parts[2])) continue;
            if (isElement && !sameAppFamily(parts[2].split(",", 2)[0], nowPkg)) continue;
            String name = clean(stripFillers(norm(parts[0])));
            if (name.isEmpty()) continue;
            double score;
            if (name.equals(shortName) || name.equals(sentence) || name.equals(noType)) score = 1.0;
            else if (num > 0 && name.equals(String.valueOf(num))) score = 1.0;
            else if (num > 0 && name.endsWith(String.valueOf(num)) && shortName.length() > 1
                    && name.startsWith(shortName.replaceAll("[0-9]", ""))) score = 1.0;
            else if (isButton) continue; // سمية قريبة ما كتكفيش
            else if (sentence.contains(name)) score = 0.95;
            else score = similarity(name, shortName);
            if (score > bestScore || (score == bestScore && isElement && !bestIsElement)) {
                bestScore = score; bestLine = line; bestIsElement = isElement;
            }
        }
        return bestLine;
    }

    private List<String> splitSteps(String text) {
        String t = text.trim();
        if (t.startsWith("صيفط") || t.startsWith("كتب "))
            return new ArrayList<>(Collections.singletonList(t));
        int cut = -1;
        for (String m : new String[]{"صيفطلو", "صيفط ", "كتب "}) {
            int i = t.indexOf(m);
            if (i > 0 && (cut < 0 || i < cut)) cut = i;
        }
        if (cut > 0) {
            String head = t.substring(0, cut).trim();
            if (head.endsWith("و")) head = head.substring(0, head.length() - 1).trim();
            List<String> steps = splitSteps(head);
            steps.add(t.substring(cut).trim());
            return steps;
        }
        String padded = " " + t.replaceAll("[.،,!؟?؛]+", " ")
                .replace('أ', 'ا').replace('آ', 'ا').replace("اتصل", "صوني") + " ";
        String[] raw = padded.split("\\s+ومن بعد\\s+|\\s+من بعد\\s+|\\s+ثم\\s+|\\s+عاد\\s+|\\s+و\\s+"
                + "|\\s+و?(?=(?:دخل|ادخل|فتح|حل|سير|مشي|برك|صوني|رجع|خرج|هبط|نزل|طلع)(?:\\s|$))");
        List<String> steps = new ArrayList<>();
        for (String part : raw) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String n = norm(p);
            if (numberIn(n) > 0 && !n.contains("دخل") && !n.contains("برك")
                    && !n.contains("رقم") && !n.contains("حلقه") && !n.contains("فصل")
                    && !n.contains("سيرفر") && !n.contains("فويس"))
                p = "دخل عند " + p;
            steps.add(p);
        }
        return steps;
    }

    private boolean isCompleteCommand(String text) {
        for (String step : splitSteps(text))
            if (isCompleteOne(step)) return true;
        return false;
    }

    private boolean isCompleteOne(String text) {
        String n = norm(text);
        if (n.contains("رجع") || n.contains("خرج") || n.contains("حيدهم")) return true;
        if (n.contains("صيفط") || n.contains("كتب ") || n.contains("قلب على")) return true;
        if (n.matches("(برك|بارك|كليكي) .*")) return true;
        if (n.contains("صوني") || n.contains("عند") || n.contains("هبط")
                || n.contains("طلع") || n.contains("الكلافي")) return true;
        if (customMatch(n) != null) return true;
        if (n.contains("حيد الارقام") || n.contains("مسح الارقام")) return true;
        if (n.contains("ارقام") || n.contains("رسائل") || n.contains("ريلز")
                || n.contains("فيديو") || n.contains("سيرفر") || n.contains("فويس")
                || n.contains("شات")) return true;
        if (n.equals("طلع") || n.equals("نزل") || n.equals("رقم") || n.equals("هبط")
                || n.contains("شويه")) return true;
        if ((n.contains("دخل") || n.contains("برك")) && numberIn(n) > 0) return true;
        return appInSentence(n) != null && (n.contains("دخل") || n.contains("سير")
                || n.contains("مشي") || n.contains("فتح") || n.contains("حل"));
    }

    private void createRecognizer() {
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onResults(Bundle b) {
                handler.removeCallbacks(pendingRun);
                if (!executed && !naming) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty()) {
                        String best = r.get(0);
                        int bestScore = -1;
                        for (String alt : r) {
                            int score = 0;
                            for (String step : splitSteps(alt))
                                if (isCompleteOne(step)) score += 10;
                            score += Math.min(alt.length(), 9);
                            if (score > bestScore) { bestScore = score; best = alt; }
                        }
                        toast(best); run(best);
                    }
                }
                restart(50);
            }
            public void onPartialResults(Bundle b) {
                if (executed || naming) return;
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty() || r.get(0).equals(pendingText)) return;
                pendingText = r.get(0);
                handler.removeCallbacks(pendingRun);
                if (isCompleteCommand(pendingText)) handler.postDelayed(pendingRun, 800);
            }
            public void onError(int e) {
                handler.removeCallbacks(pendingRun);
                if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                    toast("عطي صلاحية الميكرو لـ Hsisa");
                restart(50);
            }
            public void onReadyForSpeech(Bundle b) { executed = false; pendingText = null; }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onEvent(int e, Bundle b) {}
        });
    }

    private void listenOnce() {
        if (!always || naming || whisperReady || whisperBusy) return;
        if (musicPlaying() && !forceOnce) {
            handler.removeCallbacks(listenRunnable);
            handler.postDelayed(listenRunnable, 2000);
            return;
        }
        forceOnce = false;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("الميكرو ما خدامش"); return; }
        if (sr == null) createRecognizer();
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-MA");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L);
        // السميات المسجلة باش يسمعهم مزيان (Android 13+)
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (String line : getSharedPreferences("hsisa", MODE_PRIVATE)
                .getString("commands", "").split("\n")) {
            String name = line.split("\\|", 2)[0].trim();
            if (!name.isEmpty()) names.add(name);
        }
        Collections.addAll(names, "دخل", "دخل عند", "ومن بعد", "برك على", "صوني", "رجع", "هبط شوية", "طلع شوية");
        i.putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", new ArrayList<>(names));
        muteBeep(true);
        try { sr.startListening(i); } catch (Exception e) { restart(300); }
        handler.postDelayed(() -> muteBeep(false), 400);
        int token = ++listenToken;
        handler.postDelayed(() -> {
            if (always && !naming && token == listenToken && sr != null && !executed) {
                sr.cancel();
                restart(100);
            }
        }, 20000);
    }

    private void restart(long d) {
        if (!always || naming || whisperReady || whisperBusy) return;
        handler.removeCallbacks(listenRunnable);
        handler.postDelayed(listenRunnable, d);
    }

    private void startNameListening(EditText nameField, Button saveButton) {
        naming = true;
        handler.removeCallbacks(listenRunnable);
        if (sr != null) sr.cancel();
        toast("قول السمية دابا");
        if (nameSr != null) { nameSr.destroy(); nameSr = null; }
        nameSr = SpeechRecognizer.createSpeechRecognizer(this);
        nameSr.setRecognitionListener(new RecognitionListener() {
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                naming = false;
                if (r != null && !r.isEmpty()) {
                    String heard = norm(r.get(0))
                            .replace("سميه ", "").replace("سمي ", "")
                            .replace("اسمه ", "").replace("سميتو ", "").trim();
                    int num = numberIn(heard);
                    if (num > 0 && heard.split(" ").length <= 2)
                        heard = String.valueOf(num);
                    if (!heard.isEmpty()) {
                        nameField.setText(heard);
                        toast("السمية: " + heard);
                        saveButton.performClick();
                    }
                }
                restart(300);
            }
            public void onError(int e) {
                naming = false;
                toast("ما سمعتكش، عاود برك على سمي بصوتك");
                restart(300);
            }
            public void onReadyForSpeech(Bundle b) {}
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onPartialResults(Bundle b) {}
            public void onEvent(int e, Bundle b) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-MA");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L);
        muteBeep(true);
        handler.postDelayed(() -> {
            try { nameSr.startListening(i); }
            catch (Exception e) { naming = false; restart(300); }
            handler.postDelayed(() -> muteBeep(false), 400);
        }, 350);
    }

    private void autoSwipe() {
        if (!autoTikTok || !always) return;
        if (pkg().contains("musically") || pkg().contains("tiktok")) swipeUp();
        handler.postDelayed(this::autoSwipe, 15000);
    }

    private String pkg() {
        AccessibilityNodeInfo r = appRoot();
        return r == null || r.getPackageName() == null ? "" : r.getPackageName().toString().toLowerCase();
    }

    private boolean isKeyboardPkg(String p) {
        return p.contains("inputmethod") || p.contains("gboard")
                || p.contains("keyboard") || p.contains("swiftkey");
    }

    private long lastScan = 0;

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (placePanel == null) return;
        long time = SystemClock.uptimeMillis();
        if (time - lastScan < 2000) return;
        lastScan = time;
        String p = pkg();
        if (p.isEmpty() || isKeyboardPkg(p) || p.equals(getPackageName())) return;
        placePkg = p;
        placeSig = screenSignature();
    }

    private String afterWord(String t, String word) {
        int i = norm(t).indexOf(norm(word));
        if (i < 0) return t;
        return t.substring(Math.min(t.length(), i + word.length())).trim();
    }

    public void run(String text) {
        if (text == null) return;
        if (searching && !isCompleteCommand(text)) return;
        searching = false; searchFailed = false;
        runStep(splitSteps(text), 0, ++runToken);
    }

    private int stepTries = 0;

    private void runStep(List<String> steps, int i, int token) {
        if (token != runToken || i >= steps.size()) return;
        String n = norm(steps.get(i));
        if (i > 0 && stepTries < 12 && n.contains("عند") && numberIn(n) < 0
                && appInSentence(n) == null && customMatch(n) == null) {
            stepTries++; // التطبيق مازال كيتحل
            handler.postDelayed(() -> runStep(steps, i, token), 400);
            return;
        }
        stepTries = 0;
        runOne(steps.get(i));
        handler.postDelayed(() -> waitStep(steps, i + 1, token), 400);
    }

    private void waitStep(List<String> steps, int i, int token) {
        if (token != runToken) return;
        if (searching) { handler.postDelayed(() -> waitStep(steps, i, token), 500); return; }
        if (!searchFailed) runStep(steps, i, token);
    }

    private void runOne(String text) {
        if (text == null) return;
        String t = text.trim(), n = norm(t);

        if (n.contains("حيدهم") || n.contains("حيد الارقام") || n.contains("مسح الارقام")
                || n.contains("خفي الارقام") || n.contains("حيد الكلافي")) {
            clearBadges(); myButtons.clear();
            performGlobalAction(GLOBAL_ACTION_BACK);
            toast("حيدتهم"); return;
        }
        if (n.contains("رجع") || n.contains("ارجع") || n.contains("رجوع")) {
            if (placePanel != null) { stopPlacing(); return; }
            clearBadges(); myButtons.clear();
            if (!performGlobalAction(GLOBAL_ACTION_BACK)) {
                Point size = realSize();
                swipe(5, size.y / 2, size.x / 2, size.y / 2);
            }
            return;
        }
        if (n.contains("خرج") && !n.contains("خرج الفيديو")) {
            if (placePanel != null) stopPlacing();
            clearBadges(); myButtons.clear();
            performGlobalAction(GLOBAL_ACTION_HOME); return;
        }
        if (n.contains("ارقام")) { showMyNumbers(); return; }

        if ((n.contains("هبط") || n.contains("نزل")) && n.contains("شويه")) {
            Point size = realSize();
            swipe(size.x / 2, (int) (size.y * 0.70f), size.x / 2, (int) (size.y * 0.45f));
            return;
        }
        if (n.contains("طلع") && n.contains("شويه")) {
            Point size = realSize();
            swipe(size.x / 2, (int) (size.y * 0.45f), size.x / 2, (int) (size.y * 0.70f));
            return;
        }

        if (runCustom(n)) return;
        if (n.matches("(دخل|ادخل) .*") && !n.contains("عند") && numberIn(n) < 0) {
            String app = appInSentence(n);
            if (app == null || app.equals("Settings")) {
                String wanted = clean(n.substring(n.indexOf(' ') + 1));
                List<AccessibilityNodeInfo> labels = new ArrayList<>();
                collectLabels(appRoot(), labels);
                for (AccessibilityNodeInfo node : labels) {
                    if (clean(nodeLabel(node)).equals(wanted)) { fingerTap(node); return; }
                }
            }
        }
        if (n.matches("(برك|بارك|كليكي) .*") && numberIn(n) < 0) {
            String target = n.substring(n.indexOf(' ') + 1).replaceFirst("^(على|علي|عل) ", "");
            pressText(target, 0, runToken);
            return;
        }
        if (n.contains("عند") && numberIn(n) < 0 && appInSentence(n) == null) {
            searchFailed = true;
            toast("ما مسجلش: " + stripFillers(n));
            return;
        }
        if (n.contains("صوني") && (n.contains("فيديو") || n.contains("video"))) {
            pressCall(0, runToken, "video call", "مكالمة فيديو"); return;
        }

        if (n.contains("سيرفر")) {
            searchFailed = true;
            toast("ما عنديش هاد السيرفر، سجلو بسميتو");
            return;
        }
        if (n.contains("شات") || n.contains("chat")) {
            searchWords("شات", 0, runToken, "chat", "شات", "دردشه", "general");
            return;
        }
        if (n.contains("فويس")) {
            searchWords("فويس", 0, runToken, "voice", "فويس", "صوتي", "voice channel");
            return;
        }

        if (n.contains("صيفط ") || n.contains("صيفطلو ")) {
            String msg = afterWord(t, n.contains("صيفطلو") ? "صيفطلو" : "صيفط");
            if (norm(msg).startsWith("ليه ") || norm(msg).startsWith("ليها "))
                msg = msg.substring(msg.indexOf(' ') + 1);
            if (!msg.isEmpty()) {
                type(msg);
                handler.postDelayed(this::send, 3500);
                return;
            }
        }

        if ((n.contains("دخل") || n.contains("ادخل") || n.contains("سير عند") || n.contains("مشي عند")
                || n.contains("برك") || n.contains("رقم")) && numberIn(n) > 0
                && !n.contains("حلقه") && !n.contains("فصل") && !n.contains("فويس")) {
            int num = numberIn(n);
            toast("الأزرار هنا: " + countTapButtons(true)
                    + " من " + countTapButtons(false));
            if (myButtons.isEmpty()) showMyNumbers();
            handler.postDelayed(() -> clickMyNumber(num), 300);
            return;
        }

        if (n.contains("قلب") && n.contains("على")) {
            String q = afterAla(t);
            String p = pkg();
            if (n.contains("يوتيوب")) youtube(q);
            else if (p.contains("youtube") || p.contains("vending") || p.contains("snaptube")
                    || p.contains("chrome") || p.contains("via") || p.contains("discord")) typeSearch(q);
            else google(q);
            return;
        }
        if (n.contains("كتب ")) { type(afterWord(t, "كتب")); return; }
        if (n.contains("الكلافي")) { openKeyboard(); return; }

        if (n.contains("مشروع جديد")) { clickWords("new project", "مشروع جديد", "new"); return; }
        if (n.contains("زيد فيديو") || n.contains("زيد تصويره") || n.contains("زيد صوره")) {
            clickWords("add", "إضافة", "videos", "photos", "فيديو"); return;
        }
        if (n.contains("قص هنا") || n.equals("قص")) { clickWords("split", "تقسيم", "قص"); return; }
        if (n.contains("زيد نص")) { clickWords("text", "نص", "add text"); return; }
        if (n.contains("زيد موسيقي") || n.contains("زيد موسيقى")) {
            clickWords("audio", "music", "sounds", "الصوت", "موسيقى"); return;
        }
        if (n.contains("زيد صوت")) { clickWords("audio", "voiceover", "الصوت", "تسجيل"); return; }
        if (n.contains("ملصقات") || n.contains("ستيكر")) { clickWords("stickers", "ملصقات"); return; }
        if (n.contains("تاثيرات") || n.contains("تأثيرات")) { clickWords("effects", "تأثيرات"); return; }
        if (n.contains("انتقال")) { clickWords("transition", "انتقال"); return; }
        if (n.contains("سرعه") || n.contains("سرعة")) { clickWords("speed", "السرعة"); return; }
        if (n.contains("فلتر")) { clickWords("filter", "فلاتر", "adjust"); return; }
        if (n.contains("حفظ") || n.contains("تصدير") || n.contains("خرج الفيديو")) {
            clickWords("export", "تصدير", "حفظ", "save"); return;
        }

        if (n.contains("ريلز")) { goReels(); return; }
        if (n.contains("رسائل") || n.contains("ميساج") || n.contains("ميساجات")) {
            if (!clickWords("direct", "messages", "messenger", "الرسائل"))
                {
                if (pkg().contains("instagram")) tapAt(0.92f, 0.055f);
                else tapAt(0.50f, 0.935f);
            }
            return;
        }
        if (n.contains("حلقات")) { clickWords("episodes", "الحلقات", "حلقات"); return; }
        if (n.contains("فصول")) { clickWords("chapters", "الفصول", "فصول"); return; }

        if (n.contains("صوني") && n.contains("كاميرا")) { pressCall(0, runToken, "video call", "مكالمة فيديو"); return; }
        if (n.contains("صوني")) { pressCall(0, runToken, "voice call", "مكالمة صوتية", "اتصال"); return; }
        if (n.contains("ستريم")) { clickWords("go live", "stream", "بث مباشر", "بدء البث"); return; }
        if (n.contains("صاوب روم") || n.contains("دير روم")) { makeRoom(n.contains("اوفلاين") || n.contains("اوف لاين")); return; }

        if (n.contains("طلع بوحدك")) { autoTikTok = true; toast("غادي يطلع بوحدو"); handler.postDelayed(this::autoSwipe, 15000); return; }
        if (n.contains("وقف الطلوع")) { autoTikTok = false; toast("وقفت الطلوع"); return; }

        if (n.contains("دقيقه")) { seekMinute(numberIn(n)); return; }
        if (n.contains("حلقه") && numberIn(n) > 0) { clickWords(String.valueOf(numberIn(n))); return; }
        if (n.contains("فصل") && numberIn(n) > 0) { clickWords(String.valueOf(numberIn(n))); return; }

        String app = appInSentence(n);
        if (app != null && (n.contains("دخل") || n.contains("فتح") || n.contains("سير")
                || n.contains("مشي") || n.contains("حل"))) { openApp(app); return; }

        if (n.contains("فيديو")) {
            if (!clickWords("watch", "videos", "video", "فيديو", "مشاهدة", "reels")) goReels();
            return;
        }
        if (n.contains("طلع")) { swipeUp(); return; }
        if (n.contains("نزل") || n.contains("هبط")) { swipeDown(); return; }
        if (n.equals("رقم")) { showMyNumbers(); return; }
        if (numberIn(n) > 0 && n.split(" ").length <= 3) {
            int num = numberIn(n);
            if (myButtons.isEmpty()) showMyNumbers();
            handler.postDelayed(() -> clickMyNumber(num), 300);
            return;
        }
        if (n.contains("صيفط") || n.contains("ارسال")) { send(); return; }
        if (n.contains("ساليت")) { clearBadges(); performGlobalAction(GLOBAL_ACTION_BACK); return; }
    }

    private Point realSize() {
        Point size = new Point();
        wm.getDefaultDisplay().getRealSize(size);
        return size;
    }

    private void startQueue(EditText nameField, TextView hint, String... names) {
        placeQueue.clear();
        for (int i = 1; i < names.length; i++) placeQueue.add(names[i]);
        nameField.setText(names[0]);
        hint.setText("حط " + names[0] + " في بلاصتو وبرك سجل وزيد");
        toast("حط " + names[0]);
    }

    public void startPlacing() {
        stopPlacing();
        placeCount = 0;
        placeQueue.clear();
        placePkg = pkg();
        placeSig = screenSignature();
        Point size = realSize();
        int w = size.x, h = size.y;

        TextView dot = new TextView(this);
        dot.setText("●"); dot.setTextColor(Color.RED); dot.setTextSize(40);
        dot.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.argb(90, 255, 0, 0));
        circle.setStroke(5, Color.RED);
        dot.setBackground(circle);

        WindowManager.LayoutParams dp = new WindowManager.LayoutParams(180, 180,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        dp.gravity = Gravity.TOP | Gravity.START;
        dp.x = w / 2 - 90; dp.y = h / 2 - 90;

        dot.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY; int startX, startY;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX(); downY = e.getRawY();
                    startX = dp.x; startY = dp.y;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    dp.x = startX + (int) (e.getRawX() - downX);
                    dp.y = startY + (int) (e.getRawY() - downY);
                    wm.updateViewLayout(dot, dp);
                }
                return true;
            }
        });
        placeDot = dot;
        wm.addView(dot, dp);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(30, 25, 30, 25);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(Color.rgb(30, 30, 30)); pbg.setCornerRadius(35);
        panel.setBackground(pbg);

        TextView hint = new TextView(this);
        hint.setText("جر النقطة فوق السمية بضبط، سميها بسميتها");
        hint.setTextColor(Color.WHITE); hint.setTextSize(16);
        panel.addView(hint);

        EditText name = new EditText(this);
        name.setHint("سمية الزر، مثلا جنرال ولا حسام");
        name.setTextColor(Color.WHITE); name.setHintTextColor(Color.GRAY);
        name.setTextSize(18);
        panel.addView(name);

        LinearLayout row = new LinearLayout(this);
        Button voice = new Button(this); voice.setText("🎤 سمي بصوتك"); voice.setTextSize(17);
        Button save = new Button(this); save.setText("سجل وزيد"); save.setTextSize(17);
        Button done = new Button(this); done.setText("ساليت"); done.setTextSize(17);
        row.addView(voice, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(save, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(done, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(row);

        LinearLayout rowScroll = new LinearLayout(this);
        Button scrollDownBtn = new Button(this); scrollDownBtn.setText("⬇ هبط شوية"); scrollDownBtn.setTextSize(17);
        Button scrollUpBtn = new Button(this); scrollUpBtn.setText("⬆ طلع شوية"); scrollUpBtn.setTextSize(17);
        rowScroll.addView(scrollDownBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowScroll.addView(scrollUpBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(rowScroll);

        LinearLayout rowReady = new LinearLayout(this);
        Button numbers = new Button(this); numbers.setText("أرقام 1-15"); numbers.setTextSize(15);
        Button whatsapp = new Button(this); whatsapp.setText("أزرار واتساب"); whatsapp.setTextSize(15);
        Button servers = new Button(this); servers.setText("سيرفرات ديسكورد"); servers.setTextSize(15);
        rowReady.addView(numbers, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowReady.addView(whatsapp, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowReady.addView(servers, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(rowReady);

        LinearLayout rowReady2 = new LinearLayout(this);
        Button voices = new Button(this); voices.setText("فويسات 1-25 واجدين"); voices.setTextSize(15);
        rowReady2.addView(voices, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(rowReady2);

        LinearLayout row2 = new LinearLayout(this);
        Button hideKb = new Button(this); hideKb.setText("حيد الكلافي"); hideKb.setTextSize(17);
        Button back = new Button(this); back.setText("رجع"); back.setTextSize(17);
        Button cancel = new Button(this); cancel.setText("حيد"); cancel.setTextSize(17);
        row2.addView(hideKb, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(back, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(row2);

        scrollDownBtn.setOnClickListener(v -> {
            Point s = realSize();
            swipe(s.x / 2, (int) (s.y * 0.60f), s.x / 2, (int) (s.y * 0.30f));
        });
        scrollUpBtn.setOnClickListener(v -> {
            Point s = realSize();
            swipe(s.x / 2, (int) (s.y * 0.30f), s.x / 2, (int) (s.y * 0.60f));
        });

        voice.setOnClickListener(v -> startNameListening(name, save));
        numbers.setOnClickListener(v -> startQueue(name, hint,
                "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                "11", "12", "13", "14", "15"));
        whatsapp.setOnClickListener(v -> startQueue(name, hint,
                "ابل فيديو", "ابل صوت", "صوني", "كاميرا", "ميكرو", "صيفط"));
        servers.setOnClickListener(v -> startQueue(name, hint,
                "سيرفر 1", "سيرفر 2", "سيرفر 3", "سيرفر 4", "سيرفر 5",
                "سيرفر 6", "سيرفر 7", "سيرفر 8", "سيرفر 9", "سيرفر 10"));
        voices.setOnClickListener(v -> {
            String[] names = new String[25];
            for (int i = 0; i < 25; i++) names[i] = "فويس " + (i + 1);
            startQueue(name, hint, names);
        });

        hideKb.setOnClickListener(v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(name.getWindowToken(), 0);
            name.clearFocus();
        });
        back.setOnClickListener(v -> {
            stopPlacing();
            performGlobalAction(GLOBAL_ACTION_BACK);
        });

        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { toast("كتب ولا قول السمية أولا"); return; }
            int[] loc = new int[2];
            dot.getLocationOnScreen(loc);
            float fx = (loc[0] + 90f) / w;
            float fy = (loc[1] + 90f) / h;
            String bound = saveTapButton(n, fx, fy);
            placeCount++;
            showSavedDot(placeCount, loc[0] + 42, loc[1] + 42);
            dp.x = w / 2 - 90; dp.y = h / 2 - 90;
            wm.updateViewLayout(dot, dp);
            if (!placeQueue.isEmpty()) {
                String next = placeQueue.remove(0);
                name.setText(next);
                hint.setText("حط " + next + " في بلاصتو وبرك سجل وزيد");
                toast("تسجل " + n + " مربوط بـ " + bound + "، دابا حط " + next);
            } else {
                name.setText("");
                hint.setText("ساليتي الواجدين، برك ساليت ولا سمي بصوتك");
                toast("تسجل " + n + " مربوط بـ " + bound);
            }
        });
        done.setOnClickListener(v -> {
            stopPlacing();
            toast("صاوبتي " + placeCount + " ديال الأزرار، دابا قول سمياتهم بصوتك");
        });
        cancel.setOnClickListener(v -> stopPlacing());

        WindowManager.LayoutParams pp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        pp.gravity = Gravity.BOTTOM;
        pp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        Button move = new Button(this);
        move.setText("⬆⬇ بدل بلاصة اللوحة"); move.setTextSize(16);
        panel.addView(move, 0);
        move.setOnClickListener(v -> {
            pp.gravity = pp.gravity == Gravity.BOTTOM ? Gravity.TOP : Gravity.BOTTOM;
            wm.updateViewLayout(panel, pp);
        });
        placePanel = panel;
        wm.addView(panel, pp);
    }

    private void showSavedDot(int number, int x, int y) {
        TextView badge = new TextView(this);
        badge.setText(String.valueOf(number));
        badge.setTextColor(Color.WHITE); badge.setTextSize(18);
        badge.setTypeface(null, Typeface.BOLD); badge.setGravity(Gravity.CENTER);
        GradientDrawable c = new GradientDrawable();
        c.setShape(GradientDrawable.OVAL); c.setColor(Color.rgb(46,204,113)); c.setStroke(4, Color.WHITE);
        badge.setBackground(c);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(96, 96,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x; lp.y = y;
        wm.addView(badge, lp);
        savedDots.add(badge);
    }

    private void stopPlacing() {
        placeQueue.clear();
        if (placeDot != null) { try { wm.removeView(placeDot); } catch (Exception ignored) {} placeDot = null; }
        if (placePanel != null) { try { wm.removeView(placePanel); } catch (Exception ignored) {} placePanel = null; }
        for (View v : new ArrayList<>(savedDots)) try { wm.removeView(v); } catch (Exception ignored) {}
        savedDots.clear();
        if (always && sr != null && !naming && !whisperReady) { sr.cancel(); restart(200); }
    }

    private String nodeLabel(AccessibilityNodeInfo node) {
        String text = node.getText() == null ? "" : node.getText().toString().trim();
        if (text.length() >= 2) return text;
        String desc = node.getContentDescription() == null ? ""
                : node.getContentDescription().toString().trim();
        return desc;
    }

    private void collectAtPoint(AccessibilityNodeInfo node, int x, int y,
                                List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        Rect r = new Rect(); node.getBoundsInScreen(r);
        if (r.contains(x, y) && nodeLabel(node).length() >= 2) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++)
            collectAtPoint(node.getChild(i), x, y, out);
    }

    private AccessibilityNodeInfo pickBoundNode(String buttonName, int x, int y) {
        List<AccessibilityNodeInfo> at = new ArrayList<>();
        collectAtPoint(appRoot(), x, y, at);
        AccessibilityNodeInfo best = null;
        long bestArea = Long.MAX_VALUE;
        for (AccessibilityNodeInfo node : at) {
            Rect r = new Rect(); node.getBoundsInScreen(r);
            long area = (long) r.width() * r.height();
            if (area < bestArea) { bestArea = area; best = node; }
        }
        if (best != null) return best;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectLabels(appRoot(), all);
        long bestDist = Long.MAX_VALUE;
        for (AccessibilityNodeInfo node : all) {
            Rect r = new Rect(); node.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) continue;
            int dx = x < r.left ? r.left - x : x > r.right ? x - r.right : 0;
            int dy = y < r.top ? r.top - y : y > r.bottom ? y - r.bottom : 0;
            long dist = (long) dx * dx + (long) dy * dy;
            if (dist < bestDist) { bestDist = dist; best = node; }
        }
        return bestDist <= 120L * 120L ? best : null;
    }

    private boolean onScreen(AccessibilityNodeInfo node) {
        Rect r = new Rect(); node.getBoundsInScreen(r);
        Point size = realSize();
        return r.bottom > 0 && r.top < size.y && r.right > 0 && r.left < size.x;
    }

    private void collectElements(AccessibilityNodeInfo node, String wanted,
                                 List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        if (onScreen(node) && norm(nodeLabel(node)).equals(wanted)) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++)
            collectElements(node.getChild(i), wanted, out);
    }

    private void collectLabels(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        if (onScreen(node) && nodeLabel(node).length() >= 2) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collectLabels(node.getChild(i), out);
    }

    private String[] neighbours(AccessibilityNodeInfo target) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectLabels(appRoot(), all);
        Rect t = new Rect(); target.getBoundsInScreen(t);
        String[] res = {"", ""};
        int up = Integer.MIN_VALUE, down = Integer.MAX_VALUE;
        for (AccessibilityNodeInfo node : all) {
            Rect r = new Rect(); node.getBoundsInScreen(r);
            if (r.left >= t.right || r.right <= t.left) continue;
            if (r.bottom <= t.top && r.bottom > up) { up = r.bottom; res[0] = norm(nodeLabel(node)); }
            if (r.top >= t.bottom && r.top < down) { down = r.top; res[1] = norm(nodeLabel(node)); }
        }
        return res;
    }

    private AccessibilityNodeInfo findElement(String label, boolean dup,
                                              String above, String below,
                                              float fx, float fy) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectElements(appRoot(), norm(label), all);
        if (all.isEmpty()) {
            // السمية تبدلات شوية (مثلا زاد ليها "متصل الآن")
            String wanted = norm(label);
            if (wanted.length() >= 3) {
                List<AccessibilityNodeInfo> labels = new ArrayList<>();
                collectLabels(appRoot(), labels);
                for (AccessibilityNodeInfo node : labels) {
                    String l = norm(nodeLabel(node));
                    if (l.startsWith(wanted + ",")) all.add(node);
                }
            }
        }
        if (all.isEmpty()) return null;
        if (!dup && all.size() == 1) return all.get(0);
        AccessibilityNodeInfo best = null; int bestScore = 0; boolean tie = false;
        for (AccessibilityNodeInfo node : all) {
            String[] nb = neighbours(node);
            int score = (!above.isEmpty() && above.equals(nb[0]) ? 1 : 0)
                    + (!below.isEmpty() && below.equals(nb[1]) ? 1 : 0);
            if (score > bestScore) { best = node; bestScore = score; tie = false; }
            else if (score == bestScore && score > 0) tie = true;
        }
        if (best != null && !tie) return best;
        return null; // جوج وما متأكدش: ما يبرك على والو
    }

    private String enc(String s) {
        return s.isEmpty() ? "-"
                : Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private String dec(String s) {
        if (s.equals("-")) return "";
        try { return new String(Base64.decode(s, Base64.NO_WRAP), StandardCharsets.UTF_8); }
        catch (Exception e) { return ""; }
    }

    private AccessibilityNodeInfo elementFromValue(String value) {
        String[] p = value.split(",");
        if (p.length < 2) return null;
        boolean isNew = p.length >= 7;
        return findElement(dec(p[1]), isNew && p[4].equals("1"),
                isNew ? dec(p[5]) : "", isNew ? dec(p[6]) : "",
                p.length > 3 ? Float.parseFloat(p[2]) : 0.5f,
                p.length > 3 ? Float.parseFloat(p[3]) : 0.5f);
    }

    private void clickNode(AccessibilityNodeInfo node) {
        Rect r = new Rect(); node.getBoundsInScreen(r);
        AccessibilityNodeInfo click = node;
        while (click != null && !click.isClickable()) click = click.getParent();
        if (click == null || !click.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            tap(r.centerX(), r.centerY());
    }

    private void swipeSearch(int attempt) {
        Point s = realSize();
        float from = attempt < 8 ? 0.35f : 0.70f;
        float to = attempt < 8 ? 0.70f : 0.35f;
        swipe(s.x / 2, (int) (s.y * from), s.x / 2, (int) (s.y * to));
    }

    private void searchWords(String name, int attempt, int token, String... words) {
        if (token != runToken) return;
        searching = true;
        AccessibilityNodeInfo node = findWords(appRoot(), words);
        if (node != null) { clickNode(node); searching = false; return; }
        if (attempt >= 26) {
            searching = false; searchFailed = true;
            toast("ما لقيتش " + name);
            return;
        }
        if (attempt == 0) toast("كنقلب على " + name);
        swipeSearch(attempt);
        handler.postDelayed(() -> searchWords(name, attempt + 1, token, words), 900);
    }

    private void fingerTap(AccessibilityNodeInfo node) {
        Rect r = new Rect(); node.getBoundsInScreen(r);
        tap(r.centerX(), r.centerY());
    }

    private void pressCall(int attempt, int token, String... words) {
        if (token != runToken) return;
        AccessibilityNodeInfo node = findWords(appRoot(), words);
        if (node != null) { clickNode(node); searching = false; return; }
        if (attempt >= 6) {
            searching = false; searchFailed = true;
            toast("ما لقيتش زر المكالمة");
            return;
        }
        searching = true;
        handler.postDelayed(() -> pressCall(attempt + 1, token, words), 500);
    }

    private void pressText(String target, int attempt, int token) {
        if (token != runToken) return;
        String wanted = clean(target);
        if (wanted.isEmpty()) return;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        try {
            for (AccessibilityWindowInfo win : getWindows()) {
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null || root.getPackageName() == null) continue;
                if (root.getPackageName().toString().equals(getPackageName())) continue;
                collectLabels(root, all);
            }
        } catch (Exception ignored) {}
        if (all.isEmpty()) collectLabels(appRoot(), all);
        AccessibilityNodeInfo best = null; int bestScore = 0;
        for (AccessibilityNodeInfo node : all) {
            String label = clean(nodeLabel(node));
            int score = label.equals(wanted) ? 2 : label.contains(wanted) ? 1 : 0;
            if (score > bestScore) { best = node; bestScore = score; }
        }
        if (best != null) { fingerTap(best); searching = false; return; }
        if (attempt >= 4) {
            searching = false; searchFailed = true;
            toast("ما لقيتش " + target);
            return;
        }
        searching = true;
        handler.postDelayed(() -> pressText(target, attempt + 1, token), 500);
    }

    private void searchElement(String name, String value) {
        searching = true;
        search(name, value, -3, runToken);
    }

    private void search(String name, String value, int attempt, int token) {
        if (token != runToken) return;
        AccessibilityNodeInfo node = elementFromValue(value);
        if (node != null) {
            clickNode(node);
            searching = false;
            return;
        }
        if (attempt < 0) {
            handler.postDelayed(() -> search(name, value, attempt + 1, token), 400);
            return;
        }
        if (attempt >= 26 || !sameAppFamily(value.split(",")[0], pkg())) {
            searching = false; searchFailed = true;
            toast("ما لقيتش " + name);
            return;
        }
        if (attempt == 0) {
            String[] p = value.split(",");
            toast("كنقلب على " + name + " مربوط بـ " + (p.length > 1 ? dec(p[1]) : ""));
        }
        swipeSearch(attempt);
        handler.postDelayed(() -> search(name, value, attempt + 1, token), 900);
    }

    private String saveTapButton(String name, float fx, float fy) {
        SharedPreferences sp = getSharedPreferences("hsisa", MODE_PRIVATE);
        String now = pkg();
        boolean usable = !(now.isEmpty() || isKeyboardPkg(now) || now.equals(getPackageName()));
        String usePkg = usable ? now : placePkg;
        String useSig = usable ? screenSignature() : placeSig;
        placePkg = usePkg;
        StringBuilder sb = new StringBuilder();
        for (String line : sp.getString("commands", "").split("\n")) {
            if (line.trim().isEmpty()) continue;
            String[] l = line.split("\\|", 3);
            if (l.length == 3 && clean(l[0]).equals(clean(name))) {
                String[] v = l[2].split(",");
                String old = l[1].equals("ELEMENT") ? v[0]
                        : l[1].equals("TAP") && v.length > 2 ? v[2] : null;
                if (old == null || sameAppFamily(old, usePkg)) continue;
            }
            sb.append(line).append("\n");
        }
        Point size = realSize();
        AccessibilityNodeInfo node = pickBoundNode(name, (int) (size.x * fx), (int) (size.y * fy));
        String bound = "البلاصة";
        if (node != null && nodeLabel(node).length() >= 2) {
            bound = nodeLabel(node);
            List<AccessibilityNodeInfo> same = new ArrayList<>();
            collectElements(appRoot(), norm(bound), same);
            String[] nb = neighbours(node);
            sb.append(name).append("|ELEMENT|").append(usePkg).append(",").append(enc(bound))
                    .append(",").append(fx).append(",").append(fy)
                    .append(",").append(same.size() > 1 ? "1" : "0")
                    .append(",").append(enc(nb[0])).append(",").append(enc(nb[1])).append("\n");
        } else {
            sb.append(name).append("|TAP|").append(fx).append(",").append(fy)
                    .append(",").append(usePkg).append(",")
                    .append(Base64.encodeToString(
                            useSig.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))
                    .append("\n");
        }
        sp.edit().putString("commands", sb.toString()).apply();
        return bound;
    }

    private void showMyNumbers() {
        clearBadges(); myButtons.clear();
        numbersShown = true;
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        Set<String> seen = new HashSet<>();
        Point size = realSize();
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3 || !parts[1].equals("TAP")) continue;
            if (!tapAllowedHere(parts[2])) continue;
            String[] xy = parts[2].split(",");
            String key = xy[0] + "," + xy[1];
            if (seen.contains(key)) continue;
            seen.add(key);
            float fx = Float.parseFloat(xy[0]);
            float fy = Float.parseFloat(xy[1]);
            myButtons.add(new float[]{fx, fy});
            showSavedDot(myButtons.size(),
                    (int) (size.x * fx) - 48, (int) (size.y * fy) - 48);
        }
        badges.addAll(savedDots);
        if (myButtons.isEmpty())
            toast("ما صاوبتي حتى زر في هاد الصفحة، صاوبهم نتا من Hsisa");
    }

    private void clickMyNumber(int num) {
        if (num < 1 || num > myButtons.size()) { toast("ما كايناش هاد النمرة عندك"); return; }
        float[] xy = myButtons.get(num - 1);
        clearBadges(); myButtons.clear();
        tapAt(xy[0], xy[1]);
    }

    private void clearBadges() {
        numbersShown = false;
        for (View v : new ArrayList<>(badges)) try { wm.removeView(v); } catch (Exception ignored) {}
        badges.clear();
        for (View v : new ArrayList<>(savedDots)) try { wm.removeView(v); } catch (Exception ignored) {}
        savedDots.clear();
    }

    private void goReels() {
        if (clickWords("reels", "ريلز")) return;
        tapAt(0.30f, 0.935f);
    }

    private void tapAt(float fx, float fy) {
        Point size = realSize();
        tap(size.x * fx, size.y * fy);
    }

    private void tap(float x, float y) {
        Path path = new Path();
        path.moveTo(x, y);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 160)).build(), null, null);
    }

    private void makeRoom(boolean offline) {
        clickWords("create room", "إنشاء غرفة", "انشاء غرفه", "create", "إنشاء");
        handler.postDelayed(() -> {
            if (offline) clickWords("offline", "غير متصل", "اوفلاين");
            else clickWords("online", "متصل", "اونلاين");
            handler.postDelayed(() -> {
                String[] names = {"محمد", "سارة", "حسيسة", "حسام", "طه"};
                for (int i = 0; i < names.length; i++) {
                    final String name = names[i];
                    handler.postDelayed(() -> {
                        AccessibilityNodeInfo edit = findEmptyEditable(appRoot());
                        if (edit != null) {
                            Bundle args = new Bundle();
                            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name);
                            edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                        }
                    }, i * 500L);
                }
            }, 1000);
        }, 1000);
    }

    private AccessibilityNodeInfo findEmptyEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()
                && (node.getText() == null || node.getText().length() == 0)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findEmptyEditable(node.getChild(i));
            if (f != null) return f;
        }
        return null;
    }

    private String afterAla(String t) { int i = t.indexOf("على "); return i < 0 ? t : t.substring(i + 4); }

    private String[][] appTable() {
        return new String[][]{
            {"WhatsApp", "واتساب", "وتساب", "الواتساب", "الوتساب", "واتس", "وتس", "whatsapp"},
            {"Instagram", "انستغرام", "انستقرام", "انستكرام", "انستا", "الانستغرام", "الانستقرام", "انستجرام", "instagram", "insta"},
            {"TikTok", "تيك توك", "تيكتوك", "التيك توك", "tiktok"},
            {"YouTube", "يوتيوب", "يوتوب", "اليوتيوب", "youtube"},
            {"Facebook", "فيسبوك", "فايسبوك", "الفيسبوك", "facebook"},
            {"Telegram", "تيليغرام", "تلغرام", "تيليجرام", "telegram"},
            {"CapCut", "كاب كات", "كابكات", "capcut"},
            {"Discord", "ديسكورد", "دسكورد", "discord"},
            {"Play Store", "بلاي ستور", "بلايستور", "play store"},
            {"Chrome Beta", "كروم بيتا", "chrome beta"},
            {"Chrome", "كروم", "الكروم", "chrome"},
            {"Camera", "كاميرا", "الكاميرا", "camera"},
            {"Settings", "اعدادات", "الإعدادات", "الاعدادات", "settings"},
            {"Gallery", "تصاور", "التصاور", "معرض", "المعرض", "gallery"},
            {"MangaMello", "مانغا", "مانجا", "المانغا", "mangamello"},
            {"Anime Slayer", "انمي سلاير", "أنمي سلاير", "anime slayer"},
            {"Anime Witcher", "انمي ويتشر", "أنمي ويتشر", "anime witcher"},
            {"Free Fire MAX", "فري فاير", "فريفاير", "free fire"},
            {"Among Us", "امونغ اس", "امونغ", "among us"},
            {"Chess", "شطرنج", "الشطرنج", "chess"},
            {"Gmail", "جيميل", "جميل", "gmail"},
            {"ZArchiver", "زد ارشيفر", "زارشيفر", "zarchiver"},
            {"Snaptube", "سناب تيوب", "سنابتيوب", "snaptube"},
            {"Shazam", "شازام", "shazam"},
            {"Via", "فيا براوزر", "via browser"},
            {"Oxide", "اوكسيد", "اكسيد", "oxide"},
            {"Shareit", "شير ات", "شيريت", "shareit"},
            {"Lark Player", "لارك بلاير", "لارك", "lark player"},
            {"Play Games", "بلاي غيمز", "بلاي جيمز", "play games"},
            {"من المحتال", "من المحتال", "المحتال"}
        };
    }

    private String appInSentence(String n) {
        String cleanSentence = clean(n);
        String best = null; int bestLen = 0;
        for (String[] app : appTable()) {
            for (int i = 1; i < app.length; i++) {
                String v = clean(app[i]);
                if (v.length() < 4) continue;
                if (cleanSentence.contains(v) && v.length() > bestLen) {
                    best = app[0]; bestLen = v.length();
                }
            }
        }
        return best;
    }

    private String alias(String name) {
        String clean = clean(name);
        String best = null; double bestScore = 0.72;
        for (String[] app : appTable()) {
            for (int i = 1; i < app.length; i++) {
                String v = clean(app[i]);
                if (clean.equals(v) || clean.contains(v) || v.contains(clean)) return app[0];
                double score = similarity(clean, v);
                if (score > bestScore) { bestScore = score; best = app[0]; }
            }
        }
        return best != null ? best : name;
    }

    private String clean(String s) {
        String c = norm(s)
                .replace("apple", "ابل").replace("video", "فيديو")
                .replace("welcome", "ويلكم").replace("ويلكوم", "ويلكم")
                .replace("chat", "شات").replace("voice", "فويس")
                .replace("houssam", "حسام").replace("hossam", "حسام")
                .replace(" ", "");
        if (c.startsWith("ال")) c = c.substring(2);
        return c.replace('ث','س').replace('ذ','ز').replace('ض','ظ')
                .replace('ق','ك').replace('غ','ك').replace('ج','ك');
    }

    private double similarity(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++)
                d[i][j] = Math.min(Math.min(d[i-1][j] + 1, d[i][j-1] + 1),
                        d[i-1][j-1] + (a.charAt(i-1) == b.charAt(j-1) ? 0 : 1));
        return 1.0 - (double) d[a.length()][b.length()] / Math.max(a.length(), b.length());
    }

    private boolean runCustom(String n) {
        String bestLine = customMatch(n);
        if (bestLine == null) return false;
        String[] parts = bestLine.split("\\|", 3);
        switch (parts[1]) {
            case "OPEN": openApp(alias(parts[2])); break;
            case "YOUTUBE": youtube(parts[2]); break;
            case "GOOGLE": google(parts[2]); break;
            case "TYPE": type(parts[2]); break;
            case "DOWN": scroll(true); break;
            case "UP": scroll(false); break;
            case "BACK": performGlobalAction(GLOBAL_ACTION_BACK); break;
            case "HOME": performGlobalAction(GLOBAL_ACTION_HOME); break;
            case "ELEMENT":
                searchElement(parts[0], parts[2]);
                break;
            case "TAP":
                String[] xy = parts[2].split(",");
                toast(parts[0]);
                tapAt(Float.parseFloat(xy[0]), Float.parseFloat(xy[1]));
                break;
        }
        return true;
    }

    private boolean clickWords(String... words) {
        AccessibilityNodeInfo node = findWords(appRoot(), words);
        if (node == null) return false;
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node == null) return false;
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return true;
    }

    private AccessibilityNodeInfo findWords(AccessibilityNodeInfo node, String... words) {
        if (node == null) return null;
        String s = norm(String.valueOf(node.getText()) + " " + node.getContentDescription()
                + " " + node.getHintText());
        for (String w : words) if (s.contains(norm(w))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findWords(node.getChild(i), words);
            if (f != null) return f;
        }
        return null;
    }

    private boolean clickExact(String... words) {
        AccessibilityNodeInfo node = findExact(appRoot(), words);
        if (node == null) return false;
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node == null) return false;
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return true;
    }

    private AccessibilityNodeInfo findExact(AccessibilityNodeInfo node, String... words) {
        if (node == null) return null;
        String a = norm(String.valueOf(node.getText()));
        String b = norm(String.valueOf(node.getContentDescription()));
        for (String w : words) if (a.equals(norm(w)) || b.equals(norm(w))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findExact(node.getChild(i), words);
            if (f != null) return f;
        }
        return null;
    }

    private void seekMinute(int minute) {
        AccessibilityNodeInfo bar = findSeek(appRoot());
        if (bar == null || minute < 0) { toast("ما لقيتش شريط الفيديو"); return; }
        AccessibilityNodeInfo.RangeInfo range = bar.getRangeInfo();
        float max = range == null ? 0 : range.getMax();
        float value = max > 10000 ? minute * 60000f : minute * 60f;
        Bundle args = new Bundle();
        args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Math.min(value, max));
        bar.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args);
    }

    private AccessibilityNodeInfo findSeek(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.getRangeInfo() != null && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findSeek(node.getChild(i));
            if (f != null) return f;
        }
        return null;
    }

    private void swipeUp() { swipe(500, 1600, 500, 500); }
    private void swipeDown() { swipe(500, 500, 500, 1600); }
    private void swipe(int x1, int y1, int x2, int y2) {
        Path path = new Path(); path.moveTo(x1, y1); path.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 300)).build(), null, null);
    }

    private AccessibilityNodeInfo findInput() {
        AccessibilityNodeInfo edit = findEditable(appRoot());
        if (edit != null) return edit;
        return findWords(appRoot(), "رسالة", "message", "اكتب", "type a message");
    }

    private void openKeyboard() {
        AccessibilityNodeInfo edit = findInput();
        if (edit == null) { toast("ما لقيتش فين تكتب"); return; }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        AccessibilityNodeInfo best = null;
        if (node.isEditable() && node.isVisibleToUser()) best = node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findEditable(node.getChild(i));
            if (f != null) {
                if (best == null) best = f;
                else {
                    Rect rb = new Rect(), rf = new Rect();
                    best.getBoundsInScreen(rb); f.getBoundsInScreen(rf);
                    if (rf.bottom > rb.bottom) best = f;
                }
            }
        }
        return best;
    }

    private void typeSearch(String q) {
        if (pkg().contains("youtube")) tapAt(0.08f, 0.055f);
        else clickWords("search", "بحث", "search apps");
        handler.postDelayed(() -> { type(q); handler.postDelayed(this::pressEnter, 1200); }, 1200);
    }

    private void pressEnter() {
        AccessibilityNodeInfo edit = findEditable(appRoot());
        if (edit != null && Build.VERSION.SDK_INT >= 30)
            edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    private void type(String text) { typeTry(text, 0); }
    private void typeTry(String text, int attempt) {
        AccessibilityNodeInfo edit = findInput();
        if (edit == null) {
            if (attempt < 8) handler.postDelayed(() -> typeTry(text, attempt + 1), 700);
            else toast("ما لقيتش فين نكتب");
            return;
        }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        handler.postDelayed(() -> {
            AccessibilityNodeInfo root = appRoot();
            AccessibilityNodeInfo e = root == null ? null
                    : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (e == null) e = findInput();
            if (e == null) return;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean done = e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (!done || e.getText() == null || e.getText().length() == 0) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("hsisa", text));
                e.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
        }, 800);
    }

    private void send() {
        if (clickExact("إرسال", "ارسال", "send")) return;
        AccessibilityNodeInfo edit = findInput();
        Point size = realSize();
        if (edit != null) {
            Rect r = new Rect(); edit.getBoundsInScreen(r);
            tap(size.x * 0.07f, r.centerY());
        } else tapAt(0.07f, 0.93f);
    }

    private void scroll(boolean down) {
        AccessibilityNodeInfo node = findScrollable(appRoot());
        if (node != null) node.performAction(down ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        else if (down) swipeUp(); else swipeDown();
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findScrollable(node.getChild(i));
            if (f != null) return f;
        }
        return null;
    }

    private void openApp(String name) {
        String wanted = clean(name);
        if (wanted.isEmpty()) return;
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        ResolveInfo best = null; double bestScore = 0.6;
        for (ResolveInfo info : getPackageManager().queryIntentActivities(main, 0)) {
            String label = clean(info.loadLabel(getPackageManager()).toString());
            if (label.equals(wanted) || label.contains(wanted) || wanted.contains(label)) { best = info; break; }
            double score = similarity(wanted, label);
            if (score > bestScore) { bestScore = score; best = info; }
        }
        if (best == null) { toast("ما لقيتش تطبيق " + name); return; }
        Intent launch = getPackageManager().getLaunchIntentForPackage(best.activityInfo.packageName);
        if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch); }
    }

    private void youtube(String q) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
        i.setPackage("com.google.android.youtube");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) { i.setPackage(null); startActivity(i); }
    }

    private void google(String q) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private int numberIn(String s) {
        String[][] ordinals = {
            {"اول", "الاول", "لاول"},
            {"ثاني", "الثاني", "تاني", "التاني"},
            {"ثالث", "الثالث", "تالت", "التالت"},
            {"رابع", "الرابع"},
            {"خامس", "الخامس"},
            {"سادس", "السادس"},
            {"سابع", "السابع"},
            {"ثامن", "الثامن", "تامن", "التامن"},
            {"تاسع", "التاسع"},
            {"عاشر", "العاشر"}
        };
        for (String part : norm(s).split(" "))
            for (int i = 0; i < ordinals.length; i++)
                for (String o : ordinals[i])
                    if (part.equals(o)) return i + 1;

        String[] words = {"واحد","جوج","ثلاثه","اربعه","خمسه","سته","سبعه","ثمانيه","تسعه","عشره",
                "حداش","طناش","تلطاش","ربعطاش","خمستاش","سطاش","سبعطاش","تمنطاش","تسعطاش","عشرين"};
        String[] alt = {"واحدة","اثنان","ثلاثة","أربعة","خمسة","ستة","سبعة","ثمانية","تسعة","عشرة",
                "أحد عشر","اثنا عشر","ثلاثة عشر","أربعة عشر","خمسة عشر","ستة عشر","سبعة عشر","ثمانية عشر","تسعة عشر","عشرون",
                "تلاته","تلاتة","ثلاث","اربع","خمس","ست","سبع","ثمان","تسع","عشر"};
        for (String part : norm(s).split(" ")) {
            for (int i = 0; i < words.length; i++)
                if (part.equals(words[i])) return i + 1;
            for (int i = 0; i < alt.length; i++)
                if (part.equals(norm(alt[i]))) return (i % 20) + 1;
            String digits = part.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                try { return Integer.parseInt(digits); } catch (Exception ignored) {}
            }
        }
        return -1;
    }

    static String norm(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= '٠' && c <= '٩') sb.append((char) ('0' + (c - '٠')));
            else if (c >= '۰' && c <= '۹') sb.append((char) ('0' + (c - '۰')));
            else sb.append(c);
        }
        return sb.toString().trim().toLowerCase()
                .replaceAll("[\\u064B-\\u0652\\u0640]", "")
                .replace('ة','ه').replace('إ','ا').replace('أ','ا').replace('آ','ا')
                .replace('ى','ي').replaceAll("\\s+", " ");
    }

    // ===== Whisper Medium =====
    private File modelDir() {
        File dir = new File(getFilesDir(), "whisper-medium");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }
    private boolean modelDownloaded() {
        for (String f : MODEL_FILES) {
            File file = new File(modelDir(), f);
            if (!file.exists() || file.length() < 1000) return false;
        }
        return true;
    }
    private void uiToast(String msg) { handler.post(() -> toast(msg)); }
    private boolean downloadModel() {
        try {
            for (String f : MODEL_FILES) {
                File out = new File(modelDir(), f);
                if (out.exists() && out.length() > 1000) continue;
                File tmp = new File(modelDir(), f + ".part");
                HttpURLConnection conn = (HttpURLConnection) new URL(MODEL_BASE + f).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                long total = conn.getContentLengthLong();
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[65536];
                    long done = 0; int n, lastPct = -10;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n); done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            if (pct >= lastPct + 10) { lastPct = pct; uiToast("كنحمل Whisper " + pct + "%"); }
                        }
                    }
                }
                if (out.exists()) out.delete();
                if (!tmp.renameTo(out)) return false;
            }
            return modelDownloaded();
        } catch (Exception e) {
            uiToast("فشل تحميل Whisper: " + e.getMessage());
            return false;
        }
    }
    private boolean loadWhisper() {
        if (whisper != null) return true;
        if (!modelDownloaded()) return false;
        try {
            OfflineWhisperModelConfig w = new OfflineWhisperModelConfig();
            w.setEncoder(new File(modelDir(), MODEL_FILES[0]).getAbsolutePath());
            w.setDecoder(new File(modelDir(), MODEL_FILES[1]).getAbsolutePath());
            w.setLanguage("ar");
            w.setTask("transcribe");
            OfflineModelConfig model = new OfflineModelConfig();
            model.setWhisper(w);
            model.setTokens(new File(modelDir(), MODEL_FILES[2]).getAbsolutePath());
            model.setNumThreads(4);
            model.setDebug(false);
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            config.setModelConfig(model);
            config.setDecodingMethod("greedy_search");
            whisper = new OfflineRecognizer(null, config);
            return true;
        } catch (Throwable e) {
            whisper = null;
            uiToast("ما قدرش يشعل Whisper: " + e.getMessage());
            return false;
        }
    }
    private void startWhisper() {
        if (whisperReady) { startRecording(); return; }
        if (whisperBusy) return;
        whisperBusy = true;
        new Thread(() -> {
            if (!modelDownloaded()) {
                uiToast("كنحمل Whisper أول مرة، تقريبا 945 ميغا");
                if (!downloadModel()) {
                    whisperBusy = false;
                    handler.post(this::listenOnce);
                    return;
                }
            }
            uiToast("كنشعل Whisper...");
            if (!loadWhisper()) {
                whisperBusy = false;
                handler.post(this::listenOnce);
                return;
            }
            whisperReady = true;
            whisperBusy = false;
            uiToast("حصيصة واجدة بـ Whisper، غير هضر");
            startRecording();
        }).start();
    }
    private void startRecording() {
        if (recording || !whisperReady || !always) return;
        recording = true;
        new Thread(this::recordLoop).start();
    }
    private void recordLoop() {
        int rate = 16000;
        int minBuf = AudioRecord.getMinBufferSize(rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord recorder;
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 64000));
        } catch (SecurityException e) {
            uiToast("عطي صلاحية الميكرو لـ Hsisa");
            recording = false;
            return;
        }
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            uiToast("ما قدرش يشعل الميكروفون");
            recording = false;
            return;
        }
        short[] buffer = new short[1600];
        ArrayDeque<short[]> before = new ArrayDeque<>();
        List<Float> speech = new ArrayList<>();
        boolean inSpeech = false;
        long silenceMs = 0;
        double noise = 200;
        recorder.startRecording();
        while (recording && always) {
            int read = recorder.read(buffer, 0, buffer.length);
            if (read <= 0) continue;
            if (naming || placePanel != null) {
                inSpeech = false; speech.clear(); before.clear(); silenceMs = 0;
                continue;
            }
            double sum = 0;
            for (int i = 0; i < read; i++) sum += (double) buffer[i] * buffer[i];
            double rms = Math.sqrt(sum / read);
            if (!inSpeech) {
                before.add(Arrays.copyOf(buffer, read));
                if (before.size() > 5) before.poll();
                if (rms > Math.max(400, noise * 2.2)) {
                    inSpeech = true; silenceMs = 0; speech.clear();
                    for (short[] c : before)
                        for (short x : c) speech.add(x / 32768f);
                    before.clear();
                } else noise = noise * 0.95 + rms * 0.05;
                continue;
            }
            for (int i = 0; i < read; i++) speech.add(buffer[i] / 32768f);
            if (rms < Math.max(300, noise * 1.6)) silenceMs += read * 1000L / rate;
            else silenceMs = 0;
            long speechMs = speech.size() * 1000L / rate;
            if ((silenceMs >= 900 && speechMs > 500) || speechMs >= 20000) {
                float[] samples = new float[speech.size()];
                for (int i = 0; i < samples.length; i++) samples[i] = speech.get(i);
                speech.clear(); inSpeech = false; silenceMs = 0;
                asr.execute(() -> {
                    String text = transcribe(samples);
                    if (text.isEmpty()) return;
                    handler.post(() -> {
                        toast(text);
                        if (always && isCompleteCommand(text)) run(text);
                    });
                });
            }
        }
        try { recorder.stop(); } catch (Exception ignored) {}
        recorder.release();
        recording = false;
    }
    private String transcribe(float[] samples) {
        if (whisper == null) return "";
        OfflineStream stream = whisper.createStream();
        try {
            stream.acceptWaveform(samples, 16000);
            whisper.decode(stream);
            String text = whisper.getResult(stream).getText();
            if (text == null) return "";
            text = text.trim();
            if (text.contains("شكرا للمشاهدة") || text.contains("اشتركوا في القناة")
                    || text.equals("...")) return "";
            return text;
        } catch (Throwable e) {
            return "";
        } finally {
            stream.release();
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onInterrupt() {}
}
