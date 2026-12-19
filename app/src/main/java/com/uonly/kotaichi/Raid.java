package com.uonly.kotaichi;

import java.util.ArrayList;
import java.util.List;

/** レイドで手持ちから強い順にならべる（Androidの機能はつかってない） */
final class Raid {

    // ★1, ★3, ★5, メガ のボスの強さ（レベルの倍率）
    static final String[] TIER = {"★1", "★3", "★5", "メガ"};
    static final double[] TIER_CPM = {0.5974, 0.73, 0.79, 0.79};

    static final class Pick {
        Box.Entry e; int fast, charged; double dps, tdo, score;
    }

    /** 自分のポケモンのステータス（個体値がわからないときは、CPとHPから出したまん中くらいの候補） */
    static double[] stats(Calc calc, Box.Entry e) {
        Calc.Mon m = calc.mons[e.mon];
        int a = e.a, d = e.d, h = e.h, lv = e.lvIdx;
        if (a < 0 || lv < 0) {
            List<Calc.Cand> cs = calc.search(e.mon, e.cp, e.hp, 100);
            if (!cs.isEmpty()) { Calc.Cand c = cs.get(cs.size() / 2); a = c.a; d = c.d; h = c.h; lv = c.lvIdx; }
            else { a = d = h = 10; lv = 38; }
        }
        double c = calc.cpm[lv];
        return new double[]{(m.atk + a) * c, (m.def + d) * c, Math.max(10, Math.floor((m.hp + h) * c))};
    }

    /** そのポケモンがボスに与えるダメージの速さ（1秒あたり） */
    static double[] bestCycle(MoveDb db, int mon, double atk, int boss, double bossDef, int[] fasts, int[] chargeds, int weather) {
        double best = -1; int bf = -1, bc = -1;
        for (int f : fasts) {
            if (db.pveDur[f] <= 0) continue;
            double fd = db.pveDamage(f, mon, atk, boss, bossDef, MoveDb.boosted(weather, db.type[f]));
            double fdur = db.pveDur[f] / 1000.0, fe = Math.max(1, db.pveEnergy[f]);
            double only = fd / fdur;
            if (only > best) { best = only; bf = f; bc = -1; }
            for (int c : chargeds) {
                if (db.pveDur[c] <= 0 || db.pveEnergy[c] >= 0) continue;
                double cd = db.pveDamage(c, mon, atk, boss, bossDef, MoveDb.boosted(weather, db.type[c]));
                double ce = -db.pveEnergy[c], cdur = db.pveDur[c] / 1000.0;
                double nf = ce / fe;
                double dps = (nf * fd + cd) / (nf * fdur + cdur);
                if (dps > best) { best = dps; bf = f; bc = c; }
            }
        }
        return new double[]{best, bf, bc};
    }

    static List<Pick> rank(Calc calc, MoveDb db, List<Box.Entry> box, int boss, int tier, int weather) {
        Calc.Mon b = calc.mons[boss];
        double cpm = TIER_CPM[tier];
        double bAtk = (b.atk + 15) * cpm, bDef = (b.def + 15) * cpm;
        // ボスの技：おぼえる技ぜんぶの平均くらいでうけるダメージを見る
        List<Pick> out = new ArrayList<>();
        for (Box.Entry e : box) {
            double[] st = stats(calc, e);
            int[] fasts = e.fast >= 0 ? new int[]{e.fast} : db.monFast[e.mon];
            int[] chs = e.charged.length > 0 ? e.charged : db.monCharged[e.mon];
            double[] cy = bestCycle(db, e.mon, st[0], boss, bDef, fasts, chs, weather);
            if (cy[0] <= 0) continue;
            // ボスから受けるダメージ（1秒あたり）
            double inc = 0; int cnt = 0;
            for (int f : db.monFast[boss]) {
                if (db.pveDur[f] <= 0) continue;
                double[] bc = bestCycle(db, boss, bAtk, e.mon, st[1], new int[]{f}, db.monCharged[boss], weather);
                inc += bc[0]; cnt++;
            }
            double bossDps = cnt > 0 ? inc / cnt : 10;
            bossDps = Math.max(bossDps, 1) * 0.8 + 0.5; // ボスは技のあいだに間があるぶん少しへらす
            double tdo = cy[0] * (st[2] / bossDps);
            Pick p = new Pick();
            p.e = e; p.fast = (int) cy[1]; p.charged = (int) cy[2]; p.dps = cy[0]; p.tdo = tdo;
            p.score = Math.pow(Math.pow(cy[0], 3) * tdo, 0.25);
            out.add(p);
        }
        out.sort((x, y) -> Double.compare(y.score, x.score));
        return out;
    }
}
