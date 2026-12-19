package com.uonly.kotaichi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** 「IV」ロゴをタップしたら出るメニュー */
public class MenuView extends View {

    public interface Listener { void onPick(int i); }

    static final String[] ITEMS = {"個体値チェック", "手持ち登録", "捨てるポケモン", "とじる"};
    private final float dp;
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Listener listener;
    int current = -1; // 今うごいてるもの

    public MenuView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        txt.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        line.setColor(Color.rgb(48, 70, 122));
        line.setStrokeWidth(dp);
    }

    public void setListener(Listener l) { listener = l; }
    public int wantWidth() { return (int) (170 * dp); }
    public int wantHeight() { return (int) (ITEMS.length * 46 * dp); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), rh = 46 * dp;
        bg.setColor(Color.argb(242, 16, 30, 62));
        c.drawRoundRect(new RectF(0, 0, w, getHeight()), 12 * dp, 12 * dp, bg);
        for (int i = 0; i < ITEMS.length; i++) {
            float y = i * rh;
            if (i > 0) c.drawLine(10 * dp, y, w - 10 * dp, y, line);
            boolean on = i == current;
            txt.setTextSize(15 * dp);
            txt.setColor(i == ITEMS.length - 1 ? Color.rgb(255, 140, 150) : on ? Color.rgb(79, 209, 165) : Color.WHITE);
            txt.setTextAlign(Paint.Align.LEFT);
            c.drawText((on ? "● " : "") + ITEMS[i], 16 * dp, y + rh / 2 + 5 * dp, txt);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) { if (listener != null) listener.onPick(-1); return true; }
        if (e.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
            int i = (int) (e.getY() / (46 * dp));
            if (i >= 0 && i < ITEMS.length) listener.onPick(i);
        }
        return true;
    }
}
