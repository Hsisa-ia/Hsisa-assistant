package ma.hsisa.assistant;

import android.accessibilityservice.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.speech.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;

public class HsisaService extends AccessibilityService {
    public static HsisaService instance;
    private WindowManager wm;
    private Button mic;
    private SpeechRecognizer sr;
    private boolean always = false, autoTikTok = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<View> badges = new ArrayList<>();
    private final List<AccessibilityNodeInfo> numbered = new ArrayList<>();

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
        mic.setOnClickListener(v -> { if (always) stopAlways(); else startAlways(); });
        wm.addView(mic, p);
    }

    private void setMicColor(boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(on ? Color.rgb(46,204,113) : Color.rgb(0,150,136));
        mic.setBackground(bg);
    }

    private void startAlways() { always = true; setMicColor(true); toast("كنسمعك ديما، غير هضر"); listenOnce(); }

    private void stopAlways() {
        always = false; autoTikTok = false; setMicColor(false);
        handler.removeCallbacksAndMessages(null);
        if (sr != null) { sr.cancel(); sr.destroy(); sr = null; }
        toast("طفيت السماع");
    }

    private void listenOnce() {
        if (!always) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("الميكرو ما خدامش"); return; }
        if (sr != null) sr.destroy();
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty()) { toast(r.get(0)); run(r.get(0)); }
                restart(400);
            }
            public void onError(int e) { restart(700); }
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
        try { sr.startListening(i); } catch (Exception e) { restart(1000); }
    }

    private void restart(long d) {
        if (!always) return;
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::listenOnce, d);
        if (autoTikTok) handler.postDelayed(this::autoSwipe, 15000);
    }

    private void autoSwipe() {
        if (!autoTikTok || !always) return;
        if (pkg().contains("musically") || pkg().contains("tiktok")) swipeUp();
        handler.postDelayed(this::autoSwipe, 15000);
    }

    private String pkg() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r == null || r.getPackageName() == null ? "" : r.getPackageName().toString().toLowerCase();
    }

    public void run(String text) {
        if (text == null) return;
        String t = text.trim(), n = norm(t);
        if (runCustom(n)) return;

        if (n.contains("خرج من هاد التطبيق") || n.equals("خرج")) { clearBadges(); performGlobalAction(GLOBAL_ACTION_HOME); return; }
        if (n.contains("رجع لور") || n.equals("رجع")) { clearBadges(); performGlobalAction(GLOBAL_ACTION_BACK); return; }

        if (n.contains("مشروع جديد")) { clickWords("new project", "مشروع جديد", "new"); return; }
        if (n.contains("زيد فيديو") || n.contains("زيد تصويره") || n.contains("زيد صوره")) {
            clickWords("add", "إضافة", "videos", "photos", "فيديو"); return;
        }
        if (n.equals("قص") || n.contains("قص هنا")) { clickWords("split", "تقسيم", "قص"); return; }
        if (n.contains("زيد نص") || n.equals("نص")) { clickWords("text", "نص", "add text"); return; }
        if (n.contains("زيد موسيقي") || n.contains("زيد موسيقى") || n.equals("موسيقي")) {
            clickWords("audio", "music", "sounds", "الصوت", "موسيقى"); return;
        }
        if (n.contains("زيد صوت")) { clickWords("audio", "voiceover", "الصوت", "تسجيل"); return; }
        if (n.contains("ملصقات") || n.contains("ستيكر")) { clickWords("stickers", "ملصقات"); return; }
        if (n.contains("تاثيرات") || n.contains("تأثيرات")) { clickWords("effects", "تأثيرات"); return; }
        if (n.contains("انتقال")) { clickWords("transition", "انتقال"); return; }
        if (n.contains("سرعه") || n.contains("سرعة")) { clickWords("speed", "السرعة"); return; }
        if (n.contains("حركه") || n.contains("انيميشن")) { clickWords("animation", "حركة"); return; }
        if (n.contains("فلتر")) { clickWords("filter", "فلاتر", "adjust"); return; }
        if (n.contains("حفظ") || n.contains("تصدير") || n.contains("خرج الفيديو")) {
            clickWords("export", "تصدير", "حفظ", "save"); return;
        }
        if (n.equals("شغل") || n.equals("وقف")) { clickWords("play", "pause", "تشغيل"); return; }

        if (n.contains("ريلز")) { goReels(); return; }
        if (n.contains("سير ميساج") || n.contains("سير الرسائل") || n.contains("سير الميساجات")) {
            if (!clickWords("direct", "messages", "messenger", "الرسائل", "محادثات", "chats"))
                tapAt(0.90f, 0.055f);
            return;
        }
        if (n.contains("سير الحلقات")) { clickWords("episodes", "الحلقات", "حلقات"); return; }
        if (n.contains("سير الفصول")) { clickWords("chapters", "الفصول", "فصول"); return; }
        if (n.contains("سير فيديو") || n.contains("سير الفيديو")) { clickWords("watch", "video", "فيديو", "مشاهدة"); return; }

        if (n.contains("صوني") && n.contains("كاميرا")) { clickWords("video call", "مكالمة فيديو", "video"); return; }
        if (n.contains("صوني")) { clickWords("voice call", "مكالمة صوتية", "call", "اتصال"); return; }

        if (n.contains("طلق ستريم") || n.contains("بدا ستريم")) {
            clickWords("go live", "stream", "بث مباشر", "بدء البث"); return;
        }
        if (n.contains("دخل فويس") || n.contains("سير فويس")) {
            clickWords("voice", "صوتي", "voice channel"); return;
        }
        if (n.contains("صاوب روم") || n.contains("دير روم")) { makeRoom(n.contains("اوفلاين") || n.contains("اوف لاين")); return; }

        if (n.contains("طلع بوحدك")) { autoTikTok = true; toast("غادي يطلع بوحدو"); handler.postDelayed(this::autoSwipe, 15000); return; }
        if (n.contains("وقف الطلوع")) { autoTikTok = false; toast("وقفت الطلوع"); return; }
        if (n.equals("طلع")) { swipeUp(); return; }
        if (n.equals("نزل")) { swipeDown(); return; }

        if (n.contains("دقيقه")) { seekMinute(numberOf(n.substring(n.lastIndexOf(' ') + 1))); return; }
        if (n.startsWith("دخل حلقه") || n.startsWith("ادخل حلقه")) { clickWords(n.substring(n.lastIndexOf(' ') + 1)); return; }
        if (n.contains("فصل") && numberOf(n.substring(n.lastIndexOf(' ') + 1)) > 0) {
            clickWords(n.substring(n.lastIndexOf(' ') + 1)); return;
        }

        if (n.startsWith("نسخ ") || n.startsWith("نزل ملف ") || n.startsWith("حذف ")) {
            int num = numberOf(n.substring(n.lastIndexOf(' ') + 1));
            if (num > 0) {
                if (numbered.isEmpty()) showNumbers();
                longClickNumber(num);
                String action = n.startsWith("نسخ") ? "copy" : n.startsWith("حذف") ? "delete" : "extract";
                handler.postDelayed(() -> clickWords(action, "نسخ", "حذف", "استخراج", "فك الضغط"), 800);
                return;
            }
        }

        if (n.startsWith("صيفط ") || n.startsWith("صيفطلو ")) {
            String msg;
            if (n.startsWith("صيفطلو ")) msg = t.substring(7);
            else if (n.startsWith("صيفط ليه ") || n.startsWith("صيفط ليها "))
                msg = t.substring(t.indexOf(' ', t.indexOf(' ') + 1) + 1);
            else msg = t.substring(t.indexOf(' ') + 1);
            type(msg);
            handler.postDelayed(this::send, 900);
            return;
        }

        if (n.equals("رقم") || n.equals("ارقام") || n.equals("الأرقام")) { showNumbers(); return; }
        String[] prefixes = {"دخل عند ", "ادخل عند ", "سير عند ", "مشي عند ", "برك على رقم ", "دخل لرقم ", "دخل ", "ادخل ", "رقم "};
        for (String prefix : prefixes) {
            if (n.startsWith(prefix)) {
                int num = numberOf(n.substring(prefix.length()).trim());
                if (num > 0) { if (numbered.isEmpty()) showNumbers(); clickNumber(num); return; }
            }
        }

        if (n.contains("الكلافي")) { openKeyboard(); return; }
        if (n.equals("صيفط") || n.equals("ارسال")) { send(); return; }
        if (n.equals("ساليت")) { clearBadges(); performGlobalAction(GLOBAL_ACTION_BACK); return; }
        if (n.contains("يوتيوب") && n.contains("قلب")) { youtube(afterAla(t)); return; }
        if (n.startsWith("قلب على ") || n.startsWith("قلب فغوغل على ") || n.startsWith("قلب ليا على ")) {
            String q = afterAla(t);
            String p = pkg();
            if (p.contains("youtube") || p.contains("vending") || p.contains("snaptube")
                    || p.contains("chrome") || p.contains("via") || p.contains("discord")) typeSearch(q);
            else google(q);
            return;
        }
        if (n.startsWith("كتب ")) { type(t.substring(4)); return; }
        if (n.equals("هبط")) { scroll(true); return; }

        String app = stripVerb(n);
        if (!app.equals(n) || isKnownApp(app)) { openApp(alias(app)); return; }
    }

    private void goReels() {
        if (clickWords("reels", "ريلز")) return;
        tapAt(0.30f, 0.955f);
    }

    private void tapAt(float fx, float fy) {
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        Path path = new Path();
        path.moveTo(w * fx, h * fy);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build(), null, null);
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

    private String stripVerb(String n) {
        String[] verbs = {"ادخل ل", "ادخل ", "دخل ل", "دخل ", "افتح ", "فتح ", "حل ", "سير ل", "سير ", "مشي ل", "مشي ", "روح ل", "روح "};
        for (String v : verbs) if (n.startsWith(v)) return n.substring(v.length()).trim();
        return n;
    }

    private boolean isKnownApp(String n) { return !alias(n).equals(n); }
    private String afterAla(String t) { int i = t.indexOf("على "); return i < 0 ? t : t.substring(i + 4); }

    private String alias(String name) {
        String[][] apps = {
            {"WhatsApp", "واتساب", "وتساب", "الواتساب", "الوتساب", "واتس", "وتس", "whatsapp"},
            {"Instagram", "انستغرام", "انستا", "الانستغرام", "انستجرام", "instagram", "insta"},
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
        String clean = clean(name);
        String best = null; double bestScore = 0.72;
        for (String[] app : apps) {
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
        return c.replace('ث','س').replace('ذ','ز').replace('ض','ظ').replace('ق','ك');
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
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3) continue;
            if (!norm(parts[0]).equals(n) && similarity(clean(parts[0]), clean(n)) < 0.8) continue;
            switch (parts[1]) {
                case "OPEN": openApp(alias(parts[2])); break;
                case "YOUTUBE": youtube(parts[2]); break;
                case "GOOGLE": google(parts[2]); break;
                case "TYPE": type(parts[2]); break;
                case "DOWN": scroll(true); break;
                case "UP": scroll(false); break;
                case "BACK": performGlobalAction(GLOBAL_ACTION_BACK); break;
                case "HOME": performGlobalAction(GLOBAL_ACTION_HOME); break;
            }
            return true;
        }
        return false;
    }

    private void showNumbers() {
        clearBadges(); numbered.clear();
        String p = pkg();
        int limit = p.contains("youtube") ? 3
                : (p.contains("slayer") || p.contains("witcher") || p.contains("anime")) ? 12
                : p.contains("manga") ? 9 : 40;
        List<AccessibilityNodeInfo> found = new ArrayList<>();
        collect(getRootInActiveWindow(), found);
        Collections.sort(found, (a, b) -> {
            Rect ra = new Rect(), rb = new Rect();
            a.getBoundsInScreen(ra); b.getBoundsInScreen(rb);
            if (Math.abs(ra.top - rb.top) > 60) return ra.top - rb.top;
            return rb.left - ra.left;
        });
        for (AccessibilityNodeInfo node : found) {
            if (numbered.size() >= limit) break;
            Rect r = new Rect(); node.getBoundsInScreen(r);
            boolean overlap = false;
            for (AccessibilityNodeInfo kept : numbered) {
                Rect k = new Rect(); kept.getBoundsInScreen(k);
                if (Rect.intersects(r, k)) { overlap = true; break; }
            }
            if (!overlap) numbered.add(node);
        }
        for (int i = 0; i < numbered.size(); i++) {
            Rect r = new Rect(); numbered.get(i).getBoundsInScreen(r);
            TextView badge = new TextView(this);
            badge.setText(String.valueOf(i + 1));
            badge.setTextColor(Color.WHITE); badge.setTextSize(18);
            badge.setTypeface(null, Typeface.BOLD); badge.setGravity(Gravity.CENTER);
            GradientDrawable c = new GradientDrawable();
            c.setShape(GradientDrawable.OVAL); c.setColor(Color.rgb(211,47,47)); c.setStroke(4, Color.WHITE);
            badge.setBackground(c);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(95, 95,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, r.left + 10); lp.y = Math.max(0, r.centerY() - 47);
            wm.addView(badge, lp); badges.add(badge);
        }
    }

    private void collect(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        if (node.isClickable() && node.isVisibleToUser()) {
            Rect r = new Rect(); node.getBoundsInScreen(r);
            if (r.width() > w * 0.55 && r.height() > 70 && r.height() < h * 0.35
                    && r.top > h * 0.08 && r.bottom < h * 0.92) out.add(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), out);
    }

    private void clickNumber(int num) {
        if (num < 1 || num > numbered.size()) { toast("قول رقم أولا"); return; }
        AccessibilityNodeInfo node = numbered.get(num - 1);
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node != null) node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        clearBadges(); numbered.clear();
    }

    private void longClickNumber(int num) {
        if (num < 1 || num > numbered.size()) { toast("قول رقم أولا"); return; }
        AccessibilityNodeInfo node = numbered.get(num - 1);
        while (node != null && !node.isLongClickable() && !node.isClickable()) node = node.getParent();
        if (node != null) node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
        clearBadges(); numbered.clear();
    }

    private void clearBadges() {
        for (View v : badges) try { wm.removeView(v); } catch (Exception ignored) {}
        badges.clear();
    }

    private boolean clickWords(String... words) {
        AccessibilityNodeInfo node = findWords(getRootInActiveWindow(), words);
        if (node == null) return false;
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node == null) return false;
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return true;
    }

    private AccessibilityNodeInfo findWords(AccessibilityNodeInfo node, String... words) {
        if (node == null) return null;
        String s = norm(String.valueOf(node.getText()) + " " + node.getContentDescription());
        for (String w : words) if (s.contains(norm(w))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findWords(node.getChild(i), words);
            if (f != null) return f;
        }
        return null;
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

    private void swipeUp() { swipe(500, 1600, 500, 500); }
    private void swipeDown() { swipe(500, 500, 500, 1600); }
    private void swipe(int x1, int y1, int x2, int y2) {
        Path path = new Path(); path.moveTo(x1, y1); path.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 300)).build(), null, null);
    }

    private void openKeyboard() {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit == null) { toast("ما لقيتش فين تكتب"); return; }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo f = findEditable(node.getChild(i));
            if (f != null) return f;
        }
        return null;
    }

    private void typeSearch(String q) {
        clickWords("search", "بحث", "search apps");
        handler.postDelayed(() -> { type(q); handler.postDelayed(this::pressEnter, 600); }, 800);
    }

    private void pressEnter() {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit != null && Build.VERSION.SDK_INT >= 30)
            edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    private void type(String text) {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit == null) { toast("ما لقيتش فين نكتب"); return; }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        handler.postDelayed(() -> {
            AccessibilityNodeInfo e = findEditable(getRootInActiveWindow());
            if (e == null) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("hsisa", text));
            boolean pasted = e.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            if (!pasted) {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
        }, 400);
    }

    private void send() {
        if (clickWords("صيفط", "ارسال", "send")) return;
        tapAt(0.07f, 0.93f);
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

    private int numberOf(String s) {
        String[] words = {"واحد","جوج","ثلاثه","اربعه","خمسه","سته","سبعه","ثمانيه","تسعه","عشره",
                "حداش","طناش","تلطاش","ربعطاش","خمستاش","سطاش","سبعطاش","تمنطاش","تسعطاش","عشرين"};
        for (int i = 0; i < words.length; i++) if (norm(s).equals(words[i])) return i + 1;
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return -1; }
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase()
                .replaceAll("[\\u064B-\\u0652\\u0640]", "")
                .replace('ة','ه').replace('إ','ا').replace('أ','ا').replace('آ','ا')
                .replace('ى','ي').replaceAll("\\s+", " ");
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
