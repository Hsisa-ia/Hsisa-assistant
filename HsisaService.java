package ma.hsisa.assistant;

import android.accessibilityservice.AccessibilityService;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.speech.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;

public class HsisaService extends AccessibilityService {
    public static HsisaService instance;
    private WindowManager wm;
    private final List<View> badges = new ArrayList<>();
    private final List<AccessibilityNodeInfo> numbered = new ArrayList<>();

    @Override public void onServiceConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        Button mic = new Button(this);
        mic.setText("🎤");
        mic.setTextSize(22);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.rgb(0, 150, 136));
        mic.setBackground(bg);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                170, 170, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.END;
        p.x = 30; p.y = 260;
        mic.setOnClickListener(v -> listen());
        wm.addView(mic, p);
    }

    private void listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("الميكرو ما خدامش"); return; }
        SpeechRecognizer sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty()) { toast(r.get(0)); run(r.get(0)); }
                sr.destroy();
            }
            public void onError(int e) { toast("ما سمعتكش، عاود"); sr.destroy(); }
            public void onReadyForSpeech(Bundle b) { toast("كنسمعك..."); }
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
        sr.startListening(i);
    }

    public void run(String text) {
        if (text == null) return;
        String t = text.trim();
        String n = norm(t);
        if (runCustom(n)) return;
        if (n.equals("رقم") || n.equals("ارقام") || n.equals("الأرقام")) { showNumbers(); return; }
        if (n.startsWith("سير عند ") || n.startsWith("برك على رقم ") || n.startsWith("رقم ")) {
            int num = numberOf(n.replace("سير عند ", "").replace("برك على رقم ", "").replace("رقم ", "").trim());
            clickNumber(num); return;
        }
        if (n.contains("فتح الكلافي") || n.contains("حل الكلافي")) { openKeyboard(); return; }
        if (n.equals("صيفط") || n.equals("ارسال") || n.equals("إرسال")) { send(); return; }
        if (n.equals("ساليت")) { clearBadges(); performGlobalAction(GLOBAL_ACTION_BACK); return; }
        if (n.startsWith("قلب فيوتيوب على ") || n.startsWith("قلب ف يوتيوب على ")) {
            youtube(t.substring(t.indexOf("على ") + 4)); return;
        }
        if (n.startsWith("قلب فغوغل على ") || n.startsWith("قلب على ")) {
            google(t.substring(t.indexOf("على ") + 4)); return;
        }
        if (n.startsWith("حل ") || n.startsWith("افتح ") || n.startsWith("فتح ")) {
            openApp(t.substring(t.indexOf(' ') + 1)); return;
        }
        if (n.startsWith("كتب ")) { type(t.substring(4)); return; }
        if (n.equals("هبط")) { scroll(true); return; }
        if (n.equals("طلع")) { scroll(false); return; }
        if (n.equals("رجع")) { performGlobalAction(GLOBAL_ACTION_BACK); return; }
        if (n.equals("خرج")) { performGlobalAction(GLOBAL_ACTION_HOME); return; }
        toast("ما فهمتش: " + t);
    }

    private boolean runCustom(String n) {
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3 || !norm(parts[0]).equals(n)) continue;
            switch (parts[1]) {
                case "OPEN": openApp(parts[2]); break;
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
        collect(getRootInActiveWindow());
        for (int i = 0; i < numbered.size(); i++) {
            Rect r = new Rect();
            numbered.get(i).getBoundsInScreen(r);
            TextView badge = new TextView(this);
            badge.setText(String.valueOf(i + 1));
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(16);
            badge.setPadding(14, 4, 14, 4);
            badge.setBackgroundColor(Color.rgb(211, 47, 47));
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.START;
            p.x = Math.max(0, r.left); p.y = Math.max(0, r.top);
            wm.addView(badge, p);
            badges.add(badge);
        }
        toast("لقيت " + numbered.size() + "، قول سير عند الرقم");
    }

    private void collect(AccessibilityNodeInfo node) {
        if (node == null || numbered.size() >= 40) return;
        if (node.isClickable() && node.isVisibleToUser()) numbered.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i));
    }

    private void clickNumber(int num) {
        if (num < 1 || num > numbered.size()) { toast("قول رقم أولا"); return; }
        AccessibilityNodeInfo node = numbered.get(num - 1);
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node != null) node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        clearBadges();
    }

    private void clearBadges() {
        for (View v : badges) try { wm.removeView(v); } catch (Exception ignored) {}
        badges.clear();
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
            AccessibilityNodeInfo found = findEditable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private void type(String text) {
        AccessibilityNodeInfo edit = findEditable(getRootInActiveWindow());
        if (edit == null) { toast("فتح الكلافي أولا"); return; }
        CharSequence old = edit.getText();
        String value = (old == null || old.toString().startsWith("Message") ? "" : old + " ") + text;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value.trim());
        edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    private void send() {
        AccessibilityNodeInfo node = findSend(getRootInActiveWindow());
        if (node == null) { toast("ما لقيتش زر صيفط"); return; }
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node != null) node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo findSend(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String s = norm(String.valueOf(node.getText()) + " " + node.getContentDescription());
        if (s.contains("صيفط") || s.contains("ارسال") || s.contains("send")) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findSend(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private void scroll(boolean down) {
        AccessibilityNodeInfo node = findScrollable(getRootInActiveWindow());
        if (node != null) node.performAction(down
                ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findScrollable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    private void openApp(String name) {
        String wanted = norm(name);
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : getPackageManager().queryIntentActivities(main, 0)) {
            String label = norm(info.loadLabel(getPackageManager()).toString());
            if (label.contains(wanted) || wanted.contains(label)) {
                Intent launch = getPackageManager().getLaunchIntentForPackage(info.activityInfo.packageName);
                if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch); }
                return;
            }
        }
        toast("ما لقيتش تطبيق " + name);
    }

    private void youtube(String q) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
        i.setPackage("com.google.android.youtube");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) {
            i.setPackage(null); startActivity(i);
        }
    }

    private void google(String q) {
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private int numberOf(String s) {
        String[] words = {"واحد", "جوج", "ثلاثه", "اربعه", "خمسه", "سته", "سبعه", "ثمانيه", "تسعه", "عشره"};
        for (int i = 0; i < words.length; i++) if (norm(s).equals(words[i])) return i + 1;
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return -1; }
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase()
                .replace('ة', 'ه').replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
                .replace('ى', 'ي').replaceAll("\\s+", " ");
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
