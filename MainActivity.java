package ma.hsisa.assistant;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    private LinearLayout root;
    private String chosenApp = "";
    private float tapX = 0.5f, tapY = 0.5f;
    private TextView dot;
    private FrameLayout phone;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 50, 40, 50);
        scroll.addView(root);
        setContentView(scroll);
        home();
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(28); t.setTextColor(Color.BLACK);
        t.setPadding(0, 10, 0, 30);
        return t;
    }

    private Button bigButton(String s) {
        Button btn = new Button(this);
        btn.setText(s); btn.setTextSize(20);
        btn.setPadding(20, 35, 20, 35);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        btn.setLayoutParams(lp);
        return btn;
    }

    private void home() {
        root.removeAllViews();
        root.addView(title("Hsisa"));
        TextView info = new TextView(this);
        info.setText("صاوب أزرار ديالك، سميهم، وقول سميتهم بصوتك");
        info.setTextSize(17); info.setPadding(0, 0, 0, 25);
        root.addView(info);

        Button apps = bigButton("📱  التطبيقات");
        apps.setOnClickListener(v -> showApps());
        root.addView(apps);

        Button mine = bigButton("⭐  الأزرار ديالي");
        mine.setOnClickListener(v -> showMine());
        root.addView(mine);
    }

    private void showApps() {
        root.removeAllViews();
        root.addView(title("ختار التطبيق"));
        Button back = bigButton("رجع");
        back.setOnClickListener(v -> home());
        root.addView(back);

        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = getPackageManager().queryIntentActivities(main, 0);
        Collections.sort(list, (a, b) -> a.loadLabel(getPackageManager()).toString()
                .compareToIgnoreCase(b.loadLabel(getPackageManager()).toString()));

        for (ResolveInfo info : list) {
            String label = info.loadLabel(getPackageManager()).toString();
            Button btn = new Button(this);
            btn.setText(label); btn.setTextSize(18);
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            btn.setPadding(30, 28, 30, 28);
            try {
                android.graphics.drawable.Drawable icon = info.loadIcon(getPackageManager());
                icon.setBounds(0, 0, 90, 90);
                btn.setCompoundDrawables(icon, null, null, null);
                btn.setCompoundDrawablePadding(25);
            } catch (Exception ignored) {}
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 6, 0, 6);
            btn.setLayoutParams(lp);
            btn.setOnClickListener(v -> { chosenApp = label; addButtonScreen(); });
            root.addView(btn);
        }
    }

    private void addButtonScreen() {
        root.removeAllViews();
        root.addView(title("زر جديد في " + chosenApp));

        TextView hint = new TextView(this);
        hint.setText("برك في الشاشة على البلاصة لي بغيتي الزر يكون فيها");
        hint.setTextSize(16); hint.setPadding(0, 0, 0, 20);
        root.addView(hint);

        phone = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(230, 230, 230));
        bg.setCornerRadius(40); bg.setStroke(5, Color.GRAY);
        phone.setBackground(bg);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1100);
        phone.setLayoutParams(plp);

        dot = new TextView(this);
        dot.setText("●"); dot.setTextColor(Color.RED); dot.setTextSize(34);
        dot.setGravity(Gravity.CENTER);
        phone.addView(dot, new FrameLayout.LayoutParams(110, 110));
        phone.post(this::placeDot);

        phone.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                tapX = Math.max(0f, Math.min(1f, e.getX() / v.getWidth()));
                tapY = Math.max(0f, Math.min(1f, e.getY() / v.getHeight()));
                placeDot();
            }
            return true;
        });
        root.addView(phone);

        EditText name = new EditText(this);
        name.setHint("سمية الزر، مثلا apple video");
        name.setTextSize(19); name.setPadding(25, 35, 25, 35);
        root.addView(name);

        Button save = bigButton("سجل الزر");
        save.setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) { toast("كتب السمية أولا"); return; }
            saveButton(n);
            toast("تسجل: " + n);
            showMine();
        });
        root.addView(save);

        Button back = bigButton("رجع");
        back.setOnClickListener(v -> showApps());
        root.addView(back);
    }

    private void placeDot() {
        if (phone.getWidth() == 0) return;
        dot.setX(tapX * phone.getWidth() - 55);
        dot.setY(tapY * phone.getHeight() - 55);
    }

    private void saveButton(String name) {
        SharedPreferences sp = getSharedPreferences("hsisa", MODE_PRIVATE);
        String old = sp.getString("commands", "");
        String value = tapX + "," + tapY;
        StringBuilder sb = new StringBuilder(old);
        if (!old.isEmpty() && !old.endsWith("\n")) sb.append("\n");
        sb.append(name).append("|TAP|").append(value).append("\n");
        sb.append("دير ").append(name).append("|TAP|").append(value).append("\n");
        sb.append("صوني ").append(name).append("|TAP|").append(value).append("\n");
        sb.append("برك على ").append(name).append("|TAP|").append(value).append("\n");
        sp.edit().putString("commands", sb.toString()).apply();
    }

    private void showMine() {
        root.removeAllViews();
        root.addView(title("الأزرار ديالي"));
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        Set<String> seen = new HashSet<>();
        boolean any = false;
        for (String line : saved.split("\n")) {
            String[] p = line.split("\\|", 3);
            if (p.length < 3 || !p[1].equals("TAP")) continue;
            String base = p[0].replace("دير ", "").replace("صوني ", "").replace("برك على ", "");
            if (!seen.add(base)) continue;
            any = true;
            TextView t = new TextView(this);
            t.setText("⭐  " + base);
            t.setTextSize(20); t.setPadding(20, 25, 20, 25);
            root.addView(t);
        }
        if (!any) {
            TextView t = new TextView(this);
            t.setText("ما عندك حتى زر دابا");
            t.setTextSize(18);
            root.addView(t);
        }
        Button add = bigButton("زيد زر");
        add.setOnClickListener(v -> showApps());
        root.addView(add);
        Button back = bigButton("رجع");
        back.setOnClickListener(v -> home());
        root.addView(back);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
