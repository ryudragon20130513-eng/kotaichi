package com.uonly.kotaichi;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 技のデータ・タイプ相性・ダメージ計算（Androidの機能はつかってない） */
final class MoveDb {

    static final String[] TYPE_JA = {"ノーマル", "ほのお", "みず", "くさ", "でんき", "こおり", "かくとう", "どく", "じめん",
            "ひこう", "エスパー", "むし", "いわ", "ゴースト", "ドラゴン", "あく", "はがね", "フェアリー"};
    // 0ノ 1炎 2水 3草 4電 5氷 6闘 7毒 8地 9飛 10エ 11虫 12岩 13ゴ 14竜 15悪 16鋼 17フ
    private static final int[][] SUPER = {
            {}, {3, 5, 11, 16}, {1, 8, 12}, {2, 8, 12}, {2, 9}, {3, 8, 9, 14}, {0, 5, 12, 15, 16}, {3, 17}, {1, 4, 7, 12, 16},
            {3, 6, 11}, {6, 7}, {3, 10, 15}, {1, 5, 9, 11}, {10, 13}, {14}, {10, 13}, {5, 12, 17}, {6, 14, 15}};
    private static final int[][] WEAK = {
            {12, 16}, {1, 2, 12, 14}, {2, 3, 14}, {1, 3, 7, 9, 11, 14, 16}, {3, 4, 14}, {1, 2, 5, 16}, {7, 9, 10, 11, 17}, {7, 8, 12, 13},
            {3, 11}, {4, 12, 16}, {10, 16}, {1, 6, 7, 9, 13, 16, 17}, {6, 8, 16}, {15}, {16}, {6, 15, 17}, {1, 2, 4, 16}, {1, 7, 16}};
    private static final int[][] IMMUNE = {
            {13}, {}, {}, {}, {8}, {}, {13}, {16}, {9}, {}, {15}, {}, {}, {0}, {17}, {}, {}, {}};
    static final double[][] CHART = new double[18][18];
    static {
        for (int a = 0; a < 18; a++) {
            for (int d = 0; d < 18; d++) CHART[a][d] = 1;
            for (int d : SUPER[a]) CHART[a][d] = 1.6;
            for (int d : WEAK[a]) CHART[a][d] = 0.625;
            for (int d : IMMUNE[a]) CHART[a][d] = 0.390625;
        }
    }

    final int n;
    final String[] id, ja;
    final int[] type, pvpPow, pvpEnergy, turns, pveDur, pveEnergy;
    final boolean[] fast;
    final double[][] buff; // {自分攻撃, 自分防御, 相手攻撃, 相手防御, 確率}
    final double[] pvePow;
    final int[][] monTypes, monFast, monCharged;
    final int[] monFlags; // 1伝説 2幻 4ウルトラビースト 8地域限定 16交換できない 32御三家
    final int[][][] rec; // [ポケモン][0=スーパー,1=ハイパー,2=マスター] = {技1, ゲージ技1, ゲージ技2}
    final Map<String, Integer> byJa = new HashMap<>();

    MoveDb(String movesJson, String extraJson) {
        List<?> ms = (List<?>) Json.parse(movesJson);
        n = ms.size();
        id = new String[n]; ja = new String[n]; type = new int[n]; pvpPow = new int[n]; pvpEnergy = new int[n]; turns = new int[n];
        pveDur = new int[n]; pveEnergy = new int[n]; fast = new boolean[n]; buff = new double[n][]; pvePow = new double[n];
        for (int i = 0; i < n; i++) {
            List<?> m = (List<?>) ms.get(i);
            id[i] = (String) m.get(0); ja[i] = (String) m.get(1);
            type[i] = num(m.get(2)); fast[i] = num(m.get(3)) == 1;
            pvpPow[i] = num(m.get(4)); pvpEnergy[i] = num(m.get(5)); turns[i] = Math.max(1, num(m.get(6)));
            List<?> b = (List<?>) m.get(7);
            buff[i] = new double[]{dbl(b.get(0)), dbl(b.get(1)), dbl(b.get(2)), dbl(b.get(3)), dbl(b.get(4))};
            List<?> p = (List<?>) m.get(8);
            pvePow[i] = dbl(p.get(0)); pveDur[i] = num(p.get(1)); pveEnergy[i] = num(p.get(2));
            String key = Kana.norm(ja[i]);
            if (!byJa.containsKey(key)) byJa.put(key, i);
        }
        List<?> ex = (List<?>) Json.parse(extraJson);
        monTypes = new int[ex.size()][]; monFlags = new int[ex.size()]; monFast = new int[ex.size()][]; monCharged = new int[ex.size()][]; rec = new int[ex.size()][3][];
        for (int i = 0; i < ex.size(); i++) {
            List<?> e = (List<?>) ex.get(i);
            monTypes[i] = ints(e.get(0)); monFast[i] = ints(e.get(1)); monCharged[i] = ints(e.get(2));
            for (int k = 0; k < 3; k++) rec[i][k] = ints(e.get(3 + k));
            monFlags[i] = e.size() > 6 ? num(e.get(6)) : 0;
        }
    }

    private static int num(Object o) { return ((Number) o).intValue(); }
    private static double dbl(Object o) { return ((Number) o).doubleValue(); }
    private static int[] ints(Object o) {
        List<?> l = (List<?>) o; int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = num(l.get(i));
        return r;
    }

    double eff(int moveType, int defMon) {
        double e = 1;
        for (int t : monTypes[defMon]) e *= CHART[moveType][t];
        return e;
    }

    double stab(int move, int atkMon) {
        for (int t : monTypes[atkMon]) if (t == type[move]) return 1.2;
        return 1;
    }

    /** ランク（-4〜+4）の倍率 */
    static double stage(int s) {
        s = Math.max(-4, Math.min(4, s));
        return s >= 0 ? (4.0 + s) / 4.0 : 4.0 / (4.0 - s);
    }

    /** トレーナーバトルのダメージ */
    int pvpDamage(int move, int atkMon, double atk, int defMon, double def) {
        return (int) Math.floor(0.5 * pvpPow[move] * atk / def * stab(move, atkMon) * eff(type[move], defMon) * 1.3) + 1;
    }

    /** レイドのダメージ（weather: その技のタイプが天気でつよくなるなら true） */
    int pveDamage(int move, int atkMon, double atk, int defMon, double def, boolean weather) {
        return (int) Math.floor(0.5 * pvePow[move] * atk / def * stab(move, atkMon) * eff(type[move], defMon) * (weather ? 1.2 : 1)) + 1;
    }

    /** 名前（読んだ文字）から技をさがす。なければ -1 */
    int find(String text) {
        String k = Kana.norm(text);
        Integer i = byJa.get(k);
        if (i != null) return i;
        // 1文字くらいのまちがい
        int best = -1, bd = 99;
        for (Map.Entry<String, Integer> e : byJa.entrySet()) {
            String s = e.getKey();
            if (s.length() < 3 || Math.abs(s.length() - k.length()) > 1) continue;
            int d = Parser.dist(s, k);
            if (d <= 1 && d < bd) { bd = d; best = e.getValue(); }
        }
        return best;
    }

    // 天気: 0なし 1晴れ 2雨 3くもり 4晴れときどきくもり 5風 6雪 7霧
    static final String[] WEATHER = {"なし", "晴れ", "雨", "くもり", "晴れ時々くもり", "風", "雪", "霧"};
    private static final int[][] BOOST = {{}, {1, 3, 8}, {2, 4, 11}, {17, 6, 7}, {0, 12}, {14, 9, 10}, {5, 16}, {15, 13}};
    static boolean boosted(int weather, int moveType) {
        for (int t : BOOST[weather]) if (t == moveType) return true;
        return false;
    }
}
