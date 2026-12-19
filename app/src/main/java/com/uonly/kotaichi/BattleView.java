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

/** トレーナーバトルのパネル：相手のゲージ技がうてるまで */
public class BattleView extends View {

    public interface Listener {
        void onMove(int dx, int dy, boolean end);
        void onNextFast();
        void onOppUsed(int i);
        void onReset();
        void onClose();
        void onLeague();
    }

    public static final class Row { public String name = "", until = "", hit = ""; public boolean ready; public int hitLevel; }

    private final float dp;
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Listener listener;
    String league = "SL", title = "相手をさがしてる…", fastLine = "", stageLine = "", note = "";
    Row[] rows = new Row[0];
    int energy = 0;
    boolean paused = false;

    public BattleView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        txt.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    public void setListener(Listener l) { listener = l; }

    public int wantWidth(int screenW) { return (int) Math.min(screenW * 0.96f, 440 * dp); }
    public int wantHeight() { return (int) (150 * dp); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = 12 * dp;
        bg.setColor(Color.argb(232, 16, 30, 62));
        c.drawRoundRect(new RectF(0, 0, w, h), r, r, bg);
        // 上の行
        txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(13 * dp); txt.setColor(Color.WHITE);
        c.drawText(fit(title, w * 0.62f), 10 * dp, 20 * dp, txt);
        chip(c, w * 0.66f, 6 * dp, w * 0.80f, 26 * dp, league, Color.rgb(78, 168, 255), Color.rgb(4, 33, 63));
        txt.setTextAlign(Paint.Align.CENTER); txt.setColor(Color.rgb(255, 140, 150)); txt.setTextSize(13 * dp);
        c.drawText("とじる", w - 28 * dp, 20 * dp, txt);
        // 技1とゲージ
        txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(11.5f * dp); txt.setColor(Color.rgb(200, 214, 255));
        c.drawText(fit(fastLine + (paused ? "（止まってる）" : ""), w - 20 * dp), 10 * dp, 40 * dp, txt);
        float gy = 46 * dp;
        box.setColor(Color.rgb(36, 54, 95));
        c.drawRoundRect(new RectF(10 * dp, gy, w - 10 * dp, gy + 7 * dp), 4 * dp, 4 * dp, box);
        box.setColor(Color.rgb(255, 201, 64));
        c.drawRoundRect(new RectF(10 * dp, gy, 10 * dp + (w - 20 * dp) * energy / 100f, gy + 7 * dp), 4 * dp, 4 * dp, box);
        // ゲージ技の行
        float y = 72 * dp;
        for (int i = 0; i < rows.length && i < 2; i++) {
            Row ro = rows[i];
            txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(14 * dp);
            txt.setColor(ro.ready ? Color.rgb(255, 107, 107) : Color.WHITE);
            c.drawText(fit(ro.name, w * 0.36f), 10 * dp, y, txt);
            txt.setTextSize(14 * dp); txt.setColor(ro.ready ? Color.rgb(255, 107, 107) : Color.rgb(255, 224, 102));
            c.drawText(ro.until, w * 0.40f, y, txt);
            if (!ro.hit.isEmpty()) {
                int hc = ro.hitLevel >= 3 ? Color.rgb(255, 107, 107) : ro.hitLevel == 2 ? Color.rgb(255, 180, 90) : Color.rgb(147, 220, 170);
                txt.setTextAlign(Paint.Align.RIGHT); txt.setTextSize(12 * dp); txt.setColor(hc);
                c.drawText(ro.hit, w - 10 * dp, y, txt);
            }
            y += 24 * dp;
        }
        // 下のボタン
        float by = h - 34 * dp, bh = 26 * dp;
        String[] labels = {"技1かえる", rows.length > 0 ? "①うった" : "", rows.length > 1 ? "②うった" : "", "リセット"};
        float bw = (w - 20 * dp - 3 * 6 * dp) / 4;
        for (int i = 0; i < 4; i++) {
            if (labels[i].isEmpty()) continue;
            float x0 = 10 * dp + i * (bw + 6 * dp);
            chip(c, x0, by, x0 + bw, by + bh, labels[i], Color.rgb(48, 70, 122), Color.WHITE);
        }
        if (!stageLine.isEmpty()) {
            txt.setTextAlign(Paint.Align.LEFT); txt.setTextSize(10.5f * dp); txt.setColor(Color.rgb(190, 140, 255));
            c.drawText(fit(stageLine, w - 20 * dp), 10 * dp, by - 6 * dp, txt);
        }
    }

    private void chip(Canvas c, float l, float t, float r, float b, String s, int bgc, int fg) {
        box.setColor(bgc);
        c.drawRoundRect(new RectF(l, t, r, b), 8 * dp, 8 * dp, box);
        txt.setTextAlign(Paint.Align.CENTER); txt.setTextSize(11.5f * dp); txt.setColor(fg);
        c.drawText(s, (l + r) / 2, (t + b) / 2 + 4 * dp, txt);
    }

    private String fit(String s, float max) {
        if (s == null) return "";
        if (txt.measureText(s) <= max) return s;
        while (s.length() > 1 && txt.measureText(s + "…") > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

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
        }
        return super.onTouchEvent(e);
    }

    private void click(float x, float y) {
        if (listener == null) return;
        float w = getWidth(), h = getHeight();
        if (y < 30 * dp) {
            if (x > w - 56 * dp) listener.onClose();
            else if (x > w * 0.64f && x < w * 0.82f) listener.onLeague();
            return;
        }
        if (y > h - 38 * dp) {
            float bw = (w - 20 * dp - 18 * dp) / 4;
            int i = (int) ((x - 10 * dp) / (bw + 6 * dp));
            if (i == 0) listener.onNextFast();
            else if (i == 1 && rows.length > 0) listener.onOppUsed(0);
            else if (i == 2 && rows.length > 1) listener.onOppUsed(1);
            else if (i == 3) listener.onReset();
        }
    }
}
