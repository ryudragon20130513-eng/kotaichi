package com.uonly.kotaichi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 個体値・CP・PvPランクの計算（Androidの機能はつかってない） */
public final class Calc {

    public static final int[] CAPS = {1500, 2500, 500, 100000};
    public static final String[] LEAGUE = {"SL", "HL", "LC", "ML"};

    public static final class Mon {
        public final String name, form;
        public final int atk, def, hp, dex;
        public final int[] kids;
        Mon(String name, String form, int atk, int def, int hp, int dex, int[] kids) {
            this.name = name; this.form = form; this.atk = atk; this.def = def; this.hp = hp; this.dex = dex; this.kids = kids;
        }
        public String full() { return form.isEmpty() ? name : name + " " + form; }
    }

    public static final class Result {
        public int rank, total, cp, lvIdx, hpStat;
        public double pct, atkStat, defStat;
        public double lv() { return 1 + lvIdx / 2.0; }
    }

    public static final class Cand {
        public final int mon, a, d, h, lvIdx;
        Cand(int mon, int a, int d, int h, int lvIdx) { this.mon = mon; this.a = a; this.d = d; this.h = h; this.lvIdx = lvIdx; }
        public double lv() { return 1 + lvIdx / 2.0; }
    }

    public final Mon[] mons;
    private boolean[] hasParent;
    private int[] parent;
    public final double[] cpm;
    /** 名前(カタカナ) → 番号たち */
    public final Map<String, List<Integer>> byName = new HashMap<>();

    public Calc(String dataJson, String cpmJson) {
        Object d = Json.parse(dataJson);
        List<?> rows = (List<?>) d;
        mons = new Mon[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            List<?> r = (List<?>) rows.get(i);
            List<?> k = (List<?>) r.get(6);
            int[] kids = new int[k.size()];
            for (int j = 0; j < kids.length; j++) kids[j] = ((Number) k.get(j)).intValue();
            mons[i] = new Mon((String) r.get(0), (String) r.get(1), num(r.get(2)), num(r.get(3)), num(r.get(4)), num(r.get(5)), kids);
            byName.computeIfAbsent(Kana.norm(mons[i].name), x -> new ArrayList<>()).add(i);
        }
        hasParent = new boolean[mons.length];
        parent = new int[mons.length];
        java.util.Arrays.fill(parent, -1);
        for (int i = 0; i < mons.length; i++) for (int k : mons[i].kids) { hasParent[k] = true; if (parent[k] < 0) parent[k] = i; }
        List<?> c = (List<?>) Json.parse(cpmJson);
        cpm = new double[c.size()];
        for (int i = 0; i < cpm.length; i++) cpm[i] = ((Number) c.get(i)).doubleValue();
    }

    private static int num(Object o) { return ((Number) o).intValue(); }

    public int cp(Mon m, int a, int d, int h, int idx) {
        double c = cpm[idx];
        return Math.max(10, (int) Math.floor((m.atk + a) * Math.sqrt(m.def + d) * Math.sqrt(m.hp + h) * c * c / 10.0));
    }

    public int hp(Mon m, int h, int idx) {
        return Math.max(10, (int) Math.floor((m.hp + h) * cpm[idx]));
    }

    private int bestIdx(Mon m, int a, int d, int h, int cap, int maxIdx) {
        if (cp(m, a, d, h, 0) > cap) return -1;
        if (cp(m, a, d, h, maxIdx) <= cap) return maxIdx;
        int lo = 0, hi = maxIdx;
        while (hi - lo > 1) {
            int mid = (lo + hi) >> 1;
            if (cp(m, a, d, h, mid) <= cap) lo = mid; else hi = mid;
        }
        return lo;
    }

    private double sp(Mon m, int a, int d, int h, int idx) {
        double c = cpm[idx];
        return (double) (m.atk + a) * (m.def + d) * hp(m, h, idx) * (c * c);
    }

    private static final class Table {
        int[] rank = new int[4096];   // 0 = 出れない
        int[] idx = new int[4096];
        double[] sp = new double[4096];
        double max; int total;
    }

    private final Map<String, Table> cache = new HashMap<>();

    private synchronized Table table(int mi, int cap, int maxIdx, int floor) {
        String key = mi + "|" + cap + "|" + maxIdx + "|" + floor;
        Table t = cache.get(key);
        if (t != null) return t;
        if (cache.size() > 300) cache.clear();
        Mon m = mons[mi];
        t = new Table();
        List<Integer> ok = new ArrayList<>();
        for (int a = floor; a < 16; a++) for (int d = floor; d < 16; d++) for (int h = floor; h < 16; h++) {
            int k = a * 256 + d * 16 + h;
            int i = bestIdx(m, a, d, h, cap, maxIdx);
            if (i < 0) continue;
            t.idx[k] = i; t.sp[k] = sp(m, a, d, h, i); ok.add(k);
        }
        final Table tt = t;
        Integer[] arr = ok.toArray(new Integer[0]);
        Arrays.sort(arr, (x, y) -> Double.compare(tt.sp[y], tt.sp[x]));
        int rank = 0; double prev = -1;
        for (int n = 0; n < arr.length; n++) {
            double s = t.sp[arr[n]];
            if (s != prev) { rank = n + 1; prev = s; }
            t.rank[arr[n]] = rank;
        }
        t.total = arr.length;
        t.max = arr.length > 0 ? t.sp[arr[0]] : 0;
        cache.put(key, t);
        return t;
    }

    /** そのリーグでのランク。出れないときは null */
    public Result eval(int mi, int a, int d, int h, int league, int maxIdx, int floor) {
        if (a < floor || d < floor || h < floor) floor = 0;
        Table t = table(mi, CAPS[league], maxIdx, floor);
        int k = a * 256 + d * 16 + h;
        if (t.rank[k] == 0) return null;
        Mon m = mons[mi];
        Result r = new Result();
        r.rank = t.rank[k]; r.total = t.total; r.lvIdx = t.idx[k];
        r.cp = cp(m, a, d, h, r.lvIdx);
        r.pct = t.sp[k] / t.max * 100;
        double c = cpm[r.lvIdx];
        r.atkStat = (m.atk + a) * c; r.defStat = (m.def + d) * c; r.hpStat = hp(m, h, r.lvIdx);
        return r;
    }

    /** そのリーグで使う意味があるか。
     *  進化前でCP上限まで届かないやつは、そのリーグでは進化させて使うから数えない（サルノリのSLとか） */
    public boolean useful(int mi, int a, int d, int h, int league, int maxIdx) {
        int top = cp(mons[mi], a, d, h, maxIdx);
        boolean last = mons[mi].kids.length == 0; // 最終進化（これ以上進化しない）
        switch (league) {
            case 0: return top > 500 && (last || top >= 1350);
            case 1: return top > 1500 && (last || top >= 2250);
            case 2: return !last && !hasParent[mi];   // リトルは進化前だけ
            default: return last && top > 2500;       // マスターは最終進化だけ
        }
    }

    /** そのリーグの1位の個体値 {a, d, h, Lvの番号}。出れないときは null */
    public int[] rank1(int mi, int league, int maxIdx) {
        Table t = table(mi, CAPS[league], maxIdx, 0);
        int best = -1;
        for (int k = 0; k < 4096; k++) if (t.rank[k] == 1) { best = k; break; }
        if (best < 0) return null;
        return new int[]{best / 256, (best / 16) % 16, best % 16, t.idx[best]};
    }

    /** 進化前もふくめた一家ぜんぶ（いちばん最初の進化前から） */
    public List<Integer> wholeFamily(int mi) {
        int r = mi, guard = 0;
        while (parent[r] >= 0 && guard++ < 5) r = parent[r];
        return family(r);
    }

    /** 自分と進化先ぜんぶ */
    public List<Integer> family(int mi) {
        List<Integer> out = new ArrayList<>();
        out.add(mi);
        for (int i = 0; i < out.size(); i++)
            for (int k : mons[out.get(i)].kids) if (!out.contains(k)) out.add(k);
        return out;
    }

    /** CPとHPから個体値の候補をさがす。hp<=0 ならHPは見ない */
    public List<Cand> search(int mi, int cpv, int hpv, int maxIdx) {
        List<Cand> res = new ArrayList<>();
        Mon m = mons[mi];
        for (int i = 0; i <= maxIdx; i++) {
            for (int h = 0; h < 16; h++) {
                if (hpv > 0 && hp(m, h, i) != hpv) continue;
                for (int a = 0; a < 16; a++) for (int d = 0; d < 16; d++)
                    if (cp(m, a, d, h, i) == cpv) res.add(new Cand(mi, a, d, h, i));
            }
        }
        return res;
    }

    /** そのCPとHPになれるポケモンぜんぶ */
    public List<Integer> feasible(int cpv, int hpv, int maxIdx) {
        List<Integer> out = new ArrayList<>();
        for (int mi = 0; mi < mons.length; mi++) {
            Mon m = mons[mi];
            boolean ok = false;
            for (int i = 0; i <= maxIdx && !ok; i++) {
                for (int h = 0; h < 16 && !ok; h++) {
                    if (hp(m, h, i) != hpv) continue;
                    if (cp(m, 0, 0, h, i) > cpv || cp(m, 15, 15, h, i) < cpv) continue;
                    for (int a = 0; a < 16 && !ok; a++) for (int d = 0; d < 16; d++)
                        if (cp(m, a, d, h, i) == cpv) { ok = true; break; }
                }
            }
            if (ok) out.add(mi);
        }
        return out;
    }

    /** そのHPになれるポケモンぜんぶ（CPが読めないとき用） */
    public List<Integer> feasibleHp(int hpv, int maxIdx) {
        List<Integer> out = new ArrayList<>();
        for (int mi = 0; mi < mons.length; mi++) {
            boolean ok = false;
            for (int i = 0; i <= maxIdx && !ok; i++)
                for (int h = 0; h < 16; h++) if (hp(mons[mi], h, i) == hpv) { ok = true; break; }
            if (ok) out.add(mi);
        }
        return out;
    }

    /** そのHPのときありえるCPぜんぶ */
    public java.util.TreeSet<Integer> cpsFor(int mi, int hpv, int maxIdx) {
        java.util.TreeSet<Integer> s = new java.util.TreeSet<>();
        Mon m = mons[mi];
        for (int i = 0; i <= maxIdx; i++) for (int h = 0; h < 16; h++) {
            if (hp(m, h, i) != hpv) continue;
            for (int a = 0; a < 16; a++) for (int d = 0; d < 16; d++) s.add(cp(m, a, d, h, i));
        }
        return s;
    }

    /** CPと個体値からLvをさがす（評価画面用）。見つからなければ -1 */
    public int levelFor(int mi, int a, int d, int h, int cpv, int hpv) {
        Mon m = mons[mi];
        for (int i = 0; i < cpm.length; i++)
            if (cp(m, a, d, h, i) == cpv && (hpv <= 0 || hp(m, h, i) == hpv)) return i;
        return -1;
    }
}
