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
    private LinearLayout lvRow, floorRow, thrRow, actRow;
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

        col.addView(text("せってい", 13, true, Color.rgb(147, 166, 212)));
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
        col.addView(button("☆の位置をあわせる（ポケGOの上でやる）", v -> {
            if (!ScanService.running) { Toast.makeText(this, "先にスタートしてね", Toast.LENGTH_LONG).show(); return; }
            startService(new Intent(this, ScanService.class).setAction(ScanService.ACTION_CALIB));
            Toast.makeText(this, "ポケGOでポケモンの画面をひらいて、赤い丸を☆にあわせてね", Toast.LENGTH_LONG).show();
            moveTaskToBack(true);
        }, false));
        col.addView(text("何位以内なら", 13, false, Color.WHITE));
        thrRow = row();
        col.addView(thrRow);
        col.addView(text("やること", 13, false, Color.WHITE));
        actRow = row();
        col.addView(actRow);
        col.addView(text("※個体値の候補がいくつかあるときは、候補ぜんぶで一番わるい順位でも入ってるときだけやるよ（まちがって☆つけないように）\n" +
                "※名前は「カチコールSL12位」みたいになる（候補が何こかあると「SL12-80」）。自分でつけたニックネーム（カイリューML5みたいなの）は変えない\n" +
                "※自動でタップするアプリはポケGOのルールではダメって言われてるから、使うときは自分で決めてね", 12, false, Color.rgb(255, 210, 110)));
        col.addView(space(16));

        col.addView(text("つかいかた", 13, true, Color.rgb(147, 166, 212)));
        col.addView(text(
                "1. スタートをおして「画面全体」をえらぶ\n" +
                "2. ポケGOでポケモンの画面をひらく\n" +
                "3. 上にでるパネルにランクがでる（スワイプで次のポケモン）\n" +
                "4. CPとHPだけだと候補がいくつかでる。◀▶で見れるよ\n" +
                "5. 評価（チームリーダーの）をひらくと、バーを読んで個体値が1こに決まる\n" +
                "6. パネルの上の「≡ IV」をタップで小さくなる。ひっぱると動かせる\n\n" +
                "※ポケモンは見た目（色と形）で決めてる。ニックネームでもOK\n" +
                "※まちがってたらパネルの名前をタップすると次の候補になる\n" +
                "※パネルがCPや名前やHPにかぶってると読めないから、かぶらないとこに動かしてね",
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

    // ---------- 設定のボタン ----------
    private void buildChips() {
        SharedPreferences sp = getSharedPreferences("kotaichi", MODE_PRIVATE);
        chips(lvRow, new int[]{78, 98, 100}, new String[]{"Lv40", "Lv50", "Lv51"}, "maxIdx", sp.getInt("maxIdx", 98));
        chips(floorRow, new int[]{0, 1, 5, 10, 12}, new String[]{"0", "1 交換", "5 親友", "10 レイド", "12 キラ"}, "floor", sp.getInt("floor", 0));
        chips(thrRow, new int[]{10, 50, 100, 300}, new String[]{"10位", "50位", "100位", "300位"}, "thr", sp.getInt("thr", 100));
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
                getSharedPreferences("kotaichi", MODE_PRIVATE).edit().putInt(key, v).apply();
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
