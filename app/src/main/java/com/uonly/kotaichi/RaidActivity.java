package com.uonly.kotaichi;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** レイドのボスをえらぶと、手持ちから強い6ぴきを出す */
public class RaidActivity extends Activity {

    private Calc calc; private MoveDb db; private Box box;
    private float dp;
    private int boss = -1, tier = 2, weather = 0;
    private LinearLayout sugg, result, tierRow, weatherRow;
    private TextView bossLabel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(Color.rgb(13, 24, 48));
        try {
            calc = new Calc(asset("data.json"), asset("cpm.json"));
            db = new MoveDb(asset("moves.json"), asset("monextra.json"));
        } catch (Exception e) { finish(); return; }
        box = new Box(new File(getFilesDir(), "box.tsv"));

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.rgb(13, 24, 48));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * dp);
        col.setPadding(pad, pad, pad, pad);
        sv.addView(col);

        col.addView(text("レイドのパーティ", 24, true, Color.WHITE));
        col.addView(text("手持ち " + box.list.size() + "匹から、いちばん強い6ぴきを出すよ", 13, false, Color.rgb(147, 166, 212)));
        if (box.list.isEmpty())
            col.addView(text("まだ手持ちが登録されてないよ。アプリの「自動でやること」を「手持ち登録」にして、ポケGOで自動をおしてね", 13, false, Color.rgb(255, 210, 110)));

        col.addView(text("ボス", 13, true, Color.rgb(147, 166, 212)));
        EditText q = new EditText(this);
        q.setHint("ボスの名前（ひらがなでもOK）");
        q.setTextColor(Color.WHITE); q.setHintTextColor(Color.rgb(120, 140, 190));
        q.setSingleLine(true);
        col.addView(q);
        bossLabel = text("", 16, true, Color.rgb(79, 209, 165));
        col.addView(bossLabel);
        sugg = new LinearLayout(this); sugg.setOrientation(LinearLayout.VERTICAL);
        col.addView(sugg);
        q.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            public void onTextChanged(CharSequence s, int a, int b2, int c) { suggest(s.toString()); }
            public void afterTextChanged(Editable e) { }
        });

        col.addView(text("ボスの強さ", 13, true, Color.rgb(147, 166, 212)));
        tierRow = row(); col.addView(tierRow);
        col.addView(text("天気", 13, true, Color.rgb(147, 166, 212)));
        HorizontalScrollView hs = new HorizontalScrollView(this);
        weatherRow = row(); hs.addView(weatherRow); col.addView(hs);
        drawChips();

        result = new LinearLayout(this); result.setOrientation(LinearLayout.VERTICAL);
        col.addView(result);
        setContentView(sv);
    }

    private void suggest(String s) {
        sugg.removeAllViews();
        String k = Kana.norm(s);
        if (k.isEmpty()) return;
        int n = 0;
        for (int i = 0; i < calc.mons.length && n < 8; i++) {
            if (!Kana.norm(calc.mons[i].name).startsWith(k)) continue;
            final int mi = i;
            TextView t = text(calc.mons[i].full(), 15, false, Color.WHITE);
            t.setPadding((int) (8 * dp), (int) (10 * dp), (int) (8 * dp), (int) (10 * dp));
            t.setOnClickListener(v -> { boss = mi; sugg.removeAllViews(); compute(); });
            sugg.addView(t);
            n++;
        }
    }

    private void drawChips() {
        chips(tierRow, Raid.TIER, tier, i -> { tier = i; drawChips(); compute(); });
        chips(weatherRow, MoveDb.WEATHER, weather, i -> { weather = i; drawChips(); compute(); });
    }

    interface Pick { void on(int i); }

    private void chips(LinearLayout row, String[] labels, int cur, Pick p) {
        row.removeAllViews();
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            TextView t = new TextView(this);
            t.setText(labels[i]); t.setTextSize(13); t.setGravity(Gravity.CENTER);
            t.setPadding((int) (12 * dp), (int) (8 * dp), (int) (12 * dp), (int) (8 * dp));
            boolean on = i == cur;
            t.setTextColor(on ? Color.rgb(6, 40, 28) : Color.WHITE);
            t.setBackground(round(on ? Color.rgb(79, 209, 165) : Color.rgb(28, 47, 92), 18));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, (int) (6 * dp), 0);
            t.setLayoutParams(lp);
            t.setOnClickListener(v -> p.on(k));
            row.addView(t);
        }
    }

    private void compute() {
        result.removeAllViews();
        if (boss < 0) return;
        Calc.Mon bm = calc.mons[boss];
        StringBuilder ty = new StringBuilder();
        for (int t : db.monTypes[boss]) ty.append(MoveDb.TYPE_JA[t]).append(' ');
        bossLabel.setText("ボス: " + bm.full() + "（" + ty.toString().trim() + "）");
        if (box.list.isEmpty()) return;
        List<Raid.Pick> picks = Raid.rank(calc, db, box.list, boss, tier, weather);
        result.addView(text("おすすめ6ぴき", 15, true, Color.rgb(147, 166, 212)));
        List<Raid.Pick> top = picks.subList(0, Math.min(6, picks.size()));
        for (int i = 0; i < top.size(); i++) {
            Raid.Pick p = top.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding((int) (12 * dp), (int) (10 * dp), (int) (12 * dp), (int) (10 * dp));
            card.setBackground(round(Color.rgb(21, 36, 74), 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, (int) (6 * dp), 0, 0);
            card.setLayoutParams(lp);
            String nm = (i + 1) + ". " + calc.mons[p.e.mon].full() + "  CP" + p.e.cp + (p.e.nick.isEmpty() ? "" : "（" + p.e.nick + "）");
            card.addView(text(nm, 16, true, Color.WHITE));
            boolean known = p.e.fast >= 0;
            String mv = db.ja[p.fast] + " / " + (p.charged >= 0 ? db.ja[p.charged] : "技1だけ") + (known ? "" : "（技はまだ読んでないから、おぼえられる技で計算）");
            card.addView(text(mv, 13, false, known ? Color.rgb(205, 215, 240) : Color.rgb(255, 210, 110)));
            card.addView(text(String.format(Locale.ROOT, "1秒のダメージ %.1f ・ たおれるまでのダメージ %.0f", p.dps, p.tdo), 12, false, Color.rgb(147, 166, 212)));
            result.addView(card);
        }
        if (picks.size() > 6) result.addView(text("※ボスの技はわからないから、おぼえる技の平均で受けるダメージを見てるよ", 12, false, Color.rgb(147, 166, 212)));
    }

    private String asset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private TextView text(String s, float size, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, (int) (4 * dp), 0, (int) (4 * dp));
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, (int) (4 * dp), 0, (int) (8 * dp));
        return r;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(r * dp);
        return g;
    }
}
