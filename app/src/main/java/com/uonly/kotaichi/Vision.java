package com.uonly.kotaichi;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 見た目（色・形）でポケモンをあてる（Androidの機能はつかってない） */
final class Vision {

    static final int F = 304; // 40 + 144 + 120
    static final int GRID = 12;

    private final short[] mon;
    private final byte[] vec;
    private final int n;

    Vision(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(in);
        n = d.readInt();
        mon = new short[n];
        vec = new byte[n * F];
        for (int i = 0; i < n; i++) {
            mon[i] = d.readShort();
            d.readFully(vec, i * F, F);
        }
    }

    static final class Guess {
        final int mon; final double score;
        Guess(int mon, double score) { this.mon = mon; this.score = score; }
    }

    /** allowed の中から似てる順にならべる */
    List<Guess> rank(float[] f, Collection<Integer> allowed) {
        Map<Integer, Double> best = new HashMap<>();
        java.util.Set<Integer> ok = new java.util.HashSet<>(allowed);
        for (int i = 0; i < n; i++) {
            int m = mon[i] & 0x3fff;
            if (!ok.contains(m)) continue;
            double s = score(f, i);
            Double b = best.get(m);
            if (b == null || s < b) best.put(m, s);
        }
        List<Guess> out = new ArrayList<>();
        for (Map.Entry<Integer, Double> e : best.entrySet()) out.add(new Guess(e.getKey(), e.getValue()));
        out.sort((a, b) -> Double.compare(a.score, b.score));
        return out;
    }

    /** そのポケモンの「ふつう／色ちがい／コスチューム」それぞれ一番近い点数（小さいほど近い。ないときは99） */
    double[] variantScores(float[] f, int m) {
        double[] r = {99, 99, 99};
        for (int i = 0; i < n; i++) {
            if ((mon[i] & 0x3fff) != m) continue;
            double s = score(f, i);
            boolean shiny = (mon[i] & 0x8000) != 0, cos = (mon[i] & 0x4000) != 0;
            int k = cos ? 2 : shiny ? 1 : 0;
            if (s < r[k]) r[k] = s;
        }
        return r;
    }

    private double score(float[] f, int ri) {
        int o = ri * F;
        double bc = 0;
        for (int k = 0; k < 40; k++) bc += f[k] * ((vec[o + k] & 255) / 255.0);
        double sd = 0;
        for (int k = 0; k < 144; k++) sd += Math.abs(f[40 + k] - (vec[o + 40 + k] & 255) / 255.0);
        sd /= 144;
        double bb = 0;
        for (int b = 0; b < 3; b++) {
            double s = 0;
            int base = 184 + b * 40;
            for (int k = 0; k < 40; k++) s += f[base + k] * ((vec[o + base + k] & 255) / 255.0);
            bb += 1 - s;
        }
        bb /= 3;
        return (1 - bc) + 0.5 * sd + 2 * bb;
    }

    // ================= 画面からポケモンを切りぬく =================

    /** 背景のくっきり度（スペシャル背景はくっきりした線や模様が多い）。0〜1 */
    static double backgroundSharpness(int[] px, int W, int H, int[] mask) {
        int sc = Math.max(1, Math.round(W / 270f));
        int w = W / sc, y0 = (int) (H * 0.06f) / sc, y1 = (int) (H * 0.32f) / sc, h = y1 - y0;
        int[][] ch = new int[3][w * h];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int r = 0, g = 0, b = 0;
            for (int dy = 0; dy < sc; dy++) for (int dx = 0; dx < sc; dx++) {
                int p = px[((y0 + j) * sc + dy) * W + i * sc + dx];
                r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
            }
            int a = sc * sc;
            ch[0][j * w + i] = r / a; ch[1][j * w + i] = g / a; ch[2][j * w + i] = b / a;
        }
        int edge = 0, tot = 0;
        for (int j = 1; j < h - 1; j++) for (int i = 1; i < w - 1; i++) {
            float yr = (float) (y0 + j) * sc / H, xr = (float) i / w;
            if (yr > 0.20f && xr > 0.3f && xr < 0.7f) continue;      // ポケモンのところ
            if (yr < 0.17f && xr > 0.82f) continue;                   // ☆とカメラ
            if (yr < 0.10f && xr > 0.3f && xr < 0.7f) continue;      // CPの文字
            int X = i * sc, Y = (y0 + j) * sc;
            if (mask != null && X >= mask[0] && X <= mask[2] && Y >= mask[1] && Y <= mask[3]) continue;
            double gmax = 0;
            for (int c = 0; c < 3; c++) {
                int[] a = ch[c];
                double gx = (a[(j - 1) * w + i + 1] + 2 * a[j * w + i + 1] + a[(j + 1) * w + i + 1]) - (a[(j - 1) * w + i - 1] + 2 * a[j * w + i - 1] + a[(j + 1) * w + i - 1]);
                double gy = (a[(j + 1) * w + i - 1] + 2 * a[(j + 1) * w + i] + a[(j + 1) * w + i + 1]) - (a[(j - 1) * w + i - 1] + 2 * a[(j - 1) * w + i] + a[(j - 1) * w + i + 1]);
                gmax = Math.max(gmax, Math.hypot(gx, gy));
            }
            tot++;
            if (gmax > 60) edge++;
        }
        return tot == 0 ? 0 : (double) edge / tot;
    }

    /** 名前の白いカードの上のはし。見つからなければ -1 */
    static int cardTop(int[] px, int W, int H) {
        for (int y = (int) (H * 0.25); y < H * 0.75; y += 2) {
            int cnt = 0, tot = 0;
            for (int x = (int) (W * 0.04); x < W * 0.96; x += 4) {
                int p = px[y * W + x];
                int l = (((p >> 16) & 255) * 3 + ((p >> 8) & 255) * 6 + (p & 255)) / 10;
                if (l > 235) cnt++;
                tot++;
            }
            if (cnt > tot * 0.85) return y;
        }
        return -1;
    }

    /** y0〜y1 のあいだのポケモンの特徴。見つからなければ null */
    static float[] feature(int[] px, int W, int H, int y0, int y1) {
        int sc = Math.max(1, Math.round(W / 270f));
        int w = W / sc, h = (y1 - y0) / sc;
        if (h < 20 || w < 50) return null;
        int[][] ch = new int[3][w * h];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int r = 0, g = 0, b = 0;
            for (int dy = 0; dy < sc; dy++) {
                int row = (y0 + j * sc + dy) * W + i * sc;
                for (int dx = 0; dx < sc; dx++) {
                    int p = px[row + dx];
                    r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
                }
            }
            int a = sc * sc;
            ch[0][j * w + i] = r / a; ch[1][j * w + i] = g / a; ch[2][j * w + i] = b / a;
        }
        // ふちを見つける（ぼやけた背景はふちが弱い）
        boolean[] edge = new boolean[w * h];
        boolean[] hor = new boolean[w * h]; // 横にまっすぐなふち（ほかのアプリの四角いパネルさがし用）
        int xa = (int) (w * 0.12), xb = (int) (w * 0.88);
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            double gmax = 0, gyMax = 0, gxMax = 0;
            for (int c = 0; c < 3; c++) {
                int[] a = ch[c];
                double gx = (at(a, w, h, i + 1, j - 1) + 2 * at(a, w, h, i + 1, j) + at(a, w, h, i + 1, j + 1))
                        - (at(a, w, h, i - 1, j - 1) + 2 * at(a, w, h, i - 1, j) + at(a, w, h, i - 1, j + 1));
                double gy = (at(a, w, h, i - 1, j + 1) + 2 * at(a, w, h, i, j + 1) + at(a, w, h, i + 1, j + 1))
                        - (at(a, w, h, i - 1, j - 1) + 2 * at(a, w, h, i, j - 1) + at(a, w, h, i + 1, j - 1));
                gmax = Math.max(gmax, Math.hypot(gx, gy));
                gyMax = Math.max(gyMax, Math.abs(gy)); gxMax = Math.max(gxMax, Math.abs(gx));
            }
            if (i >= xa && i < xb) edge[j * w + i] = gmax > 60;
            hor[j * w + i] = gyMax > 60 && gyMax > 2 * gxMax;
        }
        boolean[] blocked = rects(hor, w, h);
        for (int p = 0; p < w * h; p++) if (blocked[p]) edge[p] = false;
        boolean[] m = edge;
        m = dilate(m, w, h, 2); m = dilate(m, w, h, 2);
        m = erode(m, w, h, 2); m = erode(m, w, h, 2);
        m = fillHoles(m, w, h);
        m = erode(m, w, h, 2); m = dilate(m, w, h, 2);
        for (int p = 0; p < w * h; p++) if (blocked[p]) m[p] = false;
        // まん中にあるいちばん大きいかたまり
        int[] lab = new int[w * h];
        int nl = 0, bestL = -1, bestA = 0;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int s = 0; s < w * h; s++) {
            if (!m[s] || lab[s] != 0) continue;
            nl++;
            int area = 0, minx = w, maxx = 0;
            lab[s] = nl; q.add(s);
            while (!q.isEmpty()) {
                int p = q.poll(); area++;
                int x = p % w, y = p / w;
                minx = Math.min(minx, x); maxx = Math.max(maxx, x);
                if (x > 0 && m[p - 1] && lab[p - 1] == 0) { lab[p - 1] = nl; q.add(p - 1); }
                if (x < w - 1 && m[p + 1] && lab[p + 1] == 0) { lab[p + 1] = nl; q.add(p + 1); }
                if (y > 0 && m[p - w] && lab[p - w] == 0) { lab[p - w] = nl; q.add(p - w); }
                if (y < h - 1 && m[p + w] && lab[p + w] == 0) { lab[p + w] = nl; q.add(p + w); }
            }
            double cx = (minx + maxx + 1) / 2.0;
            if (cx < w * 0.25 || cx > w * 0.75) continue;
            if (area > bestA) { bestA = area; bestL = nl; }
        }
        if (bestL < 0 || bestA < 40) return null;
        int minx = w, maxx = -1, miny = h, maxy = -1;
        for (int p = 0; p < w * h; p++) if (lab[p] == bestL) {
            int x = p % w, y = p / w;
            minx = Math.min(minx, x); maxx = Math.max(maxx, x); miny = Math.min(miny, y); maxy = Math.max(maxy, y);
        }
        float[] f = new float[F];
        // 色（ぜんぶ）
        double[] hAll = new double[40];
        double[][] hB = new double[3][40];
        int bh = maxy - miny + 1;
        for (int p = 0; p < w * h; p++) {
            if (lab[p] != bestL) continue;
            int bin = bin(ch[0][p], ch[1][p], ch[2][p]);
            hAll[bin]++;
            int y = p / w;
            for (int k = 0; k < 3; k++) {
                int a = miny + bh * k / 3, b = miny + bh * (k + 1) / 3;
                if (y >= a && y < b) hB[k][bin]++;
            }
        }
        putSqrt(f, 0, hAll);
        for (int k = 0; k < 3; k++) putSqrt(f, 184 + k * 40, hB[k]);
        // 形
        int bw = maxx - minx + 1, s = Math.max(bw, bh);
        int oy = s - bh, ox = (s - bw) / 2;
        double[] sq = new double[s * s];
        for (int y = miny; y <= maxy; y++) for (int x = minx; x <= maxx; x++)
            if (lab[y * w + x] == bestL) sq[(y - miny + oy) * s + (x - minx + ox)] = 1;
        double[] g = boxResize(sq, s, GRID);
        for (int k = 0; k < GRID * GRID; k++) f[40 + k] = (float) g[k];
        return f;
    }

    /** 上と下が同じ長さのまっすぐな横線＝四角いパネル。その中を true にする */
    private static boolean[] rects(boolean[] hor, int w, int h) {
        java.util.List<int[]> runs = new java.util.ArrayList<>();
        int minLen = (int) (w * 0.15);
        for (int j = 0; j < h; j++) {
            int i = 0;
            while (i < w) {
                if (!hor[j * w + i]) { i++; continue; }
                int s = i;
                while (i < w && (hor[j * w + i] || (i + 1 < w && hor[j * w + i + 1]))) i++;
                if (i - s >= minLen) runs.add(new int[]{j, s, i - 1});
            }
        }
        boolean[] out = new boolean[w * h];
        for (int a = 0; a < runs.size(); a++) for (int b = a + 1; b < runs.size(); b++) {
            int[] A = runs.get(a), B = runs.get(b);
            int dy = B[0] - A[0];
            if (dy < 4 || dy > h * 0.4) continue;
            if (Math.abs(A[1] - B[1]) > 3 || Math.abs(A[2] - B[2]) > 3) continue;
            int x0 = Math.max(0, Math.min(A[1], B[1]) - 2), x1 = Math.min(w - 1, Math.max(A[2], B[2]) + 2);
            int y0 = Math.max(0, A[0] - 2), y1 = Math.min(h - 1, B[0] + 2);
            for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) out[y * w + x] = true;
        }
        return out;
    }

    private static int at(int[] a, int w, int h, int x, int y) {
        x = Math.max(0, Math.min(w - 1, x)); y = Math.max(0, Math.min(h - 1, y));
        return a[y * w + x];
    }

    private static void putSqrt(float[] f, int off, double[] hist) {
        double sum = 0;
        for (double v : hist) sum += v;
        if (sum <= 0) return;
        for (int k = 0; k < 40; k++) f[off + k] = (float) Math.sqrt(hist[k] / sum);
    }

    static int bin(int R, int G, int B) {
        double r = R / 255.0, g = G / 255.0, b = B / 255.0;
        double mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), d = mx - mn;
        double s = mx > 0 ? d / mx : 0;
        if (s < 0.22 || mx < 0.22) return Math.max(0, Math.min(3, (int) (mx * 4)));
        double hh;
        if (mx == r) hh = ((g - b) / d) % 6; else if (mx == g) hh = (b - r) / d + 2; else hh = (r - g) / d + 4;
        if (hh < 0) hh += 6;
        hh /= 6;
        int hb = Math.max(0, Math.min(17, (int) (hh * 18)));
        return 4 + hb * 2 + (s > 0.55 ? 1 : 0);
    }

    private static boolean[] dilate(boolean[] m, int w, int h, int r) {
        boolean[] t = new boolean[w * h], o = new boolean[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean v = false;
            for (int k = -r; k <= r && !v; k++) { int xx = x + k; if (xx >= 0 && xx < w && m[y * w + xx]) v = true; }
            t[y * w + x] = v;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean v = false;
            for (int k = -r; k <= r && !v; k++) { int yy = y + k; if (yy >= 0 && yy < h && t[yy * w + x]) v = true; }
            o[y * w + x] = v;
        }
        return o;
    }

    private static boolean[] erode(boolean[] m, int w, int h, int r) {
        boolean[] inv = new boolean[w * h];
        for (int i = 0; i < inv.length; i++) inv[i] = !m[i];
        boolean[] d = dilate(inv, w, h, r);
        for (int i = 0; i < d.length; i++) d[i] = !d[i];
        return d;
    }

    private static boolean[] fillHoles(boolean[] m, int w, int h) {
        boolean[] out = new boolean[w * h];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int x = 0; x < w; x++) { push(m, out, q, x); push(m, out, q, (h - 1) * w + x); }
        for (int y = 0; y < h; y++) { push(m, out, q, y * w); push(m, out, q, y * w + w - 1); }
        while (!q.isEmpty()) {
            int p = q.poll(); int x = p % w, y = p / w;
            if (x > 0) push(m, out, q, p - 1);
            if (x < w - 1) push(m, out, q, p + 1);
            if (y > 0) push(m, out, q, p - w);
            if (y < h - 1) push(m, out, q, p + w);
        }
        boolean[] r = new boolean[w * h];
        for (int i = 0; i < r.length; i++) r[i] = !out[i];
        return r;
    }

    private static void push(boolean[] m, boolean[] seen, ArrayDeque<Integer> q, int p) {
        if (!m[p] && !seen[p]) { seen[p] = true; q.add(p); }
    }

    /** 面積平均で s×s → g×g */
    private static double[] boxResize(double[] a, int s, int g) {
        double[] tmp = new double[g * s];
        for (int y = 0; y < s; y++) for (int j = 0; j < g; j++) tmp[y * g + j] = span(a, y * s, 1, s, g, j);
        double[] out = new double[g * g];
        for (int i = 0; i < g; i++) for (int j = 0; j < g; j++) out[i * g + j] = span(tmp, j, g, s, g, i);
        return out;
    }

    private static double span(double[] a, int off, int step, int s, int g, int j) {
        double x0 = (double) j * s / g, x1 = (double) (j + 1) * s / g, sum = 0;
        for (int k = (int) Math.floor(x0); k < Math.ceil(x1) && k < s; k++) {
            double lo = Math.max(x0, k), hi = Math.min(x1, k + 1);
            if (hi > lo) sum += a[off + k * step] * (hi - lo);
        }
        return sum / (x1 - x0);
    }
}
