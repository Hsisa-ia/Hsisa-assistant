package ma.hsisa.assistant;

import android.accessibilityservice.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.*;
import android.speech.*;
import android.view.KeyEvent;
import android.util.Base64;
import android.view.*;
import android.view.accessibility.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class HsisaService extends AccessibilityService {
    public static HsisaService instance;
    private WindowManager wm;
    private Button mic;
    private SpeechRecognizer sr;
    private boolean always = false, autoTikTok = false, forceOnce = false, executed = false;
    private boolean numbersShown = false;
    private int listenToken = 0;
    private int placeCount = 0;
    private String placePkg = "", placeSig = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listenRunnable = this::listenOnce;
    private final Runnable swipeRunnable = this::autoSwipe;
    private Runnable pendingPartial;
    private String pendingText = "";
    private final List<View> badges = new ArrayList<>();
    private final List<float[]> myButtons = new ArrayList<>();
    private final List<View> savedDots = new ArrayList<>();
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
            else if (musicPlaying()) { forceOnce = true; listenOnce(); }
            else stopAlways();
        });
        wm.addView(mic, p);
        handler.postDelayed(this::startAlways, 1000);
    }

    @Override public boolean onUnbind(Intent intent) {
        always = false; autoTikTok = false;
        handler.removeCallbacksAndMessages(null);
        muteBeep(false);
        destroyRecognizer();
        stopPlacing();
        clearBadges();
        if (mic != null) { try { wm.removeView(mic); } catch (Exception ignored) {} mic = null; }
        instance = null;
        return super.onUnbind(intent);
    }

    private void destroyRecognizer() {
        if (sr == null) return;
        try { sr.cancel(); sr.destroy(); } catch (Exception ignored) {}
        sr = null;
    }

    private void setMicColor(boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(on ? Color.rgb(46,204,113) : Color.rgb(0,150,136));
        mic.setBackground(bg);
    }

    private void startAlways() {
        if (always) return;
        always = true; setMicColor(true); toast("كنسمعك ديما، غير هضر"); listenOnce();
    }

    private void stopAlways() {
        always = false; autoTikTok = false; setMicColor(false);
        handler.removeCallbacks(listenRunnable);
        handler.removeCallbacks(swipeRunnable);
        cancelPending();
        destroyRecognizer();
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
                "رقم", "نمره", "النمره"};
        StringBuilder sb = new StringBuilder();
        for (String word : n.split(" ")) {
            boolean filler = false;
            for (String f : fillers) if (word.equals(norm(f))) { filler = true; break; }
            if (!filler) sb.append(word).append(' ');
        }
        return sb.toString().trim();
    }

    private String screenSignature() {
        Set<String> words = new TreeSet<>();
        collectHeader(getRootInActiveWindow(), words);
        return String.join(" ", words);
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

    private boolean tapAllowedHere(String value, String signatureNow) {
        String[] parts = value.split(",");
        if (parts.length < 3 || parts[2].isEmpty()) return true;
        if (!pkg().equals(parts[2])) return false;
        if (parts.length < 4 || parts[3].isEmpty()) return true;
        String savedSig;
        try {
            savedSig = new String(Base64.decode(parts[3], Base64.NO_WRAP),
                    StandardCharsets.UTF_8);
        } catch (Exception e) { return true; }
        if (savedSig.isEmpty()) return true;
        Set<String> savedWords = new HashSet<>(Arrays.asList(savedSig.split(" ")));
        Set<String> nowWords = new HashSet<>(Arrays.asList(signatureNow.split(" ")));
        int common = 0;
        for (String word : savedWords) if (nowWords.contains(word)) common++;
        return common >= Math.max(1, savedWords.size() / 3);
    }

    private String customMatch(String n) {
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        String stripped = stripFillers(n);
        String cleanStripped = clean(stripped);
        int spokenNumber = numberIn(n);
        String signature = null;
        String bestLine = null; double bestScore = 0.60;
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3) continue;
            String name = stripFillers(norm(parts[0]));
            String cleanName = clean(name);
            if (cleanName.isEmpty()) continue;
            double score;
            if (cleanName.matches("[0-9]+")) {
                // الأزرار اللي سميتها نمرة: خاص النمرة تكون هي بالضبط (1 ماشي 11)
                score = cleanName.equals(String.valueOf(spokenNumber))
                        && stripped.split(" ").length == 1 ? 1.0 : 0;
            } else if (cleanStripped.equals(cleanName)) score = 1.0;
            else if ((" " + n + " ").contains(" " + name + " ")) score = 0.95;
            else if (cleanName.length() >= 3) score = similarity(cleanName, cleanStripped);
            else score = 0;
            if (score <= bestScore) continue;
            if (parts[1].equals("TAP")) {
                if (signature == null) signature = screenSignature();
                if (!tapAllowedHere(parts[2], signature)) continue;
            }
            bestScore = score; bestLine = line;
        }
        return bestLine;
    }

    // الكلام اللي غادي يتكتب: ما خاصوش يتفهم على أنه أمر
    private boolean isDictation(String n) {
        return n.startsWith("كتب ") || n.startsWith("صيفط ") || n.startsWith("صيفطلو ");
    }

    private boolean isCompleteCommand(String text) {
        String n = norm(text);
        if (isDictation(n)) return false;
        if (n.contains("رجع") || n.contains("خرج") || n.contains("حيدهم")) return true;
        if (n.contains("طفي السماع") || n.contains("علي الصوت") || n.contains("طلع الصوت")
                || n.contains("نقص الصوت") || n.contains("هبط الصوت")) return true;
        if (customMatch(n) != null) return true;
        if (n.contains("حيد الارقام") || n.contains("مسح الارقام")) return true;
        if (n.contains("ارقام") || n.contains("رسائل") || n.contains("ريلز")) return true;
        if (n.equals("طلع") || n.equals("نزل") || n.equals("رقم") || n.equals("هبط")) return true;
        if ((n.contains("دخل") || n.contains("برك")) && numberIn(n) > 0) return true;
        return appInSentence(n) != null && (n.contains("دخل") || n.contains("سير")
                || n.contains("مشي") || n.contains("فتح") || n.contains("حل"));
    }

    private void cancelPending() {
        if (pendingPartial != null) handler.removeCallbacks(pendingPartial);
        pendingPartial = null;
        pendingText = "";
    }

    private void createRecognizer() {
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onResults(Bundle b) {
                cancelPending();
                if (!executed) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty()) {
                        String best = r.get(0);
                        for (String alt : r) if (isCompleteCommand(alt)) { best = alt; break; }
                        toast(best); run(best);
                    }
                }
                restart(50);
            }
            public void onPartialResults(Bundle b) {
                if (executed) return;
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty()) return;
                for (String alt : r) {
                    if (!isCompleteCommand(alt)) continue;
                    if (alt.equals(pendingText)) return;
                    cancelPending();
                    pendingText = alt;
                    // كنتسناو شوية باش الجملة تكمل ("طلع" ... "بوحدك"، "1" ... "12")
                    pendingPartial = () -> {
                        pendingPartial = null; pendingText = "";
                        if (!always || executed) return;
                        executed = true;
                        toast(alt);
                        run(alt);
                        if (sr != null) sr.cancel();
                        restart(300);
                    };
                    handler.postDelayed(pendingPartial, 450);
                    return;
                }
                cancelPending();
            }
            public void onError(int e) {
                cancelPending();
                if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    stopAlways();
                    toast("عطي صلاحية الميكرو لـ Hsisa");
                } else if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        || e == SpeechRecognizer.ERROR_CLIENT) {
                    destroyRecognizer();
                    restart(500);
                } else if (e == SpeechRecognizer.ERROR_NETWORK
                        || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                        || e == SpeechRecognizer.ERROR_SERVER) {
                    restart(2000);
                } else restart(50);
            }
            public void onReadyForSpeech(Bundle b) { executed = false; }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float v) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() {}
            public void onEvent(int e, Bundle b) {}
        });
    }

    private void listenOnce() {
        if (!always) return;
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
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 400L);
        muteBeep(true);
        try { sr.startListening(i); } catch (Exception e) { restart(300); }
        handler.postDelayed(() -> muteBeep(false), 400);
        int token = ++listenToken;
        handler.postDelayed(() -> {
            if (always && token == listenToken && sr != null && !executed) {
                sr.cancel();
                restart(100);
            }
        }, 9000);
    }

    private void restart(long d) {
        if (!always) return;
        handler.removeCallbacks(listenRunnable);
        handler.postDelayed(listenRunnable, d);
    }

    private void autoSwipe() {
        if (!autoTikTok || !always) return;
        if (pkg().contains("musically") || pkg().contains("tiktok")) swipeUp();
        handler.postDelayed(swipeRunnable, 15000);
    }

    private String pkg() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r == null || r.getPackageName() == null ? "" : r.getPackageName().toString().toLowerCase();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}

    private String afterWord(String t, String word) {
        String[] words = t.split("\\s+");
        String target = norm(word);
        for (int i = 0; i < words.length; i++) {
            if (norm(words[i]).equals(target))
                return String.join(" ", Arrays.copyOfRange(words, i + 1, words.length));
        }
        return "";
    }

    public void run(String text) {
        if (text == null) return;
        String t = text.trim(), n = norm(t);

        // 1) الكتابة والإرسال هوما الأولين، باش "صيفط ليه رجع" ما ترجعش للور
        if (n.startsWith("صيفط ") || n.startsWith("صيفطلو ")) {
            String msg = afterWord(t, n.startsWith("صيفطلو") ? "صيفطلو" : "صيفط");
            if (norm(msg).startsWith("ليه ") || norm(msg).startsWith("ليها "))
                msg = msg.substring(msg.indexOf(' ') + 1);
            if (!msg.isEmpty()) {
                type(msg, () -> handler.postDelayed(this::send, 1400));
                return;
            }
        }
        if (n.startsWith("كتب ")) { type(afterWord(t, "كتب"), null); return; }

        if (n.contains("طفي السماع")) { stopAlways(); return; }
        if (n.contains("حيد الكلافي")) {
            performGlobalAction(GLOBAL_ACTION_BACK); return;
        }
        if (n.contains("حيدهم") || n.contains("حيد الارقام") || n.contains("مسح الارقام")
                || n.contains("خفي الارقام")) {
            clearBadges(); myButtons.clear();
            toast("حيدتهم"); return;
        }
        if (n.startsWith("مسح الزر ") || n.startsWith("حيد الزر ")) {
            deleteTapButton(n.substring(n.indexOf("الزر ") + 5)); return;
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

        if (runCustom(n)) return;

        if (n.contains("علي الصوت") || n.contains("طلع الصوت")) { volume(AudioManager.ADJUST_RAISE); return; }
        if (n.contains("نقص الصوت") || n.contains("هبط الصوت")) { volume(AudioManager.ADJUST_LOWER); return; }
        if (n.equals("وقف") || n.contains("وقف الفيديو") || n.contains("وقف الموسيقي")) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); return;
        }
        if (n.equals("كمل") || n.contains("شعل الموسيقي")) { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); return; }
        if (n.contains("الاشعارات")) { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); return; }
        if (Build.VERSION.SDK_INT >= 28) {
            if (n.contains("سد التيليفون") || n.contains("طفي الشاشه")) {
                performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); return;
            }
            if (n.contains("سكرين")) { performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT); return; }
        }

        if ((n.contains("دخل") || n.contains("ادخل") || n.contains("سير عند") || n.contains("مشي عند")
                || n.contains("برك") || n.contains("رقم")) && numberIn(n) > 0
                && !n.contains("حلقه") && !n.contains("فصل") && !n.contains("فويس")) {
            int num = numberIn(n);
            if (myButtons.isEmpty()) showMyNumbers();
            handler.postDelayed(() -> clickMyNumber(num), 300);
            return;
        }

        if (n.contains("قلب") && n.contains("علي")) {
            String q = afterAla(t);
            String p = pkg();
            if (n.contains("يوتيوب")) youtube(q);
            else if (p.contains("youtube") || p.contains("vending") || p.contains("snaptube")
                    || p.contains("chrome") || p.contains("via") || p.contains("discord")) typeSearch(q);
            else google(q);
            return;
        }
        if (n.contains("كتب ")) { type(afterWord(t, "كتب"), null); return; }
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
                tapAt(0.50f, 0.935f);
            return;
        }
        if (n.contains("حلقات")) { clickWords("episodes", "الحلقات", "حلقات"); return; }
        if (n.contains("فصول")) { clickWords("chapters", "الفصول", "فصول"); return; }

        if (n.contains("صوني") && n.contains("كاميرا")) { clickWords("video call", "مكالمة فيديو", "video"); return; }
        if (n.contains("صوني")) { clickWords("voice call", "مكالمة صوتية", "call", "اتصال"); return; }
        if (n.contains("ستريم")) { clickWords("go live", "stream", "بث مباشر", "بدء البث"); return; }
        if (n.contains("فويس")) { clickWords("voice", "صوتي", "voice channel"); return; }
        if (n.contains("صاوب روم") || n.contains("دير روم")) { makeRoom(n.contains("اوفلاين") || n.contains("اوف لاين")); return; }

        if (n.contains("طلع بوحدك")) { autoTikTok = true; toast("غادي يطلع بوحدو"); handler.removeCallbacks(swipeRunnable); handler.postDelayed(swipeRunnable, 15000); return; }
        if (n.contains("وقف الطلوع")) { autoTikTok = false; handler.removeCallbacks(swipeRunnable); toast("وقفت الطلوع"); return; }

        if (n.contains("دقيقه")) { seekMinute(numberIn(n)); return; }
        if (n.contains("حلقه") && numberIn(n) > 0) { clickWords(String.valueOf(numberIn(n))); return; }
        if (n.contains("فصل") && numberIn(n) > 0) { clickWords(String.valueOf(numberIn(n))); return; }

        String app = appInSentence(n);
        if (app != null) { openApp(app); return; }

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

    public void startPlacing() {
        stopPlacing();
        placeCount = 0;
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
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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
        hint.setText("جر النقطة، كتب السمية، سجل وزيد آخر شحال ما بغيتي");
        hint.setTextColor(Color.WHITE); hint.setTextSize(16);
        panel.addView(hint);

        EditText name = new EditText(this);
        name.setHint("سمية الزر، مثلا حسام ولا 1");
        name.setTextColor(Color.WHITE); name.setHintTextColor(Color.GRAY);
        name.setTextSize(18);
        panel.addView(name);

        LinearLayout row = new LinearLayout(this);
        Button save = new Button(this); save.setText("سجل وزيد"); save.setTextSize(17);
        Button done = new Button(this); done.setText("ساليت"); done.setTextSize(17);
        Button cancel = new Button(this); cancel.setText("حيد"); cancel.setTextSize(17);
        row.addView(save, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(done, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        Button hideKb = new Button(this); hideKb.setText("حيد الكلافي"); hideKb.setTextSize(17);
        Button back = new Button(this); back.setText("رجع"); back.setTextSize(17);
        row2.addView(hideKb, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(back, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(row2);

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
            if (n.isEmpty()) { toast("كتب السمية أولا"); return; }
            int[] loc = new int[2];
            dot.getLocationOnScreen(loc);
            float fx = (loc[0] + 90f) / w;
            float fy = (loc[1] + 90f) / h;
            saveTapButton(n, fx, fy);
            placeCount++;
            showSavedDot(placeCount, loc[0] + 42, loc[1] + 42);
            name.setText("");
            dp.x = w / 2 - 90; dp.y = h / 2 - 90;
            wm.updateViewLayout(dot, dp);
            toast("تسجل " + placeCount + ": " + n + "، زيد آخر ولا برك ساليت");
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
        if (placeDot != null) { try { wm.removeView(placeDot); } catch (Exception ignored) {} placeDot = null; }
        if (placePanel != null) { try { wm.removeView(placePanel); } catch (Exception ignored) {} placePanel = null; }
        for (View v : new ArrayList<>(savedDots)) try { wm.removeView(v); } catch (Exception ignored) {}
        savedDots.clear();
        if (always && sr != null) { sr.cancel(); restart(200); }
    }

    private boolean isKeyboardPkg(String p) {
        return p.contains("inputmethod") || p.contains("gboard")
                || p.contains("keyboard") || p.contains("swiftkey");
    }

    private void saveTapButton(String name, float fx, float fy) {
        SharedPreferences sp = getSharedPreferences("hsisa", MODE_PRIVATE);
        String old = sp.getString("commands", "");
        String nowPkg = pkg();
        String usePkg, useSig;
        if (nowPkg.isEmpty() || isKeyboardPkg(nowPkg) || nowPkg.equals(getPackageName())) {
            usePkg = placePkg;
            useSig = placeSig;
        } else {
            usePkg = nowPkg;
            useSig = screenSignature();
        }
        String sig = Base64.encodeToString(
                useSig.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        StringBuilder sb = new StringBuilder(old);
        if (!old.isEmpty() && !old.endsWith("\n")) sb.append("\n");
        sb.append(name.replace('|', ' ').replace('\n', ' ')).append("|TAP|").append(fx).append(",").append(fy)
                .append(",").append(usePkg).append(",").append(sig).append("\n");
        sp.edit().putString("commands", sb.toString()).apply();
    }

    private void deleteTapButton(String spoken) {
        SharedPreferences sp = getSharedPreferences("hsisa", MODE_PRIVATE);
        String wanted = clean(spoken);
        String signature = screenSignature();
        StringBuilder keep = new StringBuilder();
        int removed = 0;
        for (String line : sp.getString("commands", "").split("\n")) {
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\|", 3);
            if (parts.length == 3 && parts[1].equals("TAP") && clean(parts[0]).equals(wanted)
                    && tapAllowedHere(parts[2], signature)) { removed++; continue; }
            keep.append(line).append('\n');
        }
        sp.edit().putString("commands", keep.toString()).apply();
        clearBadges(); myButtons.clear();
        toast(removed > 0 ? "مسحت الزر " + spoken : "ما لقيتش هاد الزر فهاد الصفحة");
    }

    private void showMyNumbers() {
        clearBadges(); myButtons.clear();
        numbersShown = true;
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        Set<String> seen = new HashSet<>();
        Point size = realSize();
        String signature = screenSignature();
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3 || !parts[1].equals("TAP")) continue;
            if (!tapAllowedHere(parts[2], signature)) continue;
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
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build(), null, null);
    }

    private void makeRoom(boolean offline) {
        clickWords("create room", "إنشاء غرفة", "انشاء غرفه", "create", "إنشاء");
        handler.postDelayed(() -> {
            if (offline) clickWords("offline", "غير متصل", "اوفلاين");
            else clickWords("online", "اونلاين", "متصل");
            handler.postDelayed(() -> {
                String[] names = {"محمد", "سارة", "حسيسة", "حسام", "طه"};
                for (int i = 0; i < names.length; i++) {
                    final String name = names[i];
                    handler.postDelayed(() -> {
                        AccessibilityNodeInfo edit = findEmptyEditable(getRootInActiveWindow());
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

    private String afterAla(String t) {
        String q = afterWord(t, "على");
        return q.isEmpty() ? t : q;
    }

    private void volume(int direction) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
    }

    private void mediaKey(int code) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return;
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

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
            {"Via", "فيا", "via"},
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
                if (v.length() >= 3 && cleanSentence.contains(v) && v.length() > bestLen) {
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
        String c = norm(s).replace(" ", "");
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
            case "TYPE": type(parts[2], null); break;
            case "DOWN": scroll(true); break;
            case "UP": scroll(false); break;
            case "BACK": performGlobalAction(GLOBAL_ACTION_BACK); break;
            case "HOME": performGlobalAction(GLOBAL_ACTION_HOME); break;
            case "TAP":
                String[] xy = parts[2].split(",");
                toast(parts[0]);
                tapAt(Float.parseFloat(xy[0]), Float.parseFloat(xy[1]));
                break;
        }
        return true;
    }

    private boolean clickWords(String... words) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        // أولا التطابق التام، بالترتيب ديال الكلمات، ومن بعد التطابق الجزئي
        for (String w : words) if (click(findWord(root, norm(w), true))) return true;
        for (String w : words) if (click(findWord(root, norm(w), false))) return true;
        return false;
    }

    private boolean click(AccessibilityNodeInfo node) {
        while (node != null && !node.isClickable()) node = node.getParent();
        return node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo findWord(AccessibilityNodeInfo node, String word, boolean exact) {
        if (node == null) return null;
        if (node.isVisibleToUser()) {
            CharSequence[] labels = {node.getText(), node.getContentDescription(), node.getHintText()};
            for (CharSequence label : labels) {
                if (label == null) continue;
                String s = norm(label.toString());
                if (exact ? s.equals(word) : containsWord(s, word)) return node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findWord(node.getChild(i), word, exact);
            if (f != null) return f;
        }
        return null;
    }

    // كلمة كاملة: "1" ماشي "12"، و "متصل" ماشي جزء من كلمة أخرى
    private boolean containsWord(String s, String word) {
        return (" " + s.replaceAll("[^\\p{L}\\p{N}]+", " ") + " ").contains(" " + word + " ");
    }

    private void seekMinute(int minute) {
        AccessibilityNodeInfo bar = findSeek(getRootInActiveWindow());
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

    private void swipeUp() { Point s = realSize(); swipe(s.x / 2, (int) (s.y * 0.75), s.x / 2, (int) (s.y * 0.25)); }
    private void swipeDown() { Point s = realSize(); swipe(s.x / 2, (int) (s.y * 0.25), s.x / 2, (int) (s.y * 0.75)); }
    private void swipe(int x1, int y1, int x2, int y2) {
        Path path = new Path(); path.moveTo(x1, y1); path.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 300)).build(), null, null);
    }

    private AccessibilityNodeInfo findInput() {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit != null) return edit;
        String[] hints = {"رسالة", "message", "اكتب", "type a message"};
        for (String h : hints) {
            AccessibilityNodeInfo f = findWord(getRootInActiveWindow(), norm(h), false);
            if (f != null) return f;
        }
        return null;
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
        handler.postDelayed(() -> type(q, () -> handler.postDelayed(this::pressEnter, 800)), 1200);
    }

    private void pressEnter() {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit != null && Build.VERSION.SDK_INT >= 30)
            edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    private void type(String text, Runnable after) {
        AccessibilityNodeInfo edit = findInput();
        if (edit == null) { toast("ما لقيتش فين نكتب"); return; }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        handler.postDelayed(() -> {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            AccessibilityNodeInfo e = root == null ? null
                    : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (e == null) e = findInput();
            if (e == null) return;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean done = e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            if (!done) {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("hsisa", text));
                done = e.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
            if (!done) { toast("ما قدرتش نكتب"); return; }
            if (after != null) after.run();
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
        AccessibilityNodeInfo node = findScrollable(getRootInActiveWindow());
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
            if (label.isEmpty()) continue;
            if (label.equals(wanted)) { best = info; break; }
            double score = similarity(wanted, label);
            if (label.contains(wanted) || (label.length() >= 3 && wanted.contains(label))) score += 1;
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
        try { startActivity(i); } catch (Exception e) {
            i.setPackage(null);
            try { startActivity(i); } catch (Exception ignored) { toast("ما قدرتش نفتح يوتيوب"); }
        }
    }

    private void google(String q) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) { toast("ما قدرتش نفتح المتصفح"); }
    }

    private int numberIn(String s) {
        String[] words = {"واحد","جوج","ثلاثه","اربعه","خمسه","سته","سبعه","ثمانيه","تسعه","عشره",
                "حداش","طناش","تلطاش","ربعطاش","خمستاش","سطاش","سبعطاش","تمنطاش","تسعطاش","عشرين"};
        String[] alt = {"واحدة","اثنان","ثلاثة","أربعة","خمسة","ستة","سبعة","ثمانية","تسعة","عشرة",
                "أحد عشر","اثنا عشر","ثلاثة عشر","أربعة عشر","خمسة عشر","ستة عشر","سبعة عشر","ثمانية عشر","تسعة عشر","عشرون",
                "تلاته","تلاتة","ثلاث","اربع","خمس","ست","سبع","ثمان","تسع","عشر"};
        // الأعداد المركبة بحال "ثلاثة عشر" هوما الأولين
        String padded = " " + norm(s) + " ";
        for (int i = 10; i < 19; i++)
            if (padded.contains(" " + norm(alt[i]) + " ")) return i + 1;
        for (String part : norm(s).split(" ")) {
            for (int i = 0; i < words.length; i++)
                if (part.equals(words[i])) return i + 1;
            for (int i = 0; i < 20; i++)
                if (part.equals(norm(alt[i]))) return i + 1;
            for (int i = 20; i < alt.length; i++) // من "تلاته" حتى "عشر" = 3 حتى 10
                if (part.equals(norm(alt[i]))) return i < 23 ? 3 : i - 19;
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

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onInterrupt() {}
}
