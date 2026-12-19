package com.uonly.kotaichi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/** 画面をうつして文字を読んで、結果を上にだす */
public class ScanService extends Service {

    public static final String ACTION_STOP = "com.uonly.kotaichi.STOP";
    public static final String ACTION_CALIB = "com.uonly.kotaichi.CALIB";
    public static final String ACTION_MODE = "com.uonly.kotaichi.MODE";
    public static volatile boolean running = false;

    // 自動モードの記録（アプリの「ログを見る」で見れる）
    public static final java.util.ArrayDeque<String> LOG = new java.util.ArrayDeque<>();
    public static void log(String s) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date()) + " " + s;
        synchronized (LOG) { LOG.addLast(line); while (LOG.size() > 120) LOG.removeFirst(); }
    }

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler bg;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private OverlayView ov;
    private WindowManager.LayoutParams lp;
    private TextRecognizer recognizer;
    private Calc calc;
    private Vision vision;
    private MoveDb db;
    private Box box;
    private Battle battle;
    private int W, H, dpi;

    private volatile int[] mask = null;
    private int[] prevSig = null;
    private boolean changed = true, busy = false, stopped = false;
    private int stable = 0;
    private int[] px;

    // 最後に読んだポケモン（評価画面で使う）
    private List<Integer> lastMons = new ArrayList<>();
    private int lastCp = -1, lastHp = -1;

    // 見た目でえらんだポケモンの候補（いい順）
    private final List<Integer> species = new ArrayList<>();
    private int speciesIdx = 0, curHp = -1;
    private final java.util.Map<Integer, List<Integer>> cpMap = new java.util.HashMap<>();

    // 自動モード
    private volatile boolean auto = false;
    private boolean autoBusy = false;
    private int failCount = 0, stallCount = 0;
    private long lastProcessAt = 0, swipeAt = 0;
    private Parser.Reading lastRead = null;

    // 個体値の候補
    private final List<Calc.Cand> cands = new ArrayList<>();
    private boolean exact = false;
    private int candIdx = 0;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_CALIB.equals(intent.getAction())) { if (ov != null) showCalib(); return START_NOT_STICKY; }
        if (ACTION_MODE.equals(intent.getAction())) { if (ov != null || bv != null) applyMode(); return START_NOT_STICKY; }
        startAsForeground();
        if (projection != null) return START_NOT_STICKY;
        int code = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");
        if (data == null) { stopSelf(); return START_NOT_STICKY; }
        try {
            setup(code, data);
            running = true;
        } catch (Exception e) {
            Toast.makeText(this, "はじめられなかった: " + e.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("scan", "読みとり中", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ch);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ScanService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "scan")
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle("こたいちチェッカー動いてるよ")
                .setContentText("ポケGOでポケモンの画面をひらくと読みとるよ")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_app), "とめる", stop).build())
                .build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
    }

    private void setup(int code, Intent data) throws Exception {
        calc = new Calc(asset("data.json"), asset("cpm.json"));
        try (InputStream in = getAssets().open("refs.bin")) { vision = new Vision(new java.io.BufferedInputStream(in)); }
        db = new MoveDb(asset("moves.json"), asset("monextra.json"));
        box = new Box(new java.io.File(getFilesDir(), "box.tsv"));
        battle = new Battle(calc, db);
        for (String line : asset("wild.txt").split("\n")) { line = line.trim(); if (!line.isEmpty() && !line.startsWith("#")) WILD.add(line); }
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        W = dm.widthPixels; H = dm.heightPixels; dpi = dm.densityDpi;

        thread = new HandlerThread("scan");
        thread.start();
        bg = new Handler(thread.getLooper());

        recognizer = TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) throw new IllegalStateException("画面の許可がない");
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { main.post(() -> stopSelf()); }
        }, bg);
        reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2);
        display = projection.createVirtualDisplay("kotaichi", W, H, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, bg);

        addOverlay();
        bg.postDelayed(tick, 600);
        prefs().edit().putInt("panelMode", 0).apply(); // バトルのパネルは今はなし
    }

    private String asset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    // ---------------- パネル ----------------
    private void addOverlay() {
        ov = new OverlayView(this);
        SharedPreferences sp = getSharedPreferences("kotaichi", MODE_PRIVATE);
        lp = new WindowManager.LayoutParams(
                ov.wantWidth(W), ov.wantHeight(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        ov.setCollapsed(true); // さいしょは小さい「IV」ロゴだけ
        lp.width = ov.wantWidth(W); lp.height = ov.wantHeight();
        placePanel();
        ov.setListener(new OverlayView.Listener() {
            @Override public void onMove(int dx, int dy, boolean end) {
                // パネルは決まった場所から動かさない（評価のバーやCP・名前にかぶらないように）
            }
            @Override public void onPrev() { if (!cands.isEmpty()) { candIdx = (candIdx - 1 + cands.size()) % cands.size(); bg.post(() -> showCand()); } }
            @Override public void onNext() { if (!cands.isEmpty()) { candIdx = (candIdx + 1) % cands.size(); bg.post(() -> showCand()); } }
            @Override public void onStop() { stopSelf(); }
            @Override public void onAuto() {
                if (AutoService.inst == null) {
                    Toast.makeText(ScanService.this, "先にアプリで「自動操作の許可」をオンにしてね", Toast.LENGTH_LONG).show();
                    return;
                }
                auto = !auto;
                ov.setAuto(auto);
                if (auto) startRunner();
            }
            @Override public void onSpecies() {
                if (species.size() > 1) bg.post(() -> {
                    speciesIdx = (speciesIdx + 1) % species.size();
                    if (exact && lastBars != null) showExact(species.get(speciesIdx));
                    else showSpeciesOnly();
                });
            }
            @Override public void onToggle() {
                if (ov.isCollapsed()) { showMenu(); return; }
                ov.setCollapsed(true);
                lp.width = ov.wantWidth(W); lp.height = ov.wantHeight();
                placePanel();
                wm.updateViewLayout(ov, lp);
                updateMask();
            }
        });
        wm.addView(ov, lp);
        updateMask();
    }

    /** パネルの場所：HPの下〜評価の「こうげき」の上のすきま。小さいときは右のHPの横 */
    private void placePanel() {
        if (ov.isCollapsed()) {
            lp.x = W - lp.width - (int) (8 * getResources().getDisplayMetrics().density);
            lp.y = (int) (H * 0.49f);
        } else {
            lp.x = (W - lp.width) / 2;
            int top = (int) (H * 0.488f), bottomLimit = (int) (H * 0.655f);
            if (top + lp.height > bottomLimit) top = Math.max((int) (H * 0.49f), bottomLimit - lp.height);
            lp.y = top;
        }
        clampPos();
    }

    private void clampPos() {
        lp.x = Math.max(0, Math.min(W - lp.width, lp.x));
        lp.y = Math.max(0, Math.min(H - lp.height, lp.y));
    }

    private void updateMask() {
        ov.post(() -> {
            int[] loc = new int[2];
            ov.getLocationOnScreen(loc);
            int pad = 6;
            mask = new int[]{loc[0] - pad, loc[1] - pad, loc[0] + ov.getWidth() + pad, loc[1] + ov.getHeight() + pad};
        });
    }

    private void ui(Runnable r) { main.post(() -> { if (!stopped && ov != null) r.run(); }); }

    // ---------------- 読みとりループ ----------------
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            try { step(); } catch (Exception ignored) { }
            if (!stopped) bg.postDelayed(this, 220);
        }
    };

    private void step() {
        if (runner != null || bv != null) return; // 自動中・バトル中はそっちが画面を見る
        Image img = reader.acquireLatestImage();
        if (img == null) return;
        Bitmap bmp;
        try { bmp = toBitmap(img); } finally { img.close(); }
        if (bmp == null || bmp.getWidth() != W || bmp.getHeight() != H) return; // 横向きとかは読まない
        int[] m = mask;
        int[] sig = signature(bmp, m);
        int diff = prevSig == null ? 999 : sigDiff(sig, prevSig);
        int bigCells = prevSig == null ? 0 : bigCells(sig, prevSig);
        prevSig = sig;
        if (diff > 6 || bigCells > 2) {
            if (!changed) ui(() -> ov.showReading());
            changed = true; stable = 0;
            return;
        }
        stable++;
        if (changed && stable >= 1 && !busy) {
            changed = false;
            process(bmp, m);
        }
    }

    private Bitmap toBitmap(Image img) {
        Image.Plane pl = img.getPlanes()[0];
        ByteBuffer buf = pl.getBuffer();
        int w = img.getWidth(), h = img.getHeight();
        int ps = pl.getPixelStride(), rs = pl.getRowStride();
        int rowPad = rs - ps * w;
        Bitmap tmp = Bitmap.createBitmap(w + rowPad / ps, h, Bitmap.Config.ARGB_8888);
        tmp.copyPixelsFromBuffer(buf);
        if (rowPad == 0) return tmp;
        Bitmap out = Bitmap.createBitmap(tmp, 0, 0, w, h).copy(Bitmap.Config.ARGB_8888, true);
        tmp.recycle();
        return out;
    }

    private int[] signature(Bitmap b, int[] m) {
        int gx = 24, gy = 48;
        int[] s = new int[gx * gy];
        for (int j = 0; j < gy; j++) {
            int y = (int) ((j + 0.5f) * H / gy);
            boolean model = y > H * 0.12f && y < H * 0.40f; // ポケモンが動いてるところは見ない
            for (int i = 0; i < gx; i++) {
                int x = (int) ((i + 0.5f) * W / gx);
                if (model || (m != null && x >= m[0] && x <= m[2] && y >= m[1] && y <= m[3])) { s[j * gx + i] = -1; continue; }
                int p = b.getPixel(x, y);
                s[j * gx + i] = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
            }
        }
        return s;
    }

    /** 大きく変わったマスの数（評価のバーがのびてる途中とかを見のがさない） */
    private int bigCells(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (a[i] >= 0 && b[i] >= 0 && Math.abs(a[i] - b[i]) > 35) n++;
        return n;
    }

    private int sigDiff(int[] a, int[] b) {
        long sum = 0; int n = 0;
        for (int i = 0; i < a.length; i++) {
            if (a[i] < 0 || b[i] < 0) continue;
            sum += Math.abs(a[i] - b[i]); n++;
        }
        return n == 0 ? 0 : (int) (sum / n);
    }

    private void process(Bitmap bmp, int[] m) {
        lastProcessAt = System.currentTimeMillis();
        if (px == null || px.length != W * H) px = new int[W * H];
        bmp.getPixels(px, 0, W, 0, 0, W, H);
        final int[] bars = Bars.read(px, W, H, m);
        if (m != null) { // 自分のパネルは読まないように黒くぬる
            Canvas c = new Canvas(bmp);
            Paint p = new Paint(); p.setColor(Color.BLACK);
            c.drawRect(new Rect(m[0], m[1], m[2], m[3]), p);
        }
        busy = true;
        Executor ex = r -> bg.post(r);
        // 文字は画面の上半分だけ読む（はやい）。メニューをさがすときだけぜんぶ
        Bitmap ocr = auto && autoState == ST_MENU ? bmp : Bitmap.createBitmap(bmp, 0, 0, W, (int) (H * 0.56f));
        recognizer.process(InputImage.fromBitmap(ocr, 0))
                .addOnSuccessListener(ex, text -> { busy = false; handle(text, bars); })
                .addOnFailureListener(ex, e -> { busy = false; changed = true; });
    }

    private void handle(Text text, int[] bars) {
        List<Parser.Line> lines = new ArrayList<>();
        for (Text.TextBlock b : text.getTextBlocks()) {
            for (Text.Line l : b.getLines()) {
                Rect r = l.getBoundingBox();
                if (r == null) continue;
                lines.add(new Parser.Line(l.getText(), r.left, r.top, r.right, r.bottom));
            }
        }
        // 自動：メニューがひらいたら「評価」をおす
        if (auto && autoState == ST_MENU) {
            for (Parser.Line ln : lines) {
                if (ln.text.contains("評価") && ln.cy() > H * 0.3) {
                    AutoService a = AutoService.inst;
                    if (a != null) a.tap(ln.cx(), ln.cy());
                    autoState = ST_APPRAISE;
                    armTimeout(6000);
                    return;
                }
            }
            return; // メニューがまだ。時間切れまでまつ
        }
        Parser.Reading rd = Parser.parse(lines, W, H, calc);
        List<Integer> sp = determineSpecies(rd, bars != null);

        if (bars != null) {
            // 評価画面：バーで個体値がきまる
            lastBars = bars;
            if (!sp.isEmpty()) { species.clear(); species.addAll(sp); speciesIdx = 0; }
            else if (!lastMons.isEmpty() && species.isEmpty()) species.addAll(lastMons);
            if (rd.cp > 0) lastCp = rd.cp;
            if (rd.hp > 0) lastHp = rd.hp;
            lastFrags = rd.cp > 0 ? new ArrayList<>() : rd.cpFrags;
            if (species.isEmpty()) {
                ui(() -> ov.showMessage("個体値は " + bars[0] + "/" + bars[1] + "/" + bars[2] + "\nポケモンがわからない…"));
                return;
            }
            showExact(species.get(speciesIdx));
            onAppraisal();
            return;
        }
        if (rd.hp > 0 && (rd.cp > 0 || !rd.cpFrags.isEmpty())) {
            if (sp.isEmpty()) {
                ui(() -> ov.showMessage("ポケモンがわからない…\nパネルがかぶってたら動かしてね"));
                lastRead = null; afterDetail(null);
                return;
            }
            if (auto && autoState == ST_RETURN && !cands.isEmpty()) {
                // 評価から戻ってきた：さっきの個体値のまま☆・名前をやる
                lastRead = rd;
                afterDetail(rd);
                return;
            }
            species.clear(); species.addAll(sp); speciesIdx = 0;
            lastMons = new ArrayList<>(Collections.singletonList(sp.get(0)));
            lastCp = rd.cp; lastHp = rd.hp;
            lastFrags = rd.cp > 0 ? new ArrayList<>() : rd.cpFrags;
            lastBars = null; exact = false; cands.clear();
            showSpeciesOnly();
            lastRead = rd;
            afterDetail(rd);
            return;
        }
        String why = rd.cp > 0 && rd.hp < 0 ? "HPが読めない…\nパネルがHPにかぶってたら動かしてね" : "ポケモンの画面をひらいてね";
        ui(() -> ov.showMessage(why));
        lastRead = null;
        afterDetail(null);
    }

    /** どのポケモンか決める。名前がポケモンの名前ならそれ、ニックネームなら見た目で */
    private List<Integer> determineSpecies(Parser.Reading rd, boolean appraisal) {
        List<Integer> fe;
        boolean cpSure = rd.cp > 0;
        if (rd.hp > 0 && cpSure) fe = calc.feasible(rd.cp, rd.hp, 100);
        else if (rd.hp > 0) fe = calc.feasibleHp(rd.hp, 100);
        else { fe = new ArrayList<>(); for (int i = 0; i < calc.mons.length; i++) fe.add(i); }
        if (!cpSure && rd.hp > 0 && !rd.cpFrags.isEmpty()) {
            List<Integer> f2 = new ArrayList<>();
            for (int mi : fe) {
                int n = 0;
                for (int v : calc.cpsFor(mi, rd.hp, 100)) if (Parser.fits(v, rd.cpFrags) && ++n > 0) break;
                if (n > 0) f2.add(mi);
            }
            fe = f2;
        }
        List<Integer> order = new ArrayList<>();
        int ct = Vision.cardTop(px, W, H);
        if (ct > 0) {
            int y0 = cpSure && rd.cpBottom > 0 ? rd.cpBottom + H / 200 : (int) (H * 0.045);
            int y1 = ct - 16 * W / 1080;
            float[] f = y1 - y0 > H * 0.08 ? Vision.feature(px, W, H, y0, y1) : null;
            if (f != null) for (Vision.Guess g : vision.rank(f, fe)) order.add(g.mon);
        }
        // 名前がポケモンの名前そのものなら、それを信じる（すがたちがいは見た目でえらぶ）
        List<Integer> named = new ArrayList<>();
        for (int mi : rd.mons) if (fe.contains(mi)) named.add(mi);
        if (!named.isEmpty() && (rd.nameExact || order.isEmpty())) {
            List<Integer> out = new ArrayList<>();
            for (int mi : order) if (named.contains(mi)) out.add(mi);
            for (int mi : named) if (!out.contains(mi)) out.add(mi);
            for (int mi : order) if (!out.contains(mi) && out.size() < 5) out.add(mi);
            return out;
        }
        if (!named.isEmpty()) { // 1文字くらいちがう名前：見た目の上位5つにあればそれ
            for (int k = 0; k < Math.min(5, order.size()); k++)
                if (named.contains(order.get(k))) { order.add(0, order.remove(k)); break; }
        }
        return new ArrayList<>(order.subList(0, Math.min(5, order.size())));
    }

    /** 評価で個体値がわかったときの表示 */
    private void showExact(int mi) {
        int[] b = lastBars;
        lastMons = new ArrayList<>(Collections.singletonList(mi));
        Calc.Mon m = calc.mons[mi];
        int lv = -1;
        if (lastCp > 0) lv = calc.levelFor(mi, b[0], b[1], b[2], lastCp, lastHp);
        else if (lastHp > 0) {
            for (int i = 0; i <= 100 && lv < 0; i++)
                if (calc.hp(m, b[2], i) == lastHp && (lastFrags.isEmpty() || Parser.fits(calc.cp(m, b[0], b[1], b[2], i), lastFrags))) lv = i;
        }
        cands.clear();
        cands.add(new Calc.Cand(mi, b[0], b[1], b[2], lv));
        candIdx = 0; exact = true;
        showCand();
    }

    /** 評価をひらく前：ポケモンの名前だけ出す（当てずっぽうの個体値は出さない） */
    private void showSpeciesOnly() {
        if (species.isEmpty()) return;
        Calc.Mon m = calc.mons[species.get(speciesIdx)];
        String title = m.full() + "  CP" + (lastCp > 0 ? lastCp : "?") + "  HP" + lastHp;
        String sub = species.size() > 1 ? "ちがう?→名前タップ" : "";
        ui(() -> ov.showData(title, sub, new OverlayView.Cell[0], 0, 1));
    }




    // ================= 「IV」ロゴのメニュー =================
    private MenuView menu;

    private void showMenu() {
        if (menu != null) { hideMenu(); return; }
        menu = new MenuView(this);
        boolean battleMode = prefs().getInt("panelMode", 0) == 1;
        menu.current = auto ? (prefs().getInt("autoMode", 0) == 1 ? 1 : 0) : -1;
        WindowManager.LayoutParams mlp = new WindowManager.LayoutParams(menu.wantWidth(), menu.wantHeight(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        mlp.gravity = Gravity.TOP | Gravity.LEFT;
        mlp.x = W - mlp.width - (int) (8 * getResources().getDisplayMetrics().density);
        mlp.y = Math.max(0, lp.y - mlp.height - (int) (6 * getResources().getDisplayMetrics().density));
        menu.setListener(i -> { hideMenu(); pick(i == 1 ? 2 : i == 2 ? 3 : i); });
        wm.addView(menu, mlp);
    }

    private void hideMenu() {
        try { if (menu != null) wm.removeView(menu); } catch (Exception ignored) { }
        menu = null;
    }

    /** パネルを大きく出す／ロゴにもどす */
    private void setPanel(boolean open) {
        ov.setVisibility(View.VISIBLE);
        ov.setCollapsed(!open);
        lp.width = ov.wantWidth(W); lp.height = ov.wantHeight();
        placePanel();
        try { wm.updateViewLayout(ov, lp); } catch (Exception ignored) { }
        updateMask();
    }

    private void startAuto() {
        if (AutoService.inst == null) {
            Toast.makeText(this, "自動でやるには、アプリで「自動操作の許可」をオンにしてね", Toast.LENGTH_LONG).show();
            return;
        }
        if (auto) return;
        if (runner != null) { main.postDelayed(this::startAuto, 400); return; } // 前のがまだ止まりきってない
        auto = true;
        ov.setAuto(true);
        startRunner();
    }

    private void stopAutoNow() {
        auto = false;
        ov.setAuto(false);
    }

    private void pick(int i) {
        switch (i) {
            case 0: // 個体値チェック
            case 2: // 手持ち登録
                int mode = i == 0 ? 0 : 1;
                boolean restart = auto && prefs().getInt("autoMode", 0) != mode;
                prefs().edit().putInt("autoMode", mode).putInt("panelMode", 0).apply();
                applyMode();
                setPanel(true);
                if (restart) {
                    stopAutoNow();
                    main.postDelayed(this::startAuto, 900); // 前の自動が止まってから
                } else startAuto();
                ov.flash(i == 0 ? "個体値チェックをはじめるよ" : "手持ち登録をはじめるよ");
                break;
            case 1: // バトル
                stopAutoNow();
                prefs().edit().putInt("panelMode", 1).apply();
                applyMode();
                break;
            case 3: // とじる
                stopAutoNow();
                if (prefs().getInt("panelMode", 0) == 1) { prefs().edit().putInt("panelMode", 0).apply(); applyMode(); }
                setPanel(false);
                break;
            default:
                break;
        }
    }

    // ================= 博士に送るか =================
    /** ふつうの野生でとれる、めずらしくないポケモン以外 */
    private static final java.util.Set<String> RARE = new java.util.HashSet<>(java.util.Arrays.asList(
            "パッチール", "アンノーン", "ドーブル", "メタモン", "カクレオン", "ラブカス", "ジーランス", "ポワルン", "ミツハニー", "コフキムシ", "コフーライ", "ビビヨン",
            "フラベベ", "フラエッテ", "フラージェス", "トリミアン", "ヤミラミ", "ノコッチ", "ミニリュウ", "ハクリュー", "カイリュー", "ヨーギラス", "サナギラス", "バンギラス",
            "タツベイ", "コモルー", "ボーマンダ", "ダンバル", "メタング", "メタグロス", "フカマル", "ガバイト", "ガブリアス", "モノズ", "ジヘッド", "サザンドラ",
            "ヌメラ", "ヌメイル", "ヌメルゴン", "ジャラコ", "ジャランゴ", "ジャラランガ", "ドラメシヤ", "ドロンチ", "ドラパルト", "セビエ", "セゴール", "セグレイブ",
            "ピチュー", "ピィ", "ププリン", "トゲピー", "ムチュール", "エレキッド", "ブビィ", "ソーナノ", "ルリリ", "マネネ", "ウソハチ", "ゴンベ", "リオル", "タマンタ",
            "チリーン", "リーシャン", "イーブイ", "ラプラス", "カビゴン", "ポリゴン", "ストライク", "カイロス", "ケンタロス", "ガルーラ", "バリヤード", "カモネギ",
            "ラッキー", "ハピナス", "プテラ", "オムナイト", "カブト", "リリーラ", "アノプス", "ズガイドス", "タテトプス", "プロトーガ", "アーケン", "チゴラス", "アマルス",
            "ヒンバス", "ミロカロス", "ヨマワル", "ラルトス", "タマザラシ", "ヤミラミ", "クチート", "アブソル", "ザングース", "ハブネーク", "ルナトーン", "ソルロック",
            "ゴンベ", "ジーランス", "カクレオン", "ドーブル", "メテノ", "ミミッキュ", "ヨワシ", "タイレーツ", "ジュラルドン", "ガラガラ", "オドリドリ", "ジガルデ",
            "ガラル", "ノコッチ", "ルカリオ", "コイキング", "ギャラドス", "ヒトモシ", "キバゴ", "ジーランス", "シビシラス", "ゴビット", "ポワルン", "チャーレム"));

    /** のこす理由。null なら博士に送ってOKな候補 */
    private final java.util.Set<String> WILD = new java.util.HashSet<>();

    private String keepReason(Frame f, Parser.Reading rd, int mi) {
        Calc.Mon m = calc.mons[mi];
        int fl = db.monFlags[mi];
        // めずらしい一家（進化前・進化後ふくめて）は送らない。ふつうに出るポケモンはOK
        for (int k : calc.wholeFamily(mi)) if (RARE.contains(calc.mons[k].name)) return "めずらしい一家（" + calc.mons[k].name + "）";
        if ((fl & 1) != 0) return "伝説";
        if ((fl & 2) != 0) return "幻";
        if ((fl & 4) != 0) return "ウルトラビースト";
        if ((fl & 8) != 0) return "地域限定";
        if ((fl & 16) != 0) return "交換できない";
        if (RARE.contains(m.name)) return "めずらしい";
        for (int k : calc.family(mi)) if (RARE.contains(calc.mons[k].name)) return "めずらしい進化先";
        if (!m.form.isEmpty() && !m.form.equals("アローラ") && !m.form.equals("ガラル") && !m.form.equals("ヒスイ") && !m.form.equals("パルデア")) return "すがたちがい";
        if (rd.lucky) return "キラ";
        if (rd.nameText == null || !isPlainName(rd.nameText, m.name)) return "ニックネームつき";
        if (starFilled(f.px, (int) (STAR_X * W), (int) (STAR_Y * H))) return "お気に入り";
        int ct = Vision.cardTop(f.px, W, H);
        if (ct <= 0) return "見た目が確かめられない";
        int y0 = rd.cp > 0 && rd.cpBottom > 0 ? rd.cpBottom + H / 200 : (int) (H * 0.045);
        float[] feat = Vision.feature(f.px, W, H, y0, ct - 16 * W / 1080);
        if (feat == null) return "見た目が確かめられない";
        double[] v = vision.variantScores(feat, mi);
        if (v[1] < 99 && v[1] <= v[0] + 0.08) return "色ちがいかも";
        if (v[2] < v[0] - 0.02) return "コスチュームかも";
        return null;
    }



    // ================= 「捨てる」タグ =================
    /** 評価をとじて → ≡ → タグ → 「捨てる」 → もどる。タグがないときは名前のうしろに「捨」をつける */
    private String markTrash(AutoService a, Parser.Reading rd, Calc.Mon mon) throws Exception {
        main.post(() -> setPanel(false));
        Thread.sleep(400);
        try { return markInner(a, rd, mon); }
        finally { main.post(() -> setPanel(true)); Thread.sleep(400); }
    }

    private String markInner(AutoService a, Parser.Reading rd, Calc.Mon mon) throws Exception {
        tapThrough(LEADER_X * W, LEADER_Y * H); // 評価をとじる
        Frame d = waitSettled(300, 2000);
        if (d == null) return "画面がない";
        Parser.Reading now = ocrTop(d);
        if (now.hp != rd.hp || (rd.cp > 0 && now.cp > 0 && now.cp != rd.cp)) return "ちがうポケモンになってた";
        // ≡ → タグ
        tapThrough(MENU_X * W, MENU_Y * H);
        Frame mf = waitSettled(350, 1800);
        Object[] item = null;
        if (mf != null) for (Object[] l : ocrLines(mf, 0.30f, 0.98f)) if (((String) l[0]).trim().equals("タグ")) item = l;
        if (item != null) {
            tapThrough((Float) item[1], (Float) item[2]);
            Frame tf = waitSettled(400, 2000);
            if (tf != null) {
                List<Object[]> tl = ocrLines(tf, 0.05f, 0.98f);
                Object[] tag = findLine(tl, "捨てる");
                if (tag == null) tag = findLine(tl, "博士に送る");
                if (tag != null) {
                    tapThrough((Float) tag[1], (Float) tag[2]);
                    Thread.sleep(400);
                    Frame tf2 = waitSettled(200, 1200);
                    Object[] done = null;
                    if (tf2 != null) {
                        List<Object[]> t2 = ocrLines(tf2, 0.05f, 0.98f);
                        for (String s : new String[]{"完了", "保存", "決定", "OK", "ＯＫ", "適用"}) { done = findLine(t2, s); if (done != null) break; }
                    }
                    if (done != null) tapThrough((Float) done[1], (Float) done[2]);
                    else a.back();
                    Thread.sleep(500);
                    return "OK(タグ)";
                }
            }
            a.back(); // タグの画面をとじる
            Thread.sleep(600);
        } else {
            tapThrough(MENU_X * W, MENU_Y * H); // メニューをとじる
            Thread.sleep(400);
        }
        // タグがつけられなかった → 名前のうしろに「捨」をつける（ポケGOで「捨」で検索できる）
        Frame d2 = waitSettled(300, 1500);
        Parser.Reading r2 = d2 != null ? ocrTop(d2) : null;
        if (r2 == null || r2.nameRect == null || !isPlainName(r2.nameText, mon.name)) return "タグも名前もつけられなかった";
        String newName = makeName(mon.name, "捨");
        int[] nr = r2.nameRect;
        tapThrough((nr[0] + nr[2]) / 2f, (nr[1] + nr[3]) / 2f);
        Thread.sleep(700);
        String res = a.typeAndOk(newName);
        Thread.sleep(300);
        if (okDialogShown()) { tapThrough(OK_X * W, OK_Y * H); Thread.sleep(500); }
        return "OK(名前→" + newName + "／" + res + ")";
    }

    // ================= 博士に送る（本当に） =================
    private int keptCp = -1;
    private String keptName = null;
    private static final float MENU_X = 0.861f, MENU_Y = 0.940f;

    /** 文字を読んで {文字, 中心x, 中心y} のリスト。y0〜y1 の範囲だけ */
    private List<Object[]> ocrLines(Frame f, float y0r, float y1r) throws Exception {
        int y0 = (int) (H * y0r), hh = (int) (H * y1r) - y0;
        Bitmap part = Bitmap.createBitmap(f.bmp, 0, y0, W, hh);
        int[] m = mask;
        if (m != null) {
            part = part.copy(Bitmap.Config.ARGB_8888, true);
            Canvas c = new Canvas(part); Paint p = new Paint(); p.setColor(Color.BLACK);
            c.drawRect(new Rect(m[0], m[1] - y0, m[2], m[3] - y0), p);
        }
        Bitmap small = Bitmap.createScaledBitmap(part, (int) (W * OCR_SCALE), (int) (hh * OCR_SCALE), true);
        Text text = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)));
        List<Object[]> out = new ArrayList<>();
        float k = 1 / OCR_SCALE;
        for (Text.TextBlock b : text.getTextBlocks())
            for (Text.Line l : b.getLines()) {
                Rect r = l.getBoundingBox();
                if (r != null) out.add(new Object[]{l.getText(), r.centerX() * k, r.centerY() * k + y0});
            }
        return out;
    }

    private Object[] findLine(List<Object[]> lines, String s) {
        for (Object[] l : lines) if (((String) l[0]).replace(" ", "").contains(s)) return l;
        return null;
    }

    /** 評価をとじて → ≡ → 博士に送る → はい → ボックスで次のポケモンをひらく。"OK…" ならできた */
    private String transfer(AutoService a, Parser.Reading rd, Calc.Mon mon) throws Exception {
        // パネルが確認の画面やボックスにかぶらないように、いったん小さくする
        main.post(() -> setPanel(false));
        Thread.sleep(400);
        try { return transferInner(a, rd, mon); }
        finally { main.post(() -> setPanel(true)); Thread.sleep(400); }
    }

    private String transferInner(AutoService a, Parser.Reading rd, Calc.Mon mon) throws Exception {
        tapThrough(LEADER_X * W, LEADER_Y * H); // 評価をとじる
        Frame d = waitSettled(300, 2000);
        if (d == null) return "画面がない";
        Parser.Reading now = ocrTop(d);
        if (now.hp != rd.hp || (rd.cp > 0 && now.cp > 0 && now.cp != rd.cp)) return "ちがうポケモンになってた";
        // ≡ メニュー
        tapThrough(MENU_X * W, MENU_Y * H);
        Frame mf = waitSettled(350, 1800);
        Object[] item = mf != null ? findLine(ocrLines(mf, 0.30f, 0.98f), "博士に送") : null;
        if (item == null) { tapThrough(MENU_X * W, MENU_Y * H); return "メニューに「博士に送る」がない"; }
        tapThrough((Float) item[1], (Float) item[2]);
        // 確認：名前が合ってるか見てから「はい」
        Frame df = waitSettled(350, 1800);
        if (df == null) return "確認の画面が出ない";
        List<Object[]> dl = ocrLines(df, 0.25f, 0.80f);
        Object[] q = findLine(dl, "博士に送");
        Object[] yes = findLine(dl, "はい");
        Object[] no = findLine(dl, "いいえ");
        String qs = q != null ? Kana.norm((String) q[0]) : "";
        if (q == null || yes == null || !qs.contains(Kana.norm(mon.name))) {
            if (no != null) tapThrough((Float) no[1], (Float) no[2]);
            return "確認の画面の名前が合わない（やめた）";
        }
        tapThrough((Float) yes[1], (Float) yes[2]);
        Thread.sleep(700);
        // もう1回確認が出たら（だいじなポケモンかも）やめる
        Frame df2 = waitSettled(300, 1500);
        if (df2 != null) {
            List<Object[]> d2 = ocrLines(df2, 0.25f, 0.80f);
            if (findLine(d2, "博士に送") != null) {
                Object[] no2 = findLine(d2, "いいえ");
                if (no2 != null) tapThrough((Float) no2[1], (Float) no2[2]);
                return "STOP もう1回確認が出たから止めたよ（だいじなポケモンかも）";
            }
        }
        // ボックスにもどってるから、最後に残したポケモンの次をひらく
        return openNextInBox(a) ? "OK" : "STOP ボックスでどこまで見たかわからなくなったから止めたよ";
    }

    private boolean openNextInBox(AutoService a) throws Exception {
        float rowH = H * 0.1667f;
        for (int tries = 0; tries < 8 && auto; tries++) {
            Frame g = waitSettled(250, 2000);
            if (g == null) return false;
            List<Object[]> ls = ocrLines(g, 0.15f, 0.97f);
            // CPのラベル（cp512 みたいなの）をあつめる
            List<float[]> cells = new ArrayList<>(); // {cp, x, y}
            for (Object[] l : ls) {
                String s = Parser.up((String) l[0]);
                int k = s.indexOf("CP");
                if (k < 0) continue;
                int v = Parser.digits(s.substring(k + 2));
                if (v >= 10) cells.add(new float[]{v, (Float) l[1], (Float) l[2]});
            }
            if (cells.size() < 3) return false;
            cells.sort((p, q) -> Math.abs(p[2] - q[2]) > rowH * 0.4f ? Float.compare(p[2], q[2]) : Float.compare(p[1], q[1]));
            int idx = -1;
            if (keptCp < 0) idx = -1;
            else for (int i = 0; i < cells.size(); i++) {
                if ((int) cells.get(i)[0] != keptCp) continue;
                // 名前もたしかめる（同じCPがいたとき用）
                if (keptName != null) {
                    String kn = Parser.nameNorm(keptName);
                    boolean nameOk = false;
                    for (Object[] l : ls) {
                        float dx = Math.abs((Float) l[1] - cells.get(i)[1]), dy = (Float) l[2] - cells.get(i)[2];
                        if (dx < W * 0.15f && dy > rowH * 0.3f && dy < rowH * 0.8f) {
                            String nn = Parser.nameNorm((String) l[0]);
                            if (!nn.isEmpty() && (kn.startsWith(nn) || nn.startsWith(kn.substring(0, Math.min(3, kn.length()))))) nameOk = true;
                        }
                    }
                    if (!nameOk) continue;
                }
                idx = i; break;
            }
            float[] target;
            if (keptCp < 0) target = cells.get(0);
            else if (idx >= 0 && idx + 1 < cells.size()) target = cells.get(idx + 1);
            else {
                // 見えてないから少し下にスクロール（ゆっくり動かして止める）
                a.swipe(W * 0.5f, H * 0.80f, W * 0.5f, H * 0.80f - rowH * 2, 900);
                Thread.sleep(700);
                continue;
            }
            tapThrough(target[1], target[2] + H * 0.055f); // ポケモンの絵のところ
            Frame det = waitSettled(500, 2500);
            if (det == null) return false;
            Parser.Reading r = ocrTop(det);
            return r.hp > 0;
        }
        return false;
    }

    // ================= 手持ち =================
    private void saveExact() {
        if (cands.isEmpty() || lastCp <= 0 || lastHp <= 0) return;
        Calc.Cand c = cands.get(0);
        Box.Entry e = new Box.Entry();
        e.mon = c.mon; e.cp = lastCp; e.hp = lastHp; e.a = c.a; e.d = c.d; e.h = c.h; e.lvIdx = c.lvIdx; e.exact = c.lvIdx >= 0;
        e.time = System.currentTimeMillis();
        box.upsert(e); box.save();
    }

    /** 画面の下のほうから技を読む */
    private int[] ocrMoves(Frame f) throws Exception {
        int y0 = (int) (H * 0.76f), hh = H - y0;
        Bitmap part = Bitmap.createBitmap(f.bmp, 0, y0, W, hh);
        Bitmap small = Bitmap.createScaledBitmap(part, (int) (W * OCR_SCALE), (int) (hh * OCR_SCALE), true);
        Text text = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)));
        List<Integer> out = new ArrayList<>();
        for (Text.TextBlock b : text.getTextBlocks())
            for (Text.Line l : b.getLines()) {
                String s = l.getText().replaceAll("[0-9A-Za-z\\s/.,:+*-]", "");
                if (s.length() < 2) continue;
                int m = db.find(s);
                if (m >= 0 && !out.contains(m)) out.add(m);
            }
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** 自動で手持ちを登録していく（評価はひらかない。速い） */
    private void runBoxLoop() throws Exception {
        AutoService a;
        int fails = 0, noChange = 0, count = 0, low = 0;
        int limit = prefs().getInt("boxLimit", 0);       // 何匹まで（0=ぜんぶ）
        int minCp = prefs().getInt("boxMinCp", 0);       // このCPより下がつづいたら止める
        boolean readMoves = prefs().getInt("boxMoves", 0) == 1;
        log("手持ち登録スタート（" + (limit > 0 ? limit + "匹まで" : "ぜんぶ") + (minCp > 0 ? "・CP" + minCp + "より下で止める" : "") + (readMoves ? "・技も読む" : "") + "）");
        while (auto) {
            a = AutoService.inst;
            if (a == null) { log("自動操作の許可がない"); return; }
            Frame f = waitSettled(0, 1500);
            if (f == null) continue;
            if (Bars.read(f.px, W, H, mask) != null) { // 評価画面がひらいてたらとじる
                tapThrough(LEADER_X * W, LEADER_Y * H);
                Thread.sleep(500);
                continue;
            }
            Parser.Reading rd = ocrTop(f);
            px = f.px;
            List<Integer> sp = rd.hp > 0 && rd.cp > 0 ? determineSpecies(rd, false) : new ArrayList<>();
            if (sp.isEmpty()) {
                log("登録できなかった（CP" + rd.cp + " HP" + rd.hp + "）");
                if (++fails >= 6) { box.save(); stopAuto("読めないのがつづいたから止めたよ（" + count + "匹登録）"); return; }
            } else {
                fails = 0;
                if (minCp > 0 && rd.cp < minCp) {
                    if (++low >= 3) { box.save(); stopAuto("CP" + minCp + "より下になったから止めたよ（" + count + "匹登録）"); return; }
                } else low = 0;
                int mi = sp.get(0);
                Box.Entry e = new Box.Entry();
                e.mon = mi; e.cp = rd.cp; e.hp = rd.hp; e.time = System.currentTimeMillis();
                e.nick = rd.nameText != null ? rd.nameText : "";
                List<Calc.Cand> cs = calc.search(mi, rd.cp, rd.hp, 100);
                if (cs.size() == 1) { Calc.Cand c = cs.get(0); e.a = c.a; e.d = c.d; e.h = c.h; e.lvIdx = c.lvIdx; e.exact = true; }
                if (readMoves) {
                    List<Integer> ch = new ArrayList<>();
                    for (int m : ocrMoves(f)) {
                        if (db.fast[m]) { if (e.fast < 0) e.fast = m; }
                        else if (!ch.contains(m)) ch.add(m);
                    }
                    e.charged = new int[ch.size()];
                    for (int i = 0; i < e.charged.length; i++) e.charged[i] = ch.get(i);
                }
                box.upsert(e);
                count++;
                if (count % 10 == 0) box.save();
                final String msg = "登録 " + count + (limit > 0 ? "/" + limit : "") + "：" + calc.mons[mi].full() + " CP" + rd.cp;
                ui(() -> ov.flash(msg));
                log(msg + (e.fast >= 0 ? " " + db.ja[e.fast] : ""));
                if (limit > 0 && count >= limit) { box.save(); stopAuto(count + "匹登録したよ"); return; }
            }
            boolean moved = swipeAndWait(a, SWIPE_Y);
            if (!moved) moved = swipeAndWait(a, 0.22f);
            if (!moved) {
                if (++noChange >= 2) { box.save(); stopAuto("最後まで見たかも（" + count + "匹登録した）"); return; }
            } else noChange = 0;
        }
        box.save();
    }

    // ================= トレーナーバトルのパネル =================
    private BattleView bv;
    private WindowManager.LayoutParams blp;
    private volatile Thread battleThread = null;

    /** 設定にあわせて、個体値パネルかバトルパネルを出す */
    private void applyMode() {
        boolean battleMode = prefs().getInt("panelMode", 0) == 1;
        if (battleMode && bv == null) {
            if (auto) { auto = false; ov.setAuto(false); }
            ov.setVisibility(View.GONE);
            showBattle();
        } else if (!battleMode && bv != null) {
            hideBattle();
            ov.setVisibility(View.VISIBLE);
        }
    }

    private void showBattle() {
        bv = new BattleView(this);
        blp = new WindowManager.LayoutParams(bv.wantWidth(W), bv.wantHeight(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        blp.gravity = Gravity.TOP | Gravity.LEFT;
        blp.x = prefs().getInt("bvx", (W - blp.width) / 2);
        blp.y = prefs().getInt("bvy", (int) (H * 0.14f));
        battle.league = prefs().getInt("battleLeague", 0);
        bv.league = Calc.LEAGUE[battle.league == 2 ? 3 : battle.league];
        bv.setListener(new BattleView.Listener() {
            @Override public void onMove(int dx, int dy, boolean end) {
                blp.x = Math.max(0, Math.min(W - blp.width, blp.x + dx));
                blp.y = Math.max(0, Math.min(H - blp.height, blp.y + dy));
                wm.updateViewLayout(bv, blp);
                if (end) prefs().edit().putInt("bvx", blp.x).putInt("bvy", blp.y).apply();
                updateBattleMask();
            }
            @Override public void onNextFast() { synchronized (battle) { battle.nextFast(); } }
            @Override public void onOppUsed(int i) { synchronized (battle) { if (i < battle.oppCharged.length) battle.oppUsed(battle.oppCharged[i]); } }
            @Override public void onReset() { synchronized (battle) { battle.newMatch(); } }
            @Override public void onClose() {
                prefs().edit().putInt("panelMode", 0).apply();
                applyMode();
                setPanel(false);
            }
            @Override public void onLeague() {
                synchronized (battle) {
                    battle.league = (battle.league + 1) % 3;
                    prefs().edit().putInt("battleLeague", battle.league).apply();
                    bv.league = Calc.LEAGUE[battle.league == 2 ? 3 : battle.league];
                    if (battle.opp >= 0) battle.setOpponent(battle.opp);
                }
            }
        });
        wm.addView(bv, blp);
        updateBattleMask();
        Thread th = new Thread(() -> { try { runBattle(); } catch (Exception e) { log("バトル: " + e); } }, "battle");
        battleThread = th;
        th.start();
    }

    private void hideBattle() {
        battleThread = null;
        try { if (bv != null) wm.removeView(bv); } catch (Exception ignored) { }
        bv = null;
        updateMask();
    }

    private void updateBattleMask() {
        bv.post(() -> {
            if (bv == null) return;
            int[] loc = new int[2];
            bv.getLocationOnScreen(loc);
            mask = new int[]{loc[0] - 6, loc[1] - 6, loc[0] + bv.getWidth() + 6, loc[1] + bv.getHeight() + 6};
        });
    }

    /** 名前（読んだ文字）からポケモンをさがす：そのまま、1文字ちがい、うしろに何かついてる */
    private int monByText(String text) {
        String raw = Parser.nameNorm(text);
        java.util.regex.Matcher tg = java.util.regex.Pattern.compile("[A-Za-z0-9].*$").matcher(raw);
        if (tg.find() && tg.start() >= 2) raw = raw.substring(0, tg.start());
        if (raw.length() < 2) return -1;
        List<Integer> hit = calc.byName.get(raw);
        if (hit != null) return hit.get(0);
        String pre = null;
        for (String n : calc.byName.keySet())
            if (n.length() >= 3 && raw.startsWith(n) && (pre == null || n.length() > pre.length())) pre = n;
        if (pre != null) return calc.byName.get(pre).get(0);
        for (String n : calc.byName.keySet())
            if (n.length() >= 4 && Math.abs(n.length() - raw.length()) <= 1 && Parser.dist(n, raw) <= 1) return calc.byName.get(n).get(0);
        return -1;
    }

    private Box.Entry myBoxEntry(int mon, int league) {
        int cap = league == 0 ? 1500 : league == 1 ? 2500 : 999999;
        Box.Entry best = null;
        for (Box.Entry e : box.list) if (e.mon == mon && e.cp <= cap && (best == null || e.cp > best.cp)) best = e;
        return best;
    }

    private int[] bandSig(Frame f) {
        int gx = 16, gy = 6;
        int[] s = new int[gx * gy];
        for (int j = 0; j < gy; j++) {
            int y = (int) (H * (0.02f + 0.12f * (j + 0.5f) / gy));
            for (int i = 0; i < gx; i++) {
                int p = f.px[y * W + (int) (W * (0.5f + 0.5f * (i + 0.5f) / gx))];
                s[j * gx + i] = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
            }
        }
        return s;
    }

    private void runBattle() throws Exception {
        Thread me = Thread.currentThread();
        long last = System.currentTimeMillis(), lastOcr = 0, lastSeenOpp = 0, lastCharged = 0;
        int[] ref = null;
        boolean visible = false;
        synchronized (battle) { battle.newMatch(); }
        log("バトルパネル スタート");
        while (battleThread == me && !stopped) {
            Frame f = grabFrame();
            long now = System.currentTimeMillis(), dt = now - last;
            last = now;
            if (f != null) {
                if (ref != null) visible = sigDiff(bandSig(f), ref) < 22;
                if (now - lastOcr > 700) {
                    lastOcr = now;
                    // 画面ぜんぶを小さくして読む（名前・技の名前・シールドの文字）
                    Bitmap all = f.bmp;
                    int[] m = mask;
                    if (m != null) {
                        all = all.copy(Bitmap.Config.ARGB_8888, true);
                        Canvas c = new Canvas(all); Paint p = new Paint(); p.setColor(Color.BLACK);
                        c.drawRect(new Rect(m[0], m[1], m[2], m[3]), p);
                    }
                    float sc = 0.6f;
                    Bitmap small = Bitmap.createScaledBitmap(all, (int) (W * sc), (int) (H * sc), true);
                    Text text = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)));
                    int opp = -1, mine = -1;
                    boolean shield = false, over = false;
                    List<Integer> movesSeen = new ArrayList<>();
                    for (Text.TextBlock b : text.getTextBlocks())
                        for (Text.Line l : b.getLines()) {
                            Rect r = l.getBoundingBox();
                            if (r == null) continue;
                            String s = l.getText();
                            float cy = r.centerY() / sc, cx = r.centerX() / sc;
                            if (s.contains("シールド")) shield = true;
                            if (s.contains("勝ち") || s.contains("負け") || s.contains("引き分け") || s.contains("バトル終了")) over = true;
                            if (cy < H * 0.25f) {
                                int mon = monByText(s);
                                if (mon >= 0) { if (cx > W / 2f) { if (opp < 0) opp = mon; } else if (mine < 0) mine = mon; continue; }
                            }
                            String ms = s.replaceAll("[0-9A-Za-z\\s!！/.,:+*-]", "");
                            if (ms.length() >= 2) { int mv = db.find(ms); if (mv >= 0 && !db.fast[mv]) movesSeen.add(mv); }
                        }
                    synchronized (battle) {
                        if (over && battle.opp >= 0) { battle.newMatch(); ref = null; log("試合おわり → リセット"); }
                        if (opp >= 0) {
                            if (opp != battle.opp) { battle.switchOpponent(opp); log("相手: " + calc.mons[opp].full()); }
                            ref = bandSig(f); visible = true; lastSeenOpp = now;
                        } else visible = false;
                        if (mine >= 0 && mine != battle.me) { battle.me = mine; battle.myEntry = myBoxEntry(mine, battle.league); }
                        // ゲージ技が画面に出た → だれがうったか決めて、相手ならゲージをへらす
                        if (battle.opp >= 0 && !movesSeen.isEmpty() && now - lastCharged > 3500) {
                            for (int mv : movesSeen) {
                                boolean oppCan = contains(db.monCharged[battle.opp], mv);
                                boolean myCan = battle.me >= 0 && contains(myCharged(), mv);
                                if (oppCan && (shield || !myCan)) {
                                    battle.learnCharged(mv);
                                    battle.oppUsed(mv);
                                    lastCharged = now;
                                    log("相手が " + db.ja[mv] + " をうった → ゲージ" + battle.energy());
                                    final String msg = "相手が" + db.ja[mv] + "！";
                                    main.post(() -> { if (bv != null) { bv.note = msg; } });
                                    break;
                                } else if (myCan && !shield) {
                                    battle.myUsed(mv);
                                    lastCharged = now;
                                    log("自分が " + db.ja[mv] + " をうった");
                                    break;
                                }
                            }
                        }
                        if (battle.opp >= 0 && now - lastSeenOpp > 25000) { battle.newMatch(); ref = null; }
                    }
                }
                synchronized (battle) { if (visible && battle.opp >= 0) battle.activeMs += dt; }
            }
            renderBattle(!visible);
            Thread.sleep(120);
        }
    }

    private static boolean contains(int[] a, int v) { for (int x : a) if (x == v) return true; return false; }

    /** 自分のポケモンのゲージ技（手持ちで読めてたらそれ、なければおぼえられる技） */
    private int[] myCharged() {
        if (battle.myEntry != null && battle.myEntry.charged.length > 0) return battle.myEntry.charged;
        return battle.me >= 0 ? db.monCharged[battle.me] : new int[0];
    }

    private void renderBattle(boolean paused) {
        String title, fastLine, stage = "";
        BattleView.Row[] rows;
        int energy;
        synchronized (battle) {
            if (battle.opp < 0) {
                title = "相手をさがしてる…"; fastLine = "バトルがはじまると相手の名前を読むよ"; rows = new BattleView.Row[0]; energy = 0;
            } else {
                title = "相手: " + calc.mons[battle.opp].full() + (battle.me >= 0 ? "  vs " + calc.mons[battle.me].name : "");
                int f = battle.oppFast;
                fastLine = f >= 0 ? "技1: " + db.ja[f] + "（" + db.turns[f] + "ターン・+" + db.pvpEnergy[f] + "）  " + battle.fastCount() + "発" : "技1: ?";
                rows = new BattleView.Row[battle.oppCharged.length];
                for (int i = 0; i < rows.length; i++) {
                    int c = battle.oppCharged[i];
                    BattleView.Row r = new BattleView.Row();
                    r.name = (i + 1) + " " + db.ja[c] + "(" + db.pvpEnergy[c] + ")";
                    int n = battle.fastsUntil(c);
                    r.ready = n == 0;
                    r.until = n == 0 ? "うてる！" : "あと" + n + "発 " + String.format(Locale.ROOT, "%.1f秒", battle.secondsUntil(c));
                    double hr = battle.hitRatio(c);
                    r.hit = hr >= 0 ? "受けると" + Battle.hitLabel(hr) : "";
                    r.hitLevel = hr >= 1 ? 3 : hr >= 0.5 ? 2 : 1;
                    rows[i] = r;
                }
                energy = battle.energy();
                StringBuilder sb = new StringBuilder();
                if (battle.oppAtkStage != 0) sb.append("相手攻撃").append(sgn(battle.oppAtkStage)).append("  ");
                if (battle.oppDefStage != 0) sb.append("相手防御").append(sgn(battle.oppDefStage)).append("  ");
                if (battle.myAtkStage != 0) sb.append("自分攻撃").append(sgn(battle.myAtkStage)).append("  ");
                if (battle.myDefStage != 0) sb.append("自分防御").append(sgn(battle.myDefStage));
                if (battle.seen.size() > 1) sb.append("  相手" + battle.seen.size() + "ひき目");
                stage = sb.toString().trim();
            }
        }
        final String t0 = title, f0 = fastLine, s0 = stage;
        final BattleView.Row[] r0 = rows;
        final int e0 = energy;
        main.post(() -> {
            if (bv == null) return;
            bv.title = t0; bv.fastLine = f0; bv.rows = r0; bv.energy = e0; bv.stageLine = s0; bv.paused = paused;
            bv.invalidate();
        });
    }

    private static String sgn(double v) { return (v > 0 ? "+" : "") + (int) v; }

    // ================= 自動（決まった場所をパッとおす版） =================
    // 場所（1080x2340の画面で見た位置を割合にしたもの）
    private static final float MEDAL_X = 0.861f, MEDAL_Y = 0.842f;   // 評価のメダル（右下の1個上）
    private static final float LEADER_X = 0.78f, LEADER_Y = 0.775f;  // 評価をとじる：下のキャラクターの体（セリフが長くてもとどく）
    private static final float STAR_X = 0.903f, STAR_Y = 0.077f;     // ☆
    private static final float OK_X = 0.50f, OK_Y = 0.538f;          // ニックネームのOK
    private static final float SWIPE_Y = 0.28f;

    private volatile Thread runner = null;

    private void startRunner() {
        if (runner != null) return;
        Thread th = new Thread(() -> {
            try { if (prefs().getInt("autoMode", 0) == 1) runBoxLoop(); else runLoop(); }
            catch (InterruptedException ignored) { }
            catch (Exception e) { log("エラー: " + e); }
            finally {
                runner = null;
                if (auto) { auto = false; ui(() -> ov.setAuto(false)); }
                changed = true; prevSig = null;
            }
        }, "auto");
        runner = th;
        th.start();
    }

    private static final class Frame { int[] px; Bitmap bmp; }

    private Frame lastFrame = null;

    /** 今の画面（新しいのがなければさっきの） */
    private Frame grabFrame() {
        Image img = reader.acquireLatestImage();
        if (img == null) return lastFrame;
        Bitmap b;
        try { b = toBitmap(img); } finally { img.close(); }
        if (b == null || b.getWidth() != W || b.getHeight() != H) return lastFrame;
        Frame f = new Frame();
        f.bmp = b; f.px = new int[W * H];
        b.getPixels(f.px, 0, W, 0, 0, W, H);
        lastFrame = f;
        return f;
    }

    /** 画面がちゃんと止まるまでまつ（スワイプの途中で読まないように） */
    private Frame waitSettled(long minDelay, long timeout) throws InterruptedException {
        Thread.sleep(minDelay);
        long end = System.currentTimeMillis() + timeout;
        int[] prev = null; int calm = 0; Frame last = null;
        while (System.currentTimeMillis() < end && auto) {
            Frame f = grabFrame();
            if (f != null) {
                int[] s = signature(f.bmp, mask);
                if (prev != null && sigDiff(s, prev) <= 2 && bigCells(s, prev) == 0) {
                    if (++calm >= 2) return f;
                } else calm = 0;
                prev = s; last = f;
            }
            Thread.sleep(65);
        }
        return last;
    }

    /** 評価のバーが出てとまるまでまつ。出なければ null */
    private Object[] waitBars(long timeout) throws InterruptedException {
        long end = System.currentTimeMillis() + timeout;
        int[] prev = null;
        while (System.currentTimeMillis() < end && auto) {
            Frame f = grabFrame();
            if (f != null) {
                int[] b = Bars.read(f.px, W, H, mask);
                if (b != null && prev != null && java.util.Arrays.equals(b, prev)) return new Object[]{f, b};
                prev = b;
            }
            Thread.sleep(60);
        }
        return null;
    }

    /** 上のほうの見た目（スワイプで変わったか見る用） */
    private int[] topSig(Frame f) {
        int gx = 24, gy = 20;
        int[] s = new int[gx * gy];
        for (int j = 0; j < gy; j++) {
            int y = (int) (H * (0.04f + 0.46f * (j + 0.5f) / gy));
            for (int i = 0; i < gx; i++) {
                int p = f.px[y * W + (int) ((i + 0.5f) * W / gx)];
                s[j * gx + i] = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
            }
        }
        return s;
    }

    /** パネルの下にかくれてても、パネルをすりぬけておす */
    private void tapThrough(float x, float y) throws InterruptedException {
        AutoService a = AutoService.inst;
        if (a == null) return;
        int[] m = mask;
        boolean under = m != null && x >= m[0] && x <= m[2] && y >= m[1] && y <= m[3];
        if (under) { setTouchable(false); Thread.sleep(60); }
        a.tap(x, y);
        if (under) { Thread.sleep(250); setTouchable(true); }
    }

    private void setTouchable(boolean on) {
        main.post(() -> {
            if (ov == null) return;
            if (on) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { wm.updateViewLayout(ov, lp); } catch (Exception ignored) { }
        });
    }

    private static final float OCR_SCALE = 0.75f; // 小さくして読む（はやい）

    private Parser.Reading ocrTop(Frame f) throws Exception {
        Bitmap top = Bitmap.createBitmap(f.bmp, 0, 0, W, (int) (H * 0.56f));
        int[] m = mask;
        if (m != null) {
            top = top.copy(Bitmap.Config.ARGB_8888, true);
            Canvas c = new Canvas(top);
            Paint p = new Paint(); p.setColor(Color.BLACK);
            c.drawRect(new Rect(m[0], m[1], m[2], m[3]), p);
        }
        Bitmap small = Bitmap.createScaledBitmap(top, (int) (top.getWidth() * OCR_SCALE), (int) (top.getHeight() * OCR_SCALE), true);
        Text text = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)));
        List<Parser.Line> lines = new ArrayList<>();
        float k = 1 / OCR_SCALE;
        for (Text.TextBlock b : text.getTextBlocks())
            for (Text.Line l : b.getLines()) {
                Rect r = l.getBoundingBox();
                if (r != null) lines.add(new Parser.Line(l.getText(), (int) (r.left * k), (int) (r.top * k), (int) (r.right * k), (int) (r.bottom * k)));
            }
        return Parser.parse(lines, W, H, calc);
    }

    private void runLoop() throws Exception {
        AutoService a = AutoService.inst;
        int noChange = 0, fails = 0, rereads = 0, stuck = 0, sent = 0, marked = 0;
        log("自動スタート");
        while (auto) {
            a = AutoService.inst;
            if (a == null) { log("自動操作の許可がない"); return; }
            if (++stuck > 8) { // 同じところで何回もまわってる → 自分でなおす
                log("止まってるっぽい → 評価をひらきなおす");
                ui(() -> ov.flash("止まってたから直してる…"));
                recover(a);
                stuck = 0; rereads = 0;
            }
            // 1) 画面が止まってから、評価画面か見る
            Frame st = waitSettled(0, 1800);
            int[] bs = st != null ? Bars.read(st.px, W, H, mask) : null;
            Object[] fb = bs != null ? new Object[]{st, bs} : null;
            if (fb == null) {
                tapThrough(MEDAL_X * W, MEDAL_Y * H);
                log("メダルをタップ");
                if (waitBars(2500) == null) {
                    ui(() -> ov.flash("評価がひらけない…ポケモンの画面にしてね"));
                    log("評価がひらけなかった");
                    if (++fails >= 3) { stopAuto("評価がひらけないから止めたよ"); return; }
                    continue;
                }
                st = waitSettled(100, 1800);
                bs = st != null ? Bars.read(st.px, W, H, mask) : null;
                if (bs == null) { log("バーが読めなかった"); continue; }
                fb = new Object[]{st, bs};
            }
            Frame f = (Frame) fb[0];
            int[] bars = (int[]) fb[1];
            // 2) 名前・CP・HPを読む
            Parser.Reading rd = ocrTop(f);
            px = f.px;
            {   // 読んでるあいだに画面が変わってないか確かめる（ずれ防止）
                Frame chk = grabFrame();
                int[] b2 = chk != null ? Bars.read(chk.px, W, H, mask) : null;
                boolean same = chk != null && b2 != null && java.util.Arrays.equals(b2, bars)
                        && sigDiff(signature(chk.bmp, mask), signature(f.bmp, mask)) <= 3;
                if (!same && rereads < 2) {
                    rereads++;
                    log("読んでるあいだに画面が変わった → 読みなおし");
                    continue;
                }
                rereads = 0;
            }
            List<Integer> sp = determineSpecies(rd, true);
            if (sp.isEmpty() || rd.hp <= 0) {
                log("ポケモンがわからない（CP" + rd.cp + " HP" + rd.hp + "）→ 次へ");
                ui(() -> ov.flash("読めなかった → 次へ"));
                if (++fails >= 5) { stopAuto("読めないのがつづいたから止めたよ"); return; }
            } else {
                fails = 0;
                species.clear(); species.addAll(sp); speciesIdx = 0;
                lastBars = bars; lastCp = rd.cp; lastHp = rd.hp;
                lastFrags = rd.cp > 0 ? new ArrayList<>() : rd.cpFrags;
                showExact(sp.get(0));
                saveExact();
                int thr = prefs().getInt("thr", 100), act = prefs().getInt("act", 0);
                String[] tag = judge(thr);
                Calc.Mon mon = calc.mons[sp.get(0)];
                log(mon.full() + " " + bars[0] + "/" + bars[1] + "/" + bars[2] + " → " + (tag != null ? tag[1] : thr + "位以内じゃない"));
                if (tag == null && prefs().getInt("trash", 0) > 0) {
                    String keep = keepReason(f, rd, sp.get(0));
                    int tm = prefs().getInt("trash", 0);
                    if (keep == null && tm == 2) {
                        // 「捨てる」タグをつける（あとでまとめて送る）
                        log("捨てるタグ: " + mon.full() + " " + bars[0] + "/" + bars[1] + "/" + bars[2]);
                        String res = markTrash(a, rd, mon);
                        log("→ " + res);
                        marked++;
                        final int m2 = marked; final String r2 = res;
                        ui(() -> ov.flash(r2.startsWith("OK") ? "捨てるタグ：" + mon.full() + "（" + m2 + "匹目）" : "マークできなかった：" + r2));
                        int lim = prefs().getInt("trashLimit", 0);
                        if (lim > 0 && marked >= lim) { stopAuto(marked + "匹に捨てるタグをつけたよ"); return; }
                        // 評価をひらきなおしてから次へ
                        tapThrough(MEDAL_X * W, MEDAL_Y * H);
                        waitBars(2500);
                    } else if (keep == null && tm == 3) {
                        log("博士に送る: " + mon.full() + " " + bars[0] + "/" + bars[1] + "/" + bars[2]);
                        String res = transfer(a, rd, mon);
                        log("→ " + res);
                        if (res.startsWith("OK")) { sent++; final int s2 = sent; ui(() -> ov.flash("博士に送った：" + mon.full() + "（" + s2 + "匹目）")); continue; }
                        if (res.startsWith("STOP")) { stopAuto(res.substring(5)); return; }
                        ui(() -> ov.flash("送れなかった：" + res));
                        continue;
                    } else if (keep == null) {
                        log("博士に送る候補（おためし）: " + mon.full() + " " + bars[0] + "/" + bars[1] + "/" + bars[2]);
                        ui(() -> ov.flash("博士に送る候補：" + mon.full()));
                        Thread.sleep(600);
                    } else log("のこす: " + keep);
                }
                keptCp = rd.cp; keptName = rd.nameText; // 最後に残したポケモン（送ったあとボックスで次をさがす目印）
                if (tag != null) {
                    doFast(a, f, rd, tag, act, mon);
                    if (!auto) return;
                    // 評価をひらきなおしてから次へ
                    tapThrough(MEDAL_X * W, MEDAL_Y * H);
                    if (waitBars(2500) == null) log("ひらきなおせなかった");
                }
            }
            // 3) 評価画面のまま横にスワイプして次のポケモン
            stuck = 0;
            boolean moved = swipeAndWait(a, SWIPE_Y);
            if (!moved) moved = swipeAndWait(a, 0.22f);       // うまくいかなかったら高さをかえてもう1回
            if (!moved) { recover(a); moved = swipeAndWait(a, 0.34f); }
            if (!moved) {
                if (++noChange >= 2) { stopAuto("最後まで見たかも。自動を止めたよ"); return; }
            } else noChange = 0;
            // 次のループのはじめで画面が止まるまでまつ
        }
    }

    /** スワイプして、画面が次のポケモンに変わったら true */
    private boolean swipeAndWait(AutoService a, float y) throws InterruptedException {
        Frame before = grabFrame();
        int[] s0 = before != null ? signature(before.bmp, mask) : null;
        a.swipe(W * 0.85f, H * y, W * 0.15f, H * y, 180);
        long end = System.currentTimeMillis() + 1300;
        Thread.sleep(120);
        while (System.currentTimeMillis() < end && auto) {
            Frame g = grabFrame();
            if (g != null && s0 != null) {
                int[] s = signature(g.bmp, mask);
                if (sigDiff(s, s0) > 6 || bigCells(s, s0) > 3) return true;
            }
            Thread.sleep(50);
        }
        log("スワイプで変わらなかった（高さ" + y + "）");
        return false;
    }

    /** バグったとき：評価をとじて、もう一回ひらく */
    private void recover(AutoService a) throws InterruptedException {
        tapThrough(LEADER_X * W, LEADER_Y * H);
        Thread.sleep(500);
        tapThrough(MEDAL_X * W, MEDAL_Y * H);
        if (waitBars(2500) == null) {
            // それでもダメ：戻るをおしてからメダル
            a.back();
            Thread.sleep(600);
            tapThrough(MEDAL_X * W, MEDAL_Y * H);
            waitBars(2500);
        }
    }

    /** 条件に入ったポケモン：評価をとじて ☆ と 名前 */
    private void doFast(AutoService a, Frame f, Parser.Reading rd, String[] tag, int act, Calc.Mon mon) throws Exception {
        tapThrough(LEADER_X * W, LEADER_Y * H); // 下のキャラクターをタップでとじる
        log("評価をとじた");
        Frame dt = waitSettled(300, 2000);
        if (dt == null) { log("とじたあとの画面がない → やめる"); return; }
        Parser.Reading now = ocrTop(dt);
        if (now.hp != rd.hp || (rd.cp > 0 && now.cp > 0 && now.cp != rd.cp)) {
            log("ちがうポケモンになってた（CP" + now.cp + " HP" + now.hp + "）→ ☆・名前はやめる");
            ui(() -> ov.flash("ずれたから☆・名前はやめた"));
            return;
        }
        if (now.nameRect != null) { rd = now; }
        if (act == 0 || act == 2) {
            Frame g = grabFrame();
            if (g != null && starFilled(g.px, (int) (STAR_X * W), (int) (STAR_Y * H))) log("☆はもうついてた");
            else {
                tapThrough(STAR_X * W, STAR_Y * H);
                Thread.sleep(350);
                Frame g2 = grabFrame();
                if (g2 == null || !starFilled(g2.px, (int) (STAR_X * W), (int) (STAR_Y * H))) {
                    tapThrough(0.895f * W, 0.082f * H);
                    Thread.sleep(350);
                    g2 = grabFrame();
                }
                boolean ok = g2 != null && starFilled(g2.px, (int) (STAR_X * W), (int) (STAR_Y * H));
                log(ok ? "☆ついた" : "☆つけれなかった");
                ui(() -> ov.flash(ok ? "☆つけた " + tag[1] : "☆つけれなかった…"));
            }
        }
        if ((act == 1 || act == 2) && rd.nameRect != null && isPlainName(rd.nameText, mon.name)) {
            String newName = makeName(mon.name, tag[2]);
            int[] nr = rd.nameRect;
            tapThrough((nr[0] + nr[2]) / 2f, (nr[1] + nr[3]) / 2f);
            Thread.sleep(700); // キーボードが出るまで
            String res = a.typeAndOk(newName);
            Thread.sleep(300);
            boolean dialog = okDialogShown();
            if (dialog) { tapThrough(OK_X * W, OK_Y * H); Thread.sleep(500); }
            log("名前: " + newName + " → " + res + (dialog ? " → OKをタップ" : " → OKの画面がない"));
            ui(() -> ov.flash("名前→" + newName));
        } else if (act == 1 || act == 2) {
            log("名前はかえない（" + rd.nameText + "）");
        }
    }

    /** ニックネームの画面（白い入力らん＋緑のOK）が出てるか */
    private boolean okDialogShown() {
        Frame g = grabFrame();
        if (g == null) return false;
        int okL = g.px[(int) (OK_Y * H) * W + (int) (0.30f * W)], okR = g.px[(int) (OK_Y * H) * W + (int) (0.70f * W)];
        int field = g.px[(int) (0.446f * H) * W + (int) (0.80f * W)];
        return greenish(okL) && greenish(okR) && bright(field);
    }

    private static boolean greenish(int p) {
        int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
        return g > 170 && g > r + 15 && g > b;
    }

    private static boolean bright(int p) {
        return ((p >> 16) & 255) > 225 && ((p >> 8) & 255) > 225 && (p & 255) > 215;
    }

    // ================= 自動モード（古いほう・手動の評価用） =================
    private static final int ST_IDLE = 0, ST_MENU = 1, ST_APPRAISE = 2, ST_RETURN = 3;
    private int autoState = ST_IDLE;
    private String[] pending = null; // 評価のあとにやること
    private int[] lastBars = null;
    private List<String> lastFrags = new ArrayList<>();
    private long stateToken = 0;
    private boolean triedMenu = false, inAppraisal = false;
    private String lastKey = null;
    private long lastKeyAt = 0;

    private SharedPreferences prefs() { return getSharedPreferences("kotaichi", MODE_PRIVATE); }

    private void armTimeout(long ms) {
        final long my = ++stateToken;
        final int st = autoState;
        bg.postDelayed(() -> {
            if (!auto || stateToken != my || autoState != st) return;
            AutoService a = AutoService.inst;
            if (st == ST_APPRAISE && inAppraisal) {
                stopAuto("最後まで見たかも。自動を止めたよ");
            } else if (st == ST_APPRAISE && !triedMenu && a != null) {
                // メダルで評価がひらかなかった → メニューからためす
                triedMenu = true;
                log("メダルでひらかない → メニューをためす");
                a.tap(W * 0.861f, H * 0.940f);
                autoState = ST_MENU;
                armTimeout(4000);
            } else if (st == ST_MENU || st == ST_APPRAISE) {
                // メニューか評価がひらけなかった → もどって次へ
                if (a != null) a.back();
                ui(() -> ov.flash("評価がひらけなかった。次へ"));
                log("評価がひらけなかった");
                bg.postDelayed(() -> { autoState = ST_IDLE; if (auto) swipeNext(); }, 900);
            } else if (st == ST_RETURN) {
                log("戻ったあとの画面が読めなかった");
                autoState = ST_IDLE; pending = null; swipeNext();
            }
        }, ms);
    }

    /** ポケモンの画面を読みおわったとき。rd が null なら読めなかった */
    private void afterDetail(Parser.Reading rd) {
        if (runner != null) return;
        if (!auto || autoBusy) return;
        AutoService a = AutoService.inst;
        if (a == null) { auto = false; ui(() -> ov.setAuto(false)); return; }
        if (autoState == ST_MENU || autoState == ST_APPRAISE) return; // ひらくのをまってる
        if (rd == null) {
            failCount++;
            if (failCount >= 3) { failCount = 0; stallCount++; autoState = ST_IDLE; if (stallCount > 5) { stopAuto("読めないのがつづいたから止めたよ"); return; } swipeNext(); }
            return;
        }
        failCount = 0; stallCount = 0;
        if (autoState == ST_RETURN) {
            // 評価から帰ってきた → ☆と名前をやって次へ
            ++stateToken;
            autoState = ST_IDLE;
            log("ポケモンの画面に戻った");
            doActions(rd, pending);
            pending = null;
            return;
        }
        // 新しいポケモン → 右下のメダルをおして評価をひらく
        final float mx = W * 0.861f, my = H * 0.842f;
        int[] mk = mask;
        if (mk != null && mx >= mk[0] && mx <= mk[2] && my >= mk[1] && my <= mk[3]) {
            ui(() -> ov.flash("パネルが評価のメダルにかぶってる。動かしてね"));
            return;
        }
        autoBusy = true;
        bg.postDelayed(() -> {
            autoBusy = false;
            if (!auto) return;
            triedMenu = false; inAppraisal = false;
            a.tap(mx, my);
            log("メダルをタップ → 評価まち");
            autoState = ST_APPRAISE;
            armTimeout(3500);
        }, 120);
    }

    /** 評価画面を読みおわったとき */
    private void onAppraisal() {
        if (runner != null) return;
        if (!auto) return;
        AutoService a = AutoService.inst;
        if (a == null || cands.isEmpty()) return;
        Calc.Cand c = cands.get(0);
        String key = c.mon + ":" + lastCp + ":" + lastHp + ":" + c.a + "/" + c.d + "/" + c.h;
        if (key.equals(lastKey) && System.currentTimeMillis() - lastKeyAt < 2500) return; // 同じポケモンをもう一回読んだだけ
        lastKey = key; lastKeyAt = System.currentTimeMillis();
        ++stateToken;
        failCount = 0; stallCount = 0;
        int thr = prefs().getInt("thr", 100);
        pending = judge(thr);
        log("評価: " + calc.mons[c.mon].full() + " " + c.a + "/" + c.d + "/" + c.h + " → " + (pending != null ? pending[1] + "（" + thr + "位以内）" : thr + "位以内じゃない"));
        if (pending == null) {
            // 条件に入ってない → 評価画面のまま右の▶で次へ（もどらないからはやい）
            inAppraisal = true;
            autoState = ST_APPRAISE;
            ui(() -> ov.flash("条件外 → 次へ"));
            bg.postDelayed(() -> { if (auto) { a.tap(W * 0.958f, H * 0.80f); log("▶で次へ"); armTimeout(3500); } }, 120);
            return;
        }
        final String msg = pending[1];
        ui(() -> ov.flash(msg));
        // ☆か名前をやるときは、いったんもどる
        autoState = ST_RETURN;
        bg.postDelayed(() -> { if (auto) { a.back(); log("戻るをおした"); armTimeout(3000); } }, 150);
    }

    private void doActions(Parser.Reading rd, String[] tag) {
        AutoService a = AutoService.inst;
        if (a == null) return;
        autoBusy = true;
        final int act = prefs().getInt("act", 0);
        long t = 150;
        if (tag != null && (act == 0 || act == 2)) {
            final float sx = 0.903f * W, sy = 0.077f * H; // ☆はいつも右上
            bg.postDelayed(() -> {
                if (!auto) return;
                if (starFilled(px, (int) sx, (int) sy)) { log("☆はもうついてた"); ui(() -> ov.flash("☆はもうついてた")); return; }
                a.tap(sx, sy);
                log("☆をタップ (" + (int) sx + "," + (int) sy + ")");
            }, t);
            t += 600;
            bg.postDelayed(() -> {
                if (!auto) return;
                int[] now = grab();
                if (now != null && starFilled(now, (int) sx, (int) sy)) { log("☆ついた"); ui(() -> ov.flash("☆つけた " + tag[1])); return; }
                // ついてない → ちょっとずらしてもう1回
                float x2 = 0.895f * W, y2 = 0.082f * H;
                a.tap(x2, y2);
                log("☆がつかない → もう1回タップ (" + (int) x2 + "," + (int) y2 + ")");
                bg.postDelayed(() -> {
                    int[] n2 = grab();
                    boolean ok = n2 != null && starFilled(n2, (int) sx, (int) sy);
                    log(ok ? "☆ついた(2回目)" : "☆つけれなかった");
                    ui(() -> ov.flash(ok ? "☆つけた " + tag[1] : "☆つけれなかった…"));
                }, 600);
            }, t);
            t += 1300;
        }
        if (tag != null && (act == 1 || act == 2) && rd.nameRect != null && !cands.isEmpty()
                && isPlainName(rd.nameText, calc.mons[cands.get(0).mon].name)) {
            final int[] nr = rd.nameRect;
            final String newName = makeName(calc.mons[cands.get(0).mon].name, tag[2]);
            bg.postDelayed(() -> { if (auto) { a.tap((nr[0] + nr[2]) / 2f, (nr[1] + nr[3]) / 2f); log("名前をタップ"); } }, t);
            t += 900;
            bg.postDelayed(() -> {
                if (!auto) return;
                String res = a.typeAndOk(newName);
                log("名前: " + newName + " → " + res);
                boolean ok = res.startsWith("OK");
                ui(() -> ov.flash(ok ? "名前→" + newName : "名前を入れれなかった（" + res + "）"));
            }, t);
            t += 1200;
        }
        if (tag != null && (act == 1 || act == 2) && !(rd.nameRect != null && !cands.isEmpty() && isPlainName(rd.nameText, calc.mons[cands.get(0).mon].name)))
            log("名前はかえない（ニックネームがある/名前の場所がわからない: " + rd.nameText + "）");
        bg.postDelayed(() -> { autoBusy = false; if (auto) swipeNext(); }, t);
    }

    /** 今の画面をすぐもらう（☆がついたか見る用） */
    private int[] grab() {
        try {
            Image img = reader.acquireLatestImage();
            if (img == null) return px;
            Bitmap b;
            try { b = toBitmap(img); } finally { img.close(); }
            if (b == null || b.getWidth() != W || b.getHeight() != H) return null;
            int[] out = new int[W * H];
            b.getPixels(out, 0, W, 0, 0, W, H);
            return out;
        } catch (Exception e) { return null; }
    }

    private void swipeNext() {
        AutoService a = AutoService.inst;
        if (a == null) return;
        autoState = ST_IDLE;
        a.swipe(W * 0.85f, H * 0.28f, W * 0.15f, H * 0.28f, 260);
        swipeAt = System.currentTimeMillis();
        final long my = swipeAt;
        bg.postDelayed(() -> {
            if (!auto || swipeAt != my || autoState != ST_IDLE) return;
            if (lastProcessAt < my) { // 画面が変わらない＝最後まで行ったかも
                stallCount++;
                if (stallCount >= 3) stopAuto("最後まで見たかも。自動を止めたよ");
                else swipeNext();
            }
        }, 3000);
    }

    private void stopAuto(String msg) {
        log("自動ストップ: " + msg);
        auto = false; autoBusy = false; autoState = ST_IDLE; pending = null;
        ui(() -> { ov.setAuto(false); ov.flash(msg); });
    }

    /** 候補ぜんぶで一番わるい順位でも thr 以内のリーグをえらぶ */
    private String[] judge(int thr) {
        int maxIdx = maxIdx(), floor = floor();
        String[] best = null; int bestWorst = Integer.MAX_VALUE;
        Calc.Cand c0 = cands.get(0);
        for (int m : calc.family(c0.mon)) for (int L = 0; L < Calc.CAPS.length; L++) {
            int lo = Integer.MAX_VALUE, hi = 0; boolean ok = true;
            for (Calc.Cand c : cands) {
                if (!calc.useful(m, c.a, c.d, c.h, L, maxIdx)) { ok = false; break; }
                Calc.Result r = calc.eval(m, c.a, c.d, c.h, L, maxIdx, floor);
                if (r == null) { ok = false; break; }
                lo = Math.min(lo, r.rank); hi = Math.max(hi, r.rank);
            }
            if (!ok || hi > thr || hi >= bestWorst) continue;
            bestWorst = hi;
            String lg = Calc.LEAGUE[L];
            String label = lo == hi ? lg + lo + "位" : lg + lo + "-" + hi;
            best = new String[]{lg, calc.mons[m].name + " " + label, label};
        }
        return best;
    }

    /** 名前がポケモンのままのときだけ変える（自分でつけたニックネームはこわさない） */
    private static boolean isPlainName(String name, String species) {
        if (name == null) return false;
        String n = Parser.nameNorm(name), s = Kana.norm(species);
        return n.equals(s) || (n.length() >= 3 && Parser.dist(n, s) <= 1);
    }

    private static boolean hasTag(String name) {
        return name != null && (name.contains("位") || name.matches(".*(SL|HL|LC|ML)\\d.*"));
    }

    /** ポケGOの名前は12文字まで */
    private static String makeName(String base, String label) {
        int room = 12 - label.length();
        if (room < 0) return label.substring(0, 12);
        if (base.length() > room) base = base.substring(0, room);
        return base + label;
    }

    private boolean starFilled(int[] px, int x, int y) {
        if (px == null) return false;
        int yellow = 0, r = Math.max(8, W / 70);
        for (int dy = -r; dy <= r; dy += 2) for (int dx = -r; dx <= r; dx += 2) {
            int xx = x + dx, yy = y + dy;
            if (xx < 0 || yy < 0 || xx >= W || yy >= H) continue;
            int p = px[yy * W + xx];
            int R = (p >> 16) & 255, G = (p >> 8) & 255, B = p & 255;
            if (R > 200 && G > 160 && B < 110) yellow++;
        }
        return yellow > 8;
    }

    // ---- ☆の位置あわせ ----
    private View calibView;
    private WindowManager.LayoutParams calibLp;

    private void showCalib() {
        if (calibView != null) return;
        final float d = getResources().getDisplayMetrics().density;
        final int size = (int) (120 * d);
        calibView = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float cx = getWidth() / 2f, cy = 30 * d;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * d); p.setColor(Color.rgb(255, 80, 120));
                c.drawCircle(cx, cy, 22 * d, p);
                c.drawLine(cx - 30 * d, cy, cx + 30 * d, cy, p);
                c.drawLine(cx, cy - 30 * d, cx, cy + 30 * d, p);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(235, 16, 30, 62));
                c.drawRoundRect(0, 66 * d, getWidth(), getHeight(), 10 * d, 10 * d, p);
                p.setColor(Color.WHITE); p.setTextSize(11 * d); p.setTextAlign(Paint.Align.CENTER);
                c.drawText("☆にあわせて", cx, 84 * d, p);
                p.setColor(Color.rgb(79, 209, 165)); p.setTextSize(15 * d);
                c.drawText("ここをタップ", cx, 108 * d, p);
            }
            float lx, ly, sx, sy; boolean drag;
            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: lx = sx = e.getRawX(); ly = sy = e.getRawY(); drag = false; return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - sx) + Math.abs(e.getRawY() - sy) > 12 * d) drag = true;
                        if (drag) { calibLp.x += (int) (e.getRawX() - lx); calibLp.y += (int) (e.getRawY() - ly); lx = e.getRawX(); ly = e.getRawY(); wm.updateViewLayout(this, calibLp); }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        if (!drag && e.getY() > 66 * d) {
                            int[] loc = new int[2]; getLocationOnScreen(loc);
                            float cx = loc[0] + getWidth() / 2f, cy = loc[1] + 30 * d;
                            prefs().edit().putFloat("starX", cx / W).putFloat("starY", cy / H).apply();
                            Toast.makeText(ScanService.this, "☆の位置をおぼえたよ", Toast.LENGTH_SHORT).show();
                            try { wm.removeView(this); } catch (Exception ignored) { }
                            calibView = null;
                        }
                        return true;
                }
                return super.onTouchEvent(e);
            }
        };
        calibLp = new WindowManager.LayoutParams(size, (int) (120 * d),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        calibLp.gravity = Gravity.TOP | Gravity.LEFT;
        calibLp.x = (int) (prefs().getFloat("starX", 0.903f) * W - size / 2f);
        calibLp.y = (int) (prefs().getFloat("starY", 0.077f) * H - 30 * d);
        wm.addView(calibView, calibLp);
    }

    /** 今えらんでる候補をパネルにだす（bgスレッドで） */
    private void showCand() {
        if (cands.isEmpty()) return;
        Calc.Cand c = cands.get(Math.min(candIdx, cands.size() - 1));
        int maxIdx = maxIdx(), floor = floor();
        List<Object[]> all = new ArrayList<>();
        for (int m : calc.family(c.mon))
            for (int L = 0; L < Calc.CAPS.length; L++) {
                if (!calc.useful(m, c.a, c.d, c.h, L, maxIdx)) continue;
                Calc.Result r = calc.eval(m, c.a, c.d, c.h, L, maxIdx, floor);
                if (r != null) all.add(new Object[]{m, L, r});
            }
        Collections.sort(all, (a, b) -> Integer.compare(((Calc.Result) a[2]).rank, ((Calc.Result) b[2]).rank));
        OverlayView.Cell[] cells = new OverlayView.Cell[Math.min(3, all.size())];
        for (int i = 0; i < cells.length; i++) {
            Object[] o = all.get(i);
            Calc.Mon m = calc.mons[(Integer) o[0]];
            Calc.Result r = (Calc.Result) o[2];
            OverlayView.Cell ce = new OverlayView.Cell();
            ce.name = m.full();
            ce.league = Calc.LEAGUE[(Integer) o[1]];
            ce.rank = r.rank + "位";
            ce.rankNum = r.rank;
            ce.cp = "CP" + r.cp;
            cells[i] = ce;
        }
        Calc.Mon me = calc.mons[c.mon];
        int cpNow = c.lvIdx >= 0 ? calc.cp(me, c.a, c.d, c.h, c.lvIdx) : lastCp;
        String title = me.full() + "  " + c.a + "/" + c.d + "/" + c.h + "  CP" + cpNow
                + (c.lvIdx >= 0 ? "  PL" + lvText(c.lv()) : "");
        String sub = species.size() > 1 ? "ちがう?→名前タップ" : "評価で決定";
        final int idx = candIdx, n = cands.size();
        ui(() -> ov.showData(title, sub, cells, idx, exact && n == 1 ? 1 : n));
    }

    private static String lvText(double lv) {
        return lv == Math.floor(lv) ? String.valueOf((int) lv) : String.format(Locale.ROOT, "%.1f", lv);
    }

    private int maxIdx() { return getSharedPreferences("kotaichi", MODE_PRIVATE).getInt("maxIdx", 98); }
    private int floor() { return getSharedPreferences("kotaichi", MODE_PRIVATE).getInt("floor", 0); }

    @Override
    public void onDestroy() {
        stopped = true;
        running = false;
        auto = false;
        battleThread = null;
        try { if (bv != null) wm.removeView(bv); } catch (Exception ignored) { }
        try { if (box != null) box.save(); } catch (Exception ignored) { }
        hideMenu();
        try { if (ov != null) wm.removeView(ov); } catch (Exception ignored) { }
        try { if (calibView != null) wm.removeView(calibView); } catch (Exception ignored) { }
        ov = null;
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        try { if (reader != null) reader.close(); } catch (Exception ignored) { }
        try { if (recognizer != null) recognizer.close(); } catch (Exception ignored) { }
        if (thread != null) thread.quitSafely();
        super.onDestroy();
    }
}
