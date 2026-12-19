package com.uonly.kotaichi;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 読んだ文字からCP・HP・名前をとりだす（Androidの機能はつかってない） */
final class Parser {

    static final class Line {
        final String text; final int l, t, r, b;
        Line(String text, int l, int t, int r, int b) { this.text = text; this.l = l; this.t = t; this.r = r; this.b = b; }
        int cy() { return (t + b) / 2; }
        int cx() { return (l + r) / 2; }
        int hgt() { return b - t; }
    }

    static final class Reading {
        int cp = -1, hp = -1, cpBottom = -1;
        List<Integer> mons = new ArrayList<>();
        String rawName = "";
        boolean nameExact = false, lucky = false;
        String nameText = null;
        List<String> cpFrags = new ArrayList<>();
        int[] nameRect = null;
        boolean ok() { return cp > 0 && hp > 0; }
    }

    private static final Pattern HP_RE = Pattern.compile("(\\d{1,3})/(\\d{1,3})H?P?");

    static Reading parse(List<Line> lines, int W, int H, Calc calc) {
        Reading R = new Reading();
        // ---- CP（画面の上のほう）。ポケモンにかくれて一部しか読めないときは「かけら」をとっておく ----
        int bestH = 0;
        for (Line ln : lines) {
            if (ln.cy() > H * 0.24) continue;
            String t = Normalizer.normalize(ln.text, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
            int k = t.replace(" ", "").indexOf("CP") >= 0 ? t.indexOf("C") : -1;
            if (k < 0) continue;
            int p = t.indexOf('P', k);
            if (p < 0) continue;
            List<String> fr = frags(t.substring(p + 1));
            if (fr.isEmpty()) continue;
            if (ln.hgt() <= bestH) continue;
            bestH = ln.hgt();
            R.cpBottom = ln.b;
            if (fr.size() == 1 && fr.get(0).length() >= 2 && fr.get(0).length() <= 4) { R.cp = Integer.parseInt(fr.get(0)); R.cpFrags = fr; }
            else { R.cp = -1; R.cpFrags = fr; }
        }
        if (R.cp < 0 && R.cpFrags.isEmpty()) { // 「CP」が読めなくて数字だけのとき
            List<Line> parts = new ArrayList<>();
            for (Line ln : lines) {
                if (ln.cy() > H * 0.20 || ln.cy() < H * 0.035 || ln.cx() < W * 0.2 || ln.cx() > W * 0.8) continue;
                if (ln.hgt() < H * 0.012) continue;
                String t = up(ln.text).replaceFirst("^C?P?", "");
                if (!t.matches("[0-9OILSBZ|]{1,4}")) continue;
                parts.add(ln);
            }
            parts.sort((x, y) -> Integer.compare(x.l, y.l));
            List<String> fr = new ArrayList<>();
            for (Line ln : parts) {
                String raw = Normalizer.normalize(ln.text, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT).trim().replaceFirst("^C?\\s*P?", "");
                fr.addAll(frags(raw));
            }
            if (fr.size() > 1 || parts.size() > 1) { int tot = 0; for (String s : fr) tot += s.length(); if (tot > 4) fr.clear(); }
            if (fr.size() == 1 && fr.get(0).length() >= 2) { R.cp = Integer.parseInt(fr.get(0)); R.cpFrags = fr; }
            else R.cpFrags = fr;
            for (Line ln : parts) R.cpBottom = Math.max(R.cpBottom, ln.b);
        }
        // ---- HP ----
        int hpY = -1;
        for (Line ln : lines) {
            if (ln.cy() < H * 0.28 || ln.cy() > H * 0.72) continue;
            String t = up(ln.text).replace("Ｈ", "H");
            Matcher m = HP_RE.matcher(t);
            if (m.find() && (t.contains("HP") || t.contains("H") || t.matches(".*\\d+/\\d+.*"))) {
                int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
                if (b >= 10 && b <= 999 && a <= b) {
                    if (R.hp < 0 || t.contains("HP")) { R.hp = b; hpY = ln.cy(); }
                }
            }
        }
        for (Line ln : lines) if (ln.text.contains("キラ")) R.lucky = true;
        // ---- 名前の場所（ニックネームでも。名前を変えるときタップする）----
        if (hpY > 0) {
            int bestHg = 0;
            for (Line ln : lines) {
                if (ln.cy() >= hpY || ln.cy() < hpY - H * 0.10) continue;
                if (ln.text.trim().isEmpty() || ln.text.matches(".*\\d+\\s*/\\s*\\d+.*")) continue;
                if (ln.hgt() > bestHg) { bestHg = ln.hgt(); R.nameText = ln.text.trim(); R.nameRect = new int[]{ln.l, ln.t, ln.r, ln.b}; }
            }
        }
        // ---- 名前（HPのすぐ上の大きい文字）----
        int bestScore = Integer.MAX_VALUE;
        for (Line ln : lines) {
            if (ln.cy() < H * 0.26 || ln.cy() > H * 0.66) continue;
            if (hpY > 0 && (ln.cy() > hpY || ln.cy() < hpY - H * 0.12)) continue;
            String raw = nameNorm(ln.text);
            // うしろについた「ML46位」とかを切る
            java.util.regex.Matcher tg = java.util.regex.Pattern.compile("[A-Za-z0-9].*$").matcher(raw);
            if (tg.find() && tg.start() >= 2) raw = raw.substring(0, tg.start());
            if (raw.length() < 2 || raw.matches(".*\\d.*")) continue;
            List<Integer> hit = calc.byName.get(raw);
            int score;
            List<Integer> found = null;
            if (hit != null) { found = hit; score = 0; }
            else {
                // 1文字くらいのまちがいはゆるす
                int bestD = 99; String bestN = null; boolean tie = false;
                for (String n : calc.byName.keySet()) {
                    if (Math.abs(n.length() - raw.length()) > 2) continue;
                    int lim = n.length() >= 6 ? 2 : (n.length() >= 3 ? 1 : 0);
                    int dd = dist(n, raw);
                    if (dd <= lim) {
                        if (dd < bestD) { bestD = dd; bestN = n; tie = false; }
                        else if (dd == bestD) tie = true;
                    }
                }
                if (bestN != null && !tie) { found = calc.byName.get(bestN); score = bestD; }
                else {
                    // 「ヤンチャムML46位」みたいに、ポケモンの名前のうしろに何かついてる
                    String pre = null;
                    for (String n : calc.byName.keySet())
                        if (n.length() >= 2 && raw.startsWith(n) && (pre == null || n.length() > pre.length())) pre = n;
                    if (pre != null) { found = calc.byName.get(pre); score = 0; }
                    else score = 99;
                }
            }
            if (found != null && score < bestScore) { bestScore = score; R.mons = new ArrayList<>(found); R.rawName = raw; R.nameExact = score == 0; }
        }
        return R;
    }

    static String up(String s) {
        s = Normalizer.normalize(s, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
        return s.replaceAll("\\s", "");
    }

    /** 数字のかたまりに分ける。"4 56" → [4, 56] */
    static List<String> frags(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        int junk = 0;
        for (int i = 0; i < s.length(); i++) {
            char d = dig(s.charAt(i));
            if (d != 0) { b.append(d); junk = 0; continue; }
            if (b.length() > 0) { out.add(b.toString()); b.setLength(0); }
            if (s.charAt(i) != ' ' && ++junk > 3) break;
        }
        if (b.length() > 0) out.add(b.toString());
        int total = 0;
        for (String f : out) total += f.length();
        if (total > 4) return new ArrayList<>();
        return out;
    }

    private static char dig(char c) {
        if (c >= '0' && c <= '9') return c;
        if (c == 'O' || c == 'D' || c == 'Q') return '0';
        if (c == 'I' || c == 'L' || c == '|' || c == '!') return '1';
        if (c == 'S') return '5';
        if (c == 'B') return '8';
        if (c == 'Z') return '2';
        if (c == 'G') return '6';
        return 0;
    }

    /** CPの数字がかけらと合うか（かけらが順番に入ってる） */
    static boolean fits(int cp, List<String> fr) {
        String s = String.valueOf(cp);
        int pos = 0, total = 0;
        for (String f : fr) {
            int k = s.indexOf(f, pos);
            if (k < 0) return false;
            pos = k + f.length(); total += f.length();
        }
        return total < s.length() || fr.size() == 1 && total == s.length();
    }

    /** 先頭から数字っぽいところを読む（O→0 とか） */
    static int digits(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 5; i++) {
            char c = s.charAt(i);
            char d;
            if (c >= '0' && c <= '9') d = c;
            else if (c == 'O' || c == 'D' || c == 'Q') d = '0';
            else if (c == 'I' || c == 'L' || c == '|' || c == '!') d = '1';
            else if (c == 'S') d = '5';
            else if (c == 'B') d = '8';
            else if (c == 'Z') d = '2';
            else if (c == 'G') d = '6';
            else if (b.length() == 0 && (c == ':' || c == '.' || c == '-')) continue;
            else break;
            b.append(d);
        }
        if (b.length() == 0) return -1;
        return Integer.parseInt(b.toString());
    }

    private static final String KANJI = "一力二口工卜夕八ヘ千";
    private static final String KATA  = "ーカニロエトタハヘチ";

    static String nameNorm(String s) {
        s = Kana.norm(s);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int k = KANJI.indexOf(c);
            if (k >= 0) c = KATA.charAt(k);
            if (c == '-' || c == '—' || c == '―' || c == '‐' || c == '~' || c == 'ｰ') c = 'ー';
            if (c == '・' || c == '.' || c == ',' || c == '「' || c == '」') continue;
            b.append(c);
        }
        return b.toString();
    }

    static int dist(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + c);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
