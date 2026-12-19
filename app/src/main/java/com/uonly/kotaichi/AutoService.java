package com.uonly.kotaichi;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.List;

/** タップ・スワイプ・名前の入力をするやつ（ユーザーが設定でオンにしたときだけ動く） */
public class AutoService extends AccessibilityService {

    public static volatile AutoService inst;

    @Override protected void onServiceConnected() { inst = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public boolean onUnbind(android.content.Intent i) { inst = null; return super.onUnbind(i); }

    public void back() { performGlobalAction(GLOBAL_ACTION_BACK); }

    public void tap(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo(x + 1, y + 1);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 70)).build(), null, null);
    }

    public void swipe(float x1, float y1, float x2, float y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    /** 今ひらいてる入力らんに文字を入れて決定する。結果を文字でかえす（OK… ならできた） */
    public String typeAndOk(String text) {
        AccessibilityNodeInfo edit = findEditable();
        if (edit == null) return "入力らんが見つからない";
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        if (!ok) {
            // 文字を入れれないとき：はりつけでためす
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("name", text));
            Bundle sel = new Bundle();
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, edit.getText() == null ? 0 : edit.getText().length());
            edit.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
            ok = edit.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            if (!ok) return "文字を入れれない";
        }
        AccessibilityNodeInfo okBtn = findButton(new String[]{"OK", "ＯＫ", "完了", "決定", "Done", "確定"});
        if (okBtn != null) { okBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK); return "OK(ボタン)"; }
        if (Build.VERSION.SDK_INT >= 30) {
            edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            return "OK(決定キー)";
        }
        return "OK(決定はおしてない)";
    }

    private AccessibilityNodeInfo findEditable() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (f != null && f.isEditable()) return f;
            AccessibilityNodeInfo e = search(root, null);
            if (e != null) return e;
        }
        List<AccessibilityWindowInfo> ws = getWindows();
        if (ws != null) for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null) continue;
            AccessibilityNodeInfo e = search(r, null);
            if (e != null) return e;
        }
        return null;
    }

    private AccessibilityNodeInfo findButton(String[] labels) {
        List<AccessibilityWindowInfo> ws = getWindows();
        if (ws == null) return null;
        for (AccessibilityWindowInfo w : ws) {
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null) continue;
            AccessibilityNodeInfo b = search(r, labels);
            if (b != null) return b;
        }
        return null;
    }

    /** labels が null なら入力らん、あればそのボタンをさがす */
    private AccessibilityNodeInfo search(AccessibilityNodeInfo root, String[] labels) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int guard = 0;
        while (!q.isEmpty() && guard++ < 600) {
            AccessibilityNodeInfo n = q.poll();
            if (labels == null) {
                if (n.isEditable()) return n;
            } else if (n.isClickable() && n.getText() != null) {
                String t = n.getText().toString().trim();
                for (String l : labels) if (t.equalsIgnoreCase(l)) return n;
            }
            for (int i = 0; i < n.getChildCount(); i++) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) q.add(c);
            }
        }
        return null;
    }
}
