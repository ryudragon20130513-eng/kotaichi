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
    public static volatile boolean running = false;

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
        lp.x = sp.getInt("ovx", (W - lp.width) / 2);
        lp.y = sp.getInt("ovy", (int) (H * 0.535f));
        clampPos();
        ov.setListener(new OverlayView.Listener() {
            @Override public void onMove(int dx, int dy, boolean end) {
                lp.x += dx; lp.y += dy; clampPos();
                wm.updateViewLayout(ov, lp);
                if (end) {
                    getSharedPreferences("kotaichi", MODE_PRIVATE).edit().putInt("ovx", lp.x).putInt("ovy", lp.y).apply();
                    updateMask();
                }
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
                if (auto) bg.post(() -> { failCount = 0; stallCount = 0; autoBusy = false; afterRead(lastRead); });
            }
            @Override public void onSpecies() {
                if (species.size() > 1) bg.post(() -> {
                    speciesIdx = (speciesIdx + 1) % species.size();
                    setSpecies(species.get(speciesIdx));
                });
            }
            @Override public void onToggle() {
                ov.setCollapsed(!ov.isCollapsed());
                lp.width = ov.wantWidth(W); lp.height = ov.wantHeight(); clampPos();
                wm.updateViewLayout(ov, lp);
                updateMask();
            }
        });
        wm.addView(ov, lp);
        updateMask();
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
            if (!stopped) bg.postDelayed(this, 450);
        }
    };

    private void step() {
        Image img = reader.acquireLatestImage();
        if (img == null) return;
        Bitmap bmp;
        try { bmp = toBitmap(img); } finally { img.close(); }
        if (bmp == null || bmp.getWidth() != W || bmp.getHeight() != H) return; // 横向きとかは読まない
        int[] m = mask;
        int[] sig = signature(bmp, m);
        int diff = prevSig == null ? 999 : sigDiff(sig, prevSig);
        prevSig = sig;
        if (diff > 7) {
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
        recognizer.process(InputImage.fromBitmap(bmp, 0))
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
        Parser.Reading rd = Parser.parse(lines, W, H, calc);
        List<Calc.Cand> found = new ArrayList<>();

        if (bars != null) {
            // 評価画面：バーで個体値がきまる
            List<Integer> mons = !lastMons.isEmpty() ? lastMons : rd.mons;
            int cpv = rd.cp > 0 ? rd.cp : lastCp;
            int hpv = rd.hp > 0 ? rd.hp : -1;
            if (mons.isEmpty()) { ui(() -> ov.showMessage("個体値は " + bars[0] + "/" + bars[1] + "/" + bars[2] + "\n先にポケモンの画面を見せると名前がわかるよ")); return; }
            for (int mi : mons) {
                int lv = cpv > 0 ? calc.levelFor(mi, bars[0], bars[1], bars[2], cpv, hpv) : -1;
                if (lv >= 0) found.add(new Calc.Cand(mi, bars[0], bars[1], bars[2], lv));
            }
            if (found.isEmpty()) for (int mi : mons) found.add(new Calc.Cand(mi, bars[0], bars[1], bars[2], -1));
            exact = true;
            species.clear();
        } else if (rd.hp > 0 && (rd.cp > 0 || !rd.cpFrags.isEmpty())) {
            // 見た目で決める（そのCPとHPになれるポケモンの中から）
            boolean cpSure = rd.cp > 0;
            List<Integer> fe = cpSure ? calc.feasible(rd.cp, rd.hp, 100) : calc.feasibleHp(rd.hp, 100);
            int ct = Vision.cardTop(px, W, H);
            // CPがちゃんと読めたらその下から。かくれてたらポケモンが上まであるから画面の上から
            int y0 = cpSure && rd.cpBottom > 0 ? rd.cpBottom + H / 200 : (int) (H * 0.045);
            int y1 = ct > 0 ? ct - 16 * W / 1080 : (int) (H * 0.40);
            float[] f = y1 - y0 > H * 0.08 ? Vision.feature(px, W, H, y0, y1) : null;
            List<Integer> order = new ArrayList<>();
            if (f != null) for (Vision.Guess g : vision.rank(f, fe)) order.add(g.mon);
            if (order.isEmpty()) for (int mi : rd.mons) if (fe.contains(mi)) order.add(mi);
            if (!order.isEmpty() && !rd.mons.isEmpty()) {
                // 見た目の上位3つでまよってる時だけ、名前で決める
                for (int k = 0; k < Math.min(3, order.size()); k++) {
                    if (rd.mons.contains(order.get(k))) { order.add(0, order.remove(k)); break; }
                }
            }
            species.clear(); cpMap.clear();
            for (int k = 0; k < order.size() && species.size() < 5 && k < 40; k++) {
                int mi = order.get(k);
                List<Integer> cps = new ArrayList<>();
                if (cpSure) cps.add(rd.cp);
                else for (int v : calc.cpsFor(mi, rd.hp, 100)) if (Parser.fits(v, rd.cpFrags)) cps.add(v);
                if (cps.isEmpty() || cps.size() > 6) continue;
                species.add(mi); cpMap.put(mi, cps);
            }
            if (species.isEmpty()) {
                String msg = cpSure ? "ポケモンが見えない…\nパネルがかぶってたら動かしてね" : "CPがポケモンにかくれて読めない…";
                ui(() -> ov.showMessage(msg));
                lastRead = null;
                afterRead(null);
                return;
            }
            speciesIdx = 0; curHp = rd.hp;
            lastHp = rd.hp;
            exact = false;
            setSpecies(species.get(0));
            lastRead = rd;
            afterRead(rd);
            return;
        } else {
            String why;
            if (rd.cp > 0 && rd.hp < 0) why = "HPが読めない…\nパネルがHPにかぶってたら動かしてね";
            else why = "ポケモンの画面をひらいてね";
            ui(() -> ov.showMessage(why));
            lastRead = null;
            afterRead(null);
            return;
        }
        sortAndShow(found);
    }

    /** このポケモンだとしたときの個体値の候補をだす */
    private void setSpecies(int mi) {
        lastMons = new ArrayList<>(Collections.singletonList(mi));
        List<Integer> cps = cpMap.get(mi);
        List<Calc.Cand> found = new ArrayList<>();
        if (cps != null) for (int v : cps) found.addAll(calc.search(mi, v, curHp, 100));
        lastCp = cps != null && cps.size() == 1 ? cps.get(0) : -1;
        if (found.isEmpty()) {
            final String nm = calc.mons[mi].full();
            ui(() -> ov.showMessage(nm + " HP" + curHp + "\n読みまちがいかも…もう一回うつしてみて"));
            return;
        }
        sortAndShow(found);
    }

    private void sortAndShow(List<Calc.Cand> found) {
        final int maxIdx = maxIdx(), floor = floor();
        List<Object[]> scored = new ArrayList<>();
        for (Calc.Cand c : found) scored.add(new Object[]{c, bestRank(c, maxIdx, floor)});
        Collections.sort(scored, (a, b) -> Integer.compare((Integer) a[1], (Integer) b[1]));
        cands.clear();
        for (Object[] o : scored) cands.add((Calc.Cand) o[0]);
        candIdx = 0;
        showCand();
    }

    private int bestRank(Calc.Cand c, int maxIdx, int floor) {
        int best = Integer.MAX_VALUE;
        for (int m : calc.family(c.mon))
            for (int L = 0; L < 3; L++) {
                Calc.Result r = calc.eval(m, c.a, c.d, c.h, L, maxIdx, floor);
                if (r != null && r.rank < best) best = r.rank;
            }
        return best;
    }

    // ================= 自動モード =================
    private SharedPreferences prefs() { return getSharedPreferences("kotaichi", MODE_PRIVATE); }

    /** 1ぴき読みおわったら呼ばれる。rd が null なら読めなかった */
    private void afterRead(Parser.Reading rd) {
        if (!auto || autoBusy) return;
        AutoService a = AutoService.inst;
        if (a == null) { auto = false; ui(() -> ov.setAuto(false)); return; }
        if (rd == null || cands.isEmpty()) {
            failCount++;
            if (failCount >= 3) { failCount = 0; stallCount++; if (stallCount > 5) { stopAuto("読めないのがつづいたから止めたよ"); return; } swipeNext(); }
            return;
        }
        failCount = 0; stallCount = 0;
        autoBusy = true;
        final int thr = prefs().getInt("thr", 100), act = prefs().getInt("act", 0);
        final String[] tag = judge(thr);  // {リーグ, ラベル, 名前用の文字} か null
        long t = 500;
        if (tag != null && (act == 0 || act == 2)) {
            final float sx = prefs().getFloat("starX", 0.903f) * W, sy = prefs().getFloat("starY", 0.077f) * H;
            bg.postDelayed(() -> {
                if (!auto) return;
                if (!starFilled((int) sx, (int) sy)) { a.tap(sx, sy); ui(() -> ov.flash("☆つけた " + tag[1])); }
            }, t);
            t += 900;
        }
        if (tag != null && (act == 1 || act == 2) && rd.nameRect != null && isPlainName(rd.nameText, calc.mons[cands.get(0).mon].name)) {
            final int[] nr = rd.nameRect;
            final String newName = makeName(calc.mons[cands.get(0).mon].name, tag[2]);
            bg.postDelayed(() -> { if (auto) a.tap((nr[0] + nr[2]) / 2f, (nr[1] + nr[3]) / 2f); }, t);
            t += 1300;
            bg.postDelayed(() -> {
                if (!auto) return;
                boolean ok = a.typeAndOk(newName);
                ui(() -> ov.flash(ok ? "名前→" + newName : "名前を入れれなかった"));
            }, t);
            t += 1700;
        }
        bg.postDelayed(() -> { if (auto) swipeNext(); autoBusy = false; }, t);
    }

    private void swipeNext() {
        AutoService a = AutoService.inst;
        if (a == null) return;
        a.swipe(W * 0.85f, H * 0.28f, W * 0.15f, H * 0.28f, 260);
        swipeAt = System.currentTimeMillis();
        final long my = swipeAt;
        bg.postDelayed(() -> {
            if (!auto || swipeAt != my) return;
            if (lastProcessAt < my) { // 画面が変わらない＝最後まで行ったかも
                stallCount++;
                if (stallCount >= 3) stopAuto("最後まで見たかも。自動を止めたよ");
                else swipeNext();
            }
        }, 5000);
    }

    private void stopAuto(String msg) {
        auto = false; autoBusy = false;
        ui(() -> { ov.setAuto(false); ov.flash(msg); });
    }

    /** 候補ぜんぶで一番わるい順位でも thr 以内のリーグをえらぶ */
    private String[] judge(int thr) {
        int maxIdx = maxIdx(), floor = floor();
        String[] best = null; int bestWorst = Integer.MAX_VALUE;
        Calc.Cand c0 = cands.get(0);
        for (int m : calc.family(c0.mon)) for (int L = 0; L < 3; L++) {
            int lo = Integer.MAX_VALUE, hi = 0; boolean ok = true;
            for (Calc.Cand c : cands) {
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
        return name != null && (name.contains("位") || name.matches(".*(SL|HL|LC)\\d.*"));
    }

    /** ポケGOの名前は12文字まで */
    private static String makeName(String base, String label) {
        int room = 12 - label.length();
        if (room < 0) return label.substring(0, 12);
        if (base.length() > room) base = base.substring(0, room);
        return base + label;
    }

    private boolean starFilled(int x, int y) {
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
            for (int L = 0; L < 3; L++) {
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
        String sub = exact ? "評価で決定" : (species.size() > 1 ? "ちがう?→名前タップ" : "");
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
