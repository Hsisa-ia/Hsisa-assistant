package ma.hsisa.assistant;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.os.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class MainActivity extends Activity {
    private LinearLayout root;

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
        t.setText(s); t.setTextSize(28);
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
        info.setText("ختار التطبيق، غادي يدخلك ليه، جر النقطة الحمرا فوق الحاجة لي بغيتي، سميها وسجل");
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
            String pkg = info.activityInfo.packageName;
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
            btn.setOnClickListener(v -> openAndPlace(pkg));
            root.addView(btn);
        }
    }

    private void openAndPlace(String pkg) {
        if (HsisaService.instance == null) {
            Toast.makeText(this, "شعل Accessibility ديال Hsisa أولا", Toast.LENGTH_LONG).show();
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
        new Handler(Looper.getMainLooper()).postDelayed(
                () -> HsisaService.instance.startPlacing(), 1800);
    }

    private String boundName(String value) {
        String[] p = value.split(",");
        if (p.length < 2) return "";
        try {
            return new String(Base64.decode(p[1], Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private void showMine() {
        root.removeAllViews();
        root.addView(title("الأزرار ديالي"));
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        Set<String> seen = new HashSet<>();
        boolean any = false;
        for (String line : saved.split("\n")) {
            String[] p = line.split("\\|", 3);
            if (p.length < 3) continue;
            if (!p[1].equals("TAP") && !p[1].equals("ELEMENT")) continue;
            String base = p[0].replace("دير ", "").replace("صوني ", "").replace("برك على ", "");
            if (!seen.add(base + p[1])) continue;
            any = true;
            TextView t = new TextView(this);
            if (p[1].equals("ELEMENT"))
                t.setText("⭐  " + base + "  مربوط بـ " + boundName(p[2]));
            else
                t.setText("⭐  " + base + "  مربوط بـ البلاصة");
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
}
