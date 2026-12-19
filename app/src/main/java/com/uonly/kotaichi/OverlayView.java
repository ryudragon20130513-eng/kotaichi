package com.uonly.kotaichi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** ポケGOの上にでる結果パネル */
public class OverlayView extends View {

    public interface Listener {
        void onMove(int dx, int dy, boolean end);
        void onPrev();
        void onNext();
        void onStop();
        void onToggle();
        void onSpecies();
        void onAuto();
    }

    public static final class Cell { public String name = "", league = "", rank = "", cp = ""; public int rankNum; }

    private final float dp;
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), head = new Paint(Paint.ANTI_ALIAS_FLAG),
            txt = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), tag = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Listener listener;

    // 表示する中身
    private boolean collapsed = false;
    private String message = "ポケモンの画面をひらいてね";
    private String title = "", sub = "";
    private Cell[] cells = null;
    private int candIndex = 0, candCount = 0;
    private boolean reading = false;
    private boolean autoOn = false;
    private String flashText = null;
    private long flashUntil = 0;

    public OverlayView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        bg.setColor(Color.argb(238, 16, 30, 62));
        head.setColor(Color.argb(255, 26, 44, 88));
        line.setColor(Color.argb(255, 48, 70, 122));
        line.setStrokeWidth(dp);
        txt.setColor(Color.WHITE);
        txt.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    public void setListener(Listener l) { listener = l; }

    public boolean isCollapsed() { return collapsed; }

    public void setCollapsed(boolean c) { collapsed = c; requestLayout(); invalidate(); }

    public void showMessage(String msg) {
        message = msg; cells = null; reading = false; candCount = 0; invalidate();
    }

    public void setAuto(boolean on) { autoOn = on; invalidate(); }

    public void flash(String s) {
        flashText = s; flashUntil = System.currentTimeMillis() + 2500; invalidate();
        postDelayed(() -> invalidate(), 2600);
    }

    public void showReading() { reading = true; invalidate(); }

    public void showData(String title, String sub, Cell[] cells, int idx, int count) {
        this.title = title; this.sub = sub; this.cells = cells; this.candIndex = idx; this.candCount = count;
        message = null; reading = false; invalidate();
    }

    public int wantWidth(int screenW) {
        if (collapsed) return (int) (56 * dp);
        return (int) Math.min(screenW * 0.94f, 430 * dp);
    }

    public int wantHeight() { return (int) ((collapsed ? 34 : 124) * dp); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = 12 * dp;
        RectF all = new RectF(0, 0, w, h);
        c.drawRoundRect(all, r, r, bg);
        if (collapsed) {
            txt.setTextSize(14 * dp); txt.setColor(Color.WHITE); txt.setTextAlign(Paint.Align.CENTER);
            txt.setColor(autoOn ? Color.rgb(79, 209, 165) : Color.WHITE);
            c.drawText(reading ? "…" : "IV", w / 2, h / 2 + 5 * dp, txt);
            return;
        }
        float hh = 30 * dp;
        c.save(); c.clipRect(0, 0, w, hh);
        c.drawRoundRect(all, r, r, head);
        c.restore();
        txt.setTextSize(13 * dp); txt.setColor(Color.rgb(200, 214, 255));
        txt.setTextAlign(Paint.Align.LEFT);
        c.drawText("▼ IV", 12 * dp, hh / 2 + 5 * dp, txt);
        txt.setTextAlign(Paint.Align.CENTER);
        if (candCount > 1) {
            c.drawText("◀", w * 0.29f, hh / 2 + 5 * dp, txt);
            c.drawText((candIndex + 1) + "/" + candCount, w * 0.42f, hh / 2 + 5 * dp, txt);
            c.drawText("▶", w * 0.55f, hh / 2 + 5 * dp, txt);
        }
        // 自動ボタン
        tag.setColor(autoOn ? Color.rgb(79, 209, 165) : Color.rgb(48, 70, 122));
        c.drawRoundRect(new RectF(w * 0.64f, 5 * dp, w * 0.80f, hh - 5 * dp), 8 * dp, 8 * dp, tag);
        txt.setColor(autoOn ? Color.rgb(6, 40, 28) : Color.WHITE);
        c.drawText(autoOn ? "自動中" : "自動", w * 0.72f, hh / 2 + 5 * dp, txt);
        txt.setColor(Color.rgb(255, 140, 150));
        c.drawText("停止", w - 26 * dp, hh / 2 + 5 * dp, txt);


        float top = hh;
        txt.setTextAlign(Paint.Align.LEFT);
        if (reading) {
            txt.setColor(Color.WHITE); txt.setTextSize(13 * dp);
            c.drawText("読取中…", 12 * dp, top + 22 * dp, txt);
            drawFlash(c, w, h);
            return;
        }
        if (cells == null) {
            txt.setColor(Color.WHITE); txt.setTextSize(13 * dp);
            String[] ls = message == null ? new String[]{""} : message.split("\n");
            for (int i = 0; i < ls.length; i++) c.drawText(ls[i], 12 * dp, top + 24 * dp + i * 20 * dp, txt);
            drawFlash(c, w, h);
            return;
        }
        txt.setColor(Color.WHITE); txt.setTextSize(12.5f * dp);
        c.drawText(fit(title, w - 20 * dp), 10 * dp, top + 18 * dp, txt);
        if (sub != null && !sub.isEmpty()) {
            txt.setTextSize(10.5f * dp); txt.setColor(Color.rgb(255, 210, 110)); txt.setTextAlign(Paint.Align.RIGHT);
            c.drawText(sub, w - 10 * dp, top + 18 * dp, txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }
        if (cells.length == 0) {
            txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(15 * dp); txt.setColor(Color.rgb(255, 224, 102));
            c.drawText("評価をひらくと個体値が出るよ", 10 * dp, top + 52 * dp, txt);
            txt.setTextSize(11 * dp); txt.setColor(Color.rgb(200, 214, 255));
            c.drawText("（右下のメダルをおす）", 10 * dp, top + 74 * dp, txt);
            drawFlash(c, w, h);
            return;
        }
        float cy0 = top + 26 * dp, cw = w / 3f;
        for (int i = 0; i < 3; i++) {
            float x = cw * i;
            if (i > 0) c.drawLine(x, cy0 + 4 * dp, x, h - 8 * dp, line);
            if (i >= cells.length) continue;
            Cell ce = cells[i];
            float mid = x + cw / 2;
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTextSize(11 * dp); txt.setColor(Color.rgb(200, 214, 255));
            c.drawText(fit(ce.name, cw - 8 * dp), mid, cy0 + 14 * dp, txt);
            // リーグ + 順位
            txt.setTextSize(22 * dp);
            int rc = ce.rankNum <= 100 ? Color.rgb(93, 255, 181) : ce.rankNum <= 500 ? Color.rgb(255, 224, 102) : Color.WHITE;
            float rankW = txt.measureText(ce.rank);
            txt.setTextSize(10 * dp);
            float tagW = txt.measureText(ce.league) + 8 * dp;
            float start = mid - (rankW + tagW + 4 * dp) / 2;
            int tc = ce.league.equals("SL") ? Color.rgb(78, 168, 255) : ce.league.equals("HL") ? Color.rgb(255, 201, 64) : ce.league.equals("ML") ? Color.rgb(190, 140, 255) : Color.rgb(255, 126, 182);
            tag.setColor(tc);
            c.drawRoundRect(new RectF(start, cy0 + 26 * dp, start + tagW, cy0 + 40 * dp), 4 * dp, 4 * dp, tag);
            txt.setColor(Color.rgb(10, 20, 40));
            c.drawText(ce.league, start + tagW / 2, cy0 + 37 * dp, txt);
            txt.setTextAlign(Paint.Align.LEFT);
            txt.setTextSize(22 * dp); txt.setColor(rc);
            c.drawText(ce.rank, start + tagW + 4 * dp, cy0 + 42 * dp, txt);
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTextSize(15 * dp); txt.setColor(Color.WHITE);
            c.drawText(ce.cp, mid, cy0 + 64 * dp, txt);
        }
        drawFlash(c, w, h);
    }

    private void drawFlash(Canvas c, float w, float h) {
        if (flashText == null || System.currentTimeMillis() >= flashUntil) return;
        // お知らせ（☆つけた とか）
        bg2.setColor(Color.argb(240, 40, 30, 10));
        c.drawRoundRect(new RectF(4 * dp, h - 30 * dp, w - 4 * dp, h - 4 * dp), 8 * dp, 8 * dp, bg2);
        txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(13 * dp); txt.setColor(Color.rgb(255, 224, 102));
        c.drawText(fit(flashText, w - 20 * dp), 10 * dp, h - 12 * dp, txt);
    }

    private final Paint bg2 = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String fit(String s, float max) {
        if (s == null) return "";
        if (txt.measureText(s) <= max) return s;
        while (s.length() > 1 && txt.measureText(s + "…") > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ---- タッチ ----
    private float downX, downY, lastX, lastY;
    private boolean dragging;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getRawX(); downY = lastY = e.getRawY(); dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && (Math.abs(e.getRawX() - downX) > slop || Math.abs(e.getRawY() - downY) > slop)) dragging = true;
                if (dragging && listener != null) {
                    listener.onMove((int) (e.getRawX() - lastX), (int) (e.getRawY() - lastY), false);
                    lastX = e.getRawX(); lastY = e.getRawY();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) { if (listener != null) listener.onMove(0, 0, true); return true; }
                click(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging && listener != null) listener.onMove(0, 0, true);
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void click(float x, float y) {
        if (listener == null) return;
        if (collapsed) { listener.onToggle(); return; }
        float w = getWidth();
        if (y > 30 * dp) { if (cells != null && y < 52 * dp) listener.onSpecies(); return; }
        if (x < w * 0.20f) listener.onToggle();
        else if (x > w * 0.82f) listener.onStop();
        else if (x >= w * 0.62f) listener.onAuto();
        else if (candCount > 1 && x < w * 0.42f) listener.onPrev();
        else if (candCount > 1) listener.onNext();
    }
}
