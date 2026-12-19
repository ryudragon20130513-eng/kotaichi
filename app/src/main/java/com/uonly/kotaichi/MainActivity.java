package com.uonly.kotaichi;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQ_CAPTURE = 10;
    private Button overlayBtn, notifBtn, startBtn, a11yBtn;
    private LinearLayout lvRow, floorRow, thrRow, actRow, panelRow, modeRow, pmodeRow;
    private Button boxBtn;
    private LinearLayout limitRow, minCpRow, movesRow, trashRow, trashLimitRow;
    private float dp;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(Color.rgb(13, 24, 48));
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.rgb(13, 24, 48));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp);
        col.setPadding(pad, pad, pad, pad);
        sv.addView(col);

        col.addView(text("こたいちチェッカー", 26, true, Color.WHITE));
        col.addView(text("ポケGOでポケモンの画面をスワイプするだけで、個体値とPvPのランクが上に出るよ", 14, false, Color.rgb(147, 166, 212)));
        col.addView(space(14));

        col.addView(text("じゅんび", 13, true, Color.rgb(147, 166, 212)));
        overlayBtn = button("① ほかのアプリの上に表示する許可", v -> startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))), false);
        col.addView(overlayBtn);
        notifBtn = button("② 通知の許可", v -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }, false);
        col.addView(notifBtn);
        col.addView(space(10));

        startBtn = button("スタート", v -> start(), true);
        col.addView(startBtn);
        col.addView(button("とめる", v -> {
            stopService(new Intent(this, ScanService.class));
            refresh();
        }, false));
        col.addView(space(16));

        col.addView(text("つかう機能", 13, true, Color.rgb(147, 166, 212)));
        col.addView(text("自動でやること", 13, false, Color.WHITE));
        modeRow = row(); col.addView(modeRow);
        col.addView(text("「手持ち登録」は評価をひらかないで、名前・CP・HPを読んで手持ちリストを作る（レイドに使う）", 12, false, Color.rgb(147, 166, 212)));
        col.addView(text("手持ち登録のしかた", 13, false, Color.WHITE));
        col.addView(text("何匹まで", 12, false, Color.rgb(147, 166, 212)));
        limitRow = row(); col.addView(limitRow);
        col.addView(text("CPがこれより下になったら止める", 12, false, Color.rgb(147, 166, 212)));
        minCpRow = row(); col.addView(minCpRow);
        col.addView(text("技も読む", 12, false, Color.rgb(147, 166, 212)));
        movesRow = row(); col.addView(movesRow);
        col.addView(text("おすすめ：ポケGOのボックスを「CP順」にならべて、一番上のポケモンから手持ち登録をスタートすると、強いのから登録できる。レイドに使うのは強いのだけだから「200匹まで」とか「CP2000より下で止める」にするとすぐ終わるよ。技を読まないほうが速い（技はおぼえられる技で計算する）", 12, false, Color.rgb(255, 210, 110)));
        boxBtn = button("手持ちリスト", v -> showBox(), false);
        col.addView(boxBtn);
        col.addView(button("レイドのパーティを出す", v -> startActivity(new Intent(this, RaidActivity.class)), true));
        col.addView(space(16));

        col.addView(text("せってい", 13, true, Color.rgb(147, 166, 212)));
        col.addView(text("パネル（ポケGOの上に出るやつ）", 13, false, Color.WHITE));
        panelRow = row();
        col.addView(panelRow);
        col.addView(text("「小さくしておく」にすると右に小さい「IV」だけ出て、タップすると結果が出る。パネルはいつも評価のバーにかぶらない場所に出るよ", 12, false, Color.rgb(147, 166, 212)));
        col.addView(text("いちばん上のLv", 13, false, Color.WHITE));
        lvRow = row();
        col.addView(lvRow);
        col.addView(text("最低の個体値（交換・レイドとか）", 13, false, Color.WHITE));
        floorRow = row();
        col.addView(floorRow);
        col.addView(space(16));

        col.addView(text("自動モード（パネルの「自動」をおすと動く）", 13, true, Color.rgb(147, 166, 212)));
        a11yBtn = button("③ 自動操作の許可", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)), false);
        col.addView(a11yBtn);
        col.addView(text("「インストールしたアプリ」→「こたいちチェッカー（自動）」をオン。オンにできないときは、アプリ情報の右上︙から「制限付き設定を許可」してからやってね", 12, false, Color.rgb(147, 166, 212)));
        col.addView(button("自動のログを見る（うまくいかないとき）", v -> showLog(), false));
        col.addView(text("何位以内なら", 13, false, Color.WHITE));
        thrRow = row();
        col.addView(thrRow);
        col.addView(text("やること", 13, false, Color.WHITE));
        actRow = row();
        col.addView(actRow);
        col.addView(text("博士に送る（どのリーグでも上位に入らない、ふつうのポケモン）", 13, false, Color.WHITE));
        trashRow = row(); col.addView(trashRow);
        col.addView(text("タグをつけるのは何匹まで", 12, false, Color.rgb(147, 166, 212)));
        trashLimitRow = row(); col.addView(trashLimitRow);
        col.addView(text("ふつうに出るポケモンだけ。伝説・幻・色ちがい・キラ・お気に入り・ニックネームつき・コスチューム・めずらしいポケモン（とその一家）はのこす。\n「タグ」：いらないポケモンに「捨てる」タグをつけていく。先にポケGOで「捨てる」っていうタグを1回作っておいてね（タグがないときは名前のうしろに「捨」をつける）。あとでポケGOの検索で #捨てる（または 捨）で出して、まとめて博士に送れる\n「送る」：1ぴきずつ博士に送る（おそい）。ボックスの一番左上からはじめてね", 12, false, Color.rgb(147, 166, 212)));
        col.addView(text("※自動中は1ぴきずつ右下のメダルをおして評価をひらいて、バーで個体値をちゃんと見てから決めるよ\n" +
                "※名前は「カチコールSL12位」みたいになる。自分でつけたニックネーム（カイリューML5みたいなの）は変えない\n" +
                "※自動でタップするアプリはポケGOのルールではダメって言われてるから、使うときは自分で決めてね", 12, false, Color.rgb(255, 210, 110)));
        col.addView(space(16));

        col.addView(text("つかいかた", 13, true, Color.rgb(147, 166, 212)));
        col.addView(text(
                "1. スタートをおして「画面全体」をえらぶ（ポケGOの上に小さい「IV」が出る）\n" +
                "   「IV」をタップすると、個体値チェック／手持ち登録をえらべる\n" +
                "2. ポケGOでポケモンの画面をひらく\n" +
                "3. パネルにポケモンの名前がでる\n" +
                "4. 右下のメダルで評価をひらくと、バーを読んで個体値と順位がでる\n" +
                "5. 自動にすると、評価をひらく→☆や名前→次のポケモン、を勝手にやる\n" +
                "6. パネルの「▼ IV」をタップで小さくなる。小さい「IV」をタップでまた出る\n\n" +
                "※ポケモンは名前で決める。ニックネームのときは見た目（色と形）で決める\n" +
                "※まちがってたらパネルの名前をタップすると次の候補になる\n" +
                "※パネルはCP・名前・HP・評価のバーにかぶらない場所に自動で出るよ",
                13, false, Color.rgb(205, 215, 240)));
        setContentView(sv);
        buildChips();
    }

    @Override
    protected void onResume() { super.onResume(); refresh(); }

    private void refresh() {
        boolean ov = Settings.canDrawOverlays(this);
        overlayBtn.setText((ov ? "✓ " : "") + "① ほかのアプリの上に表示する許可");
        boolean nt = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
        notifBtn.setText((nt ? "✓ " : "") + "② 通知の許可");
        notifBtn.setVisibility(Build.VERSION.SDK_INT >= 33 ? View.VISIBLE : View.GONE);
        a11yBtn.setText((AutoService.inst != null ? "✓ " : "") + "③ 自動操作の許可");
        boxBtn.setText("手持ちリスト（" + new Box(new java.io.File(getFilesDir(), "box.tsv")).list.size() + "匹）");
        startBtn.setText(ScanService.running ? "動いてるよ（もう一回おすとやりなおし）" : "スタート");
    }

    private void start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "先に①の許可をオンにしてね", Toast.LENGTH_LONG).show();
            return;
        }
        if (ScanService.running) stopService(new Intent(this, ScanService.class));
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CAPTURE) return;
        if (res != RESULT_OK || data == null) {
            Toast.makeText(this, "画面の許可がないと読めないよ", Toast.LENGTH_LONG).show();
            return;
        }
        Intent i = new Intent(this, ScanService.class).putExtra("code", res).putExtra("data", data);
        startForegroundService(i);
        Toast.makeText(this, "ポケGOをひらいてね", Toast.LENGTH_LONG).show();
        moveTaskToBack(true);
    }

    private void showBox() {
        Box b = new Box(new java.io.File(getFilesDir(), "box.tsv"));
        Calc calc; MoveDb db;
        try { calc = new Calc(asset("data.json"), asset("cpm.json")); db = new MoveDb(asset("moves.json"), asset("monextra.json")); }
        catch (Exception e) { return; }
        StringBuilder sb = new StringBuilder();
        java.util.List<Box.Entry> l = new java.util.ArrayList<>(b.list);
        l.sort((x, y) -> Integer.compare(y.cp, x.cp));
        for (Box.Entry e : l) {
            sb.append(calc.mons[e.mon].full()).append("  CP").append(e.cp);
            if (e.exact && e.a >= 0) sb.append("  ").append(e.a).append('/').append(e.d).append('/').append(e.h);
            if (e.fast >= 0) sb.append("\n   ").append(db.ja[e.fast]);
            for (int c : e.charged) sb.append(" / ").append(db.ja[c]);
            sb.append('\n');
        }
        if (sb.length() == 0) sb.append("まだだれもいないよ。「自動でやること」を「手持ち登録」にして、ポケGOで自動をおしてね");
        TextView tv = new TextView(this);
        tv.setText(sb); tv.setTextSize(13); tv.setTextIsSelectable(true);
        tv.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (12 * dp));
        ScrollView sv = new ScrollView(this); sv.addView(tv);
        new android.app.AlertDialog.Builder(this).setTitle("手持ち " + b.list.size() + "匹").setView(sv)
                .setPositiveButton("とじる", null)
                .setNegativeButton("ぜんぶ消す", (d, w) -> new android.app.AlertDialog.Builder(this).setMessage("手持ちリストをぜんぶ消す？")
                        .setPositiveButton("消す", (d2, w2) -> { b.clear(); refresh(); }).setNegativeButton("やめる", null).show())
                .show();
    }

    private String asset(String name) throws Exception {
        try (java.io.InputStream in = getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private void showLog() {
        StringBuilder sb = new StringBuilder();
        synchronized (ScanService.LOG) { for (String s : ScanService.LOG) sb.append(s).append('\n'); }
        if (sb.length() == 0) sb.append("まだ何もないよ。自動を動かしてから見てね");
        TextView tv = new TextView(this);
        tv.setText(sb); tv.setTextSize(12); tv.setTextIsSelectable(true);
        tv.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (12 * dp));
        ScrollView sv = new ScrollView(this); sv.addView(tv);
        new android.app.AlertDialog.Builder(this).setTitle("自動のログ").setView(sv).setPositiveButton("とじる", null).show();
    }

    // ---------- 設定のボタン ----------
    private void buildChips() {
        SharedPreferences sp = getSharedPreferences("kotaichi", MODE_PRIVATE);
        chips(modeRow, new int[]{0, 1}, new String[]{"個体値チェック", "手持ち登録"}, "autoMode", sp.getInt("autoMode", 0));
        chips(trashRow, new int[]{0, 1, 2, 3}, new String[]{"しない", "おためし", "タグ", "送る"}, "trash", sp.getInt("trash", 0));
        chips(trashLimitRow, new int[]{50, 100, 0}, new String[]{"50匹", "100匹", "ぜんぶ"}, "trashLimit", sp.getInt("trashLimit", 0));
        chips(limitRow, new int[]{50, 100, 200, 0}, new String[]{"50", "100", "200", "ぜんぶ"}, "boxLimit", sp.getInt("boxLimit", 0));
        chips(minCpRow, new int[]{0, 1500, 2000, 2500}, new String[]{"なし", "1500", "2000", "2500"}, "boxMinCp", sp.getInt("boxMinCp", 0));
        chips(movesRow, new int[]{0, 1}, new String[]{"読まない（速い）", "読む"}, "boxMoves", sp.getInt("boxMoves", 0));
        int pc = sp.getBoolean("startCollapsed", false) ? 1 : 0;
        chips(panelRow, new int[]{0, 1}, new String[]{"いつも出す", "小さくしておく"}, "panelTmp", pc);
        chips(lvRow, new int[]{78, 98, 100}, new String[]{"Lv40", "Lv50", "Lv51"}, "maxIdx", sp.getInt("maxIdx", 98));
        chips(floorRow, new int[]{0, 1, 5, 10, 12}, new String[]{"0", "1 交換", "5 親友", "10 レイド", "12 キラ"}, "floor", sp.getInt("floor", 0));
        chips(thrRow, new int[]{10, 50, 100, 300, 4096}, new String[]{"10位", "50位", "100位", "300位", "ぜんぶ"}, "thr", sp.getInt("thr", 100));
        chips(actRow, new int[]{0, 1, 2}, new String[]{"☆をつける", "名前に順位", "りょうほう"}, "act", sp.getInt("act", 0));
    }

    private void chips(LinearLayout row, int[] vals, String[] labels, String key, int cur) {
        row.removeAllViews();
        for (int i = 0; i < vals.length; i++) {
            final int v = vals[i];
            TextView t = new TextView(this);
            t.setText(labels[i]);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setPadding((int) (8 * dp), (int) (8 * dp), (int) (8 * dp), (int) (8 * dp));
            boolean on = v == cur;
            t.setTextColor(on ? Color.rgb(6, 40, 28) : Color.WHITE);
            t.setBackground(round(on ? Color.rgb(79, 209, 165) : Color.rgb(28, 47, 92), 18));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins((int) (2 * dp), 0, (int) (2 * dp), 0);
            t.setLayoutParams(lp);
            t.setOnClickListener(x -> {
                if (key.equals("panelTmp")) getSharedPreferences("kotaichi", MODE_PRIVATE).edit().putBoolean("startCollapsed", v == 1).apply();
                else getSharedPreferences("kotaichi", MODE_PRIVATE).edit().putInt(key, v).apply();
                if (key.equals("panelMode") && ScanService.running)
                    startService(new Intent(this, ScanService.class).setAction(ScanService.ACTION_MODE));
                buildChips();
            });
            row.addView(t);
        }
    }

    // ---------- 部品 ----------
    private TextView text(String s, float size, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, (int) (4 * dp), 0, (int) (4 * dp));
        t.setLineSpacing(0, 1.2f);
        return t;
    }

    private Button button(String s, View.OnClickListener l, boolean main) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setTextSize(15);
        b.setTextColor(main ? Color.rgb(6, 40, 28) : Color.WHITE);
        b.setBackground(round(main ? Color.rgb(79, 209, 165) : Color.rgb(28, 47, 92), 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (52 * dp));
        lp.setMargins(0, (int) (4 * dp), 0, (int) (4 * dp));
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, (int) (4 * dp), 0, (int) (8 * dp));
        return r;
    }

    private View space(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, (int) (h * dp)));
        return v;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(r * dp);
        return g;
    }
}
