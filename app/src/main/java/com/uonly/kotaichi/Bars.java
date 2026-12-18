package com.uonly.kotaichi;

import java.util.ArrayList;
import java.util.List;

/** 評価画面の3本のバーをピクセルの色で読む（Androidの機能はつかってない） */
final class Bars {

    private static final class Row { int y, x0, x1, fill; boolean red; }
    private static final class Band { int y0, y1, x0, x1; List<Integer> fills = new ArrayList<>(); int reds; int rows; }

    // 0=ほか 1=オレンジ 2=赤 3=バーの灰色 4=白
    static int kind(int p) {
        int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        if (r > 190 && g < 150 && b < 150 && r - g > 70 && Math.abs(g - b) < 50) return 2;
        if (r > 200 && g > 105 && g < 205 && b < 125 && r - b > 95 && g - b > 35) return 1;
        if (mx - mn < 16 && mn >= 175 && mx <= 244) return 3;
        if (mn > 244) return 4;
        return 0;
    }

    /** 見つかったら {こうげき, ぼうぎょ, HP}、なければ null。mask は読まない四角 {l,t,r,b} */
    static int[] read(int[] px, int W, int H, int[] mask) {
        List<Row> rows = new ArrayList<>();
        int gapMax = Math.max(3, W / 60);
        int minLen = (int) (W * 0.28), maxLen = (int) (W * 0.80);
        for (int y = (int) (H * 0.50); y < H * 0.97; y += 2) {
            if (mask != null && y >= mask[1] && y <= mask[3]) continue;
            int off = y * W;
            int x = (int) (W * 0.03);
            int xEnd = (int) (W * 0.97);
            while (x < xEnd) {
                int k = kind(px[off + x]);
                if (k == 0 || k == 4) { x++; continue; }
                // バーのはじまり
                int x0 = x, last = x, fillEnd = -1, gap = 0;
                boolean red = false, sawGray = false, bad = false;
                while (x < xEnd) {
                    int kk = kind(px[off + x]);
                    if (kk == 1 || kk == 2) {
                        if (sawGray) { bad = true; }
                        if (kk == 2) red = true;
                        fillEnd = x; last = x; gap = 0;
                    } else if (kk == 3) {
                        sawGray = true; last = x; gap = 0;
                    } else {
                        gap++;
                        if (gap > gapMax) break;
                    }
                    x++;
                }
                int len = last - x0 + 1;
                if (!bad && len >= minLen && len <= maxLen) {
                    Row r = new Row();
                    r.y = y; r.x0 = x0; r.x1 = last;
                    r.fill = fillEnd < 0 ? 0 : fillEnd - x0 + 1;
                    r.red = red;
                    // 灰色だけ／オレンジだけのときは赤い満タン以外うたがう
                    if (sawGray || red) rows.add(r);
                }
                x = Math.max(x, last + 1);
            }
        }
        // 同じ位置の行をまとめて「バー」にする
        List<Band> bands = new ArrayList<>();
        int tol = Math.max(4, W / 80);
        for (Row r : rows) {
            Band hit = null;
            for (Band b : bands)
                if (r.y - b.y1 <= 4 && Math.abs(r.x0 - b.x0) <= tol && Math.abs(r.x1 - b.x1) <= tol) { hit = b; break; }
            if (hit == null) { hit = new Band(); hit.y0 = r.y; hit.x0 = r.x0; hit.x1 = r.x1; bands.add(hit); }
            hit.y1 = r.y; hit.fills.add(r.fill); hit.rows++; if (r.red) hit.reds++;
        }
        List<Band> good = new ArrayList<>();
        for (Band b : bands) if (b.y1 - b.y0 >= H * 0.003 && b.y1 - b.y0 <= H * 0.03) good.add(b);
        // そろってる3本をさがす
        for (int i = 0; i + 2 < good.size(); i++) {
            Band a = good.get(i), b = good.get(i + 1), c = good.get(i + 2);
            if (Math.abs(a.x0 - b.x0) > tol || Math.abs(a.x0 - c.x0) > tol) continue;
            if (Math.abs(a.x1 - b.x1) > tol * 2 || Math.abs(a.x1 - c.x1) > tol * 2) continue;
            int s1 = b.y0 - a.y0, s2 = c.y0 - b.y0;
            if (s1 <= 0 || s2 <= 0 || s1 > H * 0.12 || s2 > H * 0.12) continue;
            double ratio = (double) s1 / s2;
            if (ratio < 0.7 || ratio > 1.4) continue;
            int len = Math.max(a.x1, Math.max(b.x1, c.x1)) - a.x0 + 1;
            return new int[]{iv(a, len), iv(b, len), iv(c, len)};
        }
        return null;
    }

    private static int iv(Band b, int len) {
        List<Integer> f = new ArrayList<>(b.fills);
        f.sort(null);
        int med = f.get(f.size() / 2);
        if (b.reds * 2 >= b.rows) return 15;
        int v = (int) Math.round(med * 15.0 / len);
        return Math.max(0, Math.min(14, v));
    }
}
