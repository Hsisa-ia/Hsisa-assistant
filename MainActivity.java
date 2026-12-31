package ma.hsisa.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.*;

public class MainActivity extends Activity {
    private LinearLayout list;
    private final String[] labels = {"حل تطبيق", "قلب فيوتيوب على", "قلب فغوغل على", "كتب", "هبط", "طلع", "رجع", "خرج"};
    private final String[] types = {"OPEN", "YOUTUBE", "GOOGLE", "TYPE", "DOWN", "UP", "BACK", "HOME"};

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 96, 48, 48);
        l.setFitsSystemWindows(true);
        scroll.addView(l);

        TextView help = new TextView(this);
        help.setTextSize(18);
        help.setText("1. عطي صلاحية الميكرو\n2. شعل Hsisa فـ Accessibility\n3. ضغط على 🎤 وقول أمر، ولا:\n"
                + "رقم، سير عند جوج، فتح الكلافي، صيفط، ساليت");
        l.addView(help);
        add(l, "صلاحية الميكرو", v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1));
        add(l, "Accessibility", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        EditText box = new EditText(this);
        box.setHint("جرب أمر بالكتابة");
        l.addView(box);
        add(l, "نفذ", v -> {
            if (HsisaService.instance == null) toast("شعل Accessibility أولا");
            else HsisaService.instance.run(box.getText().toString());
        });

        TextView title = new TextView(this);
        title.setTextSize(20);
        title.setText("\nالأوامر ديالي");
        l.addView(title);

        EditText phrase = new EditText(this);
        phrase.setHint("الجملة لي غادي تقولها، بحال: سير ليوتيوب");
        l.addView(phrase);

        Spinner action = new Spinner(this);
        action.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        l.addView(action);

        EditText arg = new EditText(this);
        arg.setHint("شنو بالضبط؟ بحال: يوتيوب، ولا كورة، خليه خاوي إلا ما خاصوش");
        l.addView(arg);

        add(l, "زيد هاد الأمر", v -> {
            String p = phrase.getText().toString().trim();
            if (p.isEmpty()) { toast("كتب الجملة أولا"); return; }
            String line = p + "|" + types[action.getSelectedItemPosition()] + "|" + arg.getText().toString().trim();
            SharedPreferences sp = getSharedPreferences("hsisa", MODE_PRIVATE);
            String old = sp.getString("commands", "");
            sp.edit().putString("commands", old.isEmpty() ? line : old + "\n" + line).apply();
            phrase.setText(""); arg.setText("");
            toast("تزاد: " + p);
            refresh();
        });

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(list);
        refresh();
        setContentView(scroll);
    }

    private void refresh() {
        list.removeAllViews();
        String saved = getSharedPreferences("hsisa", MODE_PRIVATE).getString("commands", "");
        if (saved.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("ما عندك حتى أمر مسجل دابا");
            list.addView(t);
            return;
        }
        for (String line : saved.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 3) continue;
            LinearLayout row = new LinearLayout(this);
            TextView t = new TextView(this);
            t.setText(parts[0] + "  ←  " + labelOf(parts[1]) + " " + parts[2]);
            t.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(t);
            Button del = new Button(this);
            del.setText("مسح");
            del.setOnClickListener(v -> {
                StringBuilder keep = new StringBuilder();
                for (String x : getSharedPreferences("hsisa", MODE_PRIVATE)
                        .getString("commands", "").split("\n"))
                    if (!x.equals(line)) keep.append(keep.length() > 0 ? "\n" : "").append(x);
                getSharedPreferences("hsisa", MODE_PRIVATE).edit()
                        .putString("commands", keep.toString()).apply();
                refresh();
            });
            row.addView(del);
            list.addView(row);
        }
    }

    private String labelOf(String type) {
        for (int i = 0; i < types.length; i++) if (types[i].equals(type)) return labels[i];
        return type;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void add(LinearLayout l, String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(click);
        l.addView(b);
    }
}
