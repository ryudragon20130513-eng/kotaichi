package com.uonly.kotaichi;

/** トレーナーバトル：相手のゲージ技がうてるタイミングを数える（Androidの機能はつかってない） */
final class Battle {

    final Calc calc; final MoveDb db;
    int league = 0;            // 0スーパー 1ハイパー 2マスター
    int opp = -1, me = -1;     // 相手・自分のポケモン
    int oppFast = -1;
    int[] oppCharged = new int[0];
    int fastChoice = 0;        // 相手の技1の候補の何番目か
    double oppAtkStage = 0, oppDefStage = 0, myAtkStage = 0, myDefStage = 0;
    long activeMs = 0;         // 相手が出てから動いてた時間（止まってた時間はふくまない）
    int spent = 0;             // ゲージ技でつかったエネルギー
    Box.Entry myEntry = null;

    Battle(Calc calc, MoveDb db) { this.calc = calc; this.db = db; }

    /** 相手のポケモンごとのゲージ（入れかえても試合中はずっと覚えておく） */
    private static final class Saved {
        long activeMs; int spent, fastChoice, oppFast; int[] oppCharged; double oa, od;
    }
    private final java.util.Map<Integer, Saved> saved = new java.util.HashMap<>();
    final java.util.List<Integer> seen = new java.util.ArrayList<>(); // この試合で出てきた相手

    /** 新しい試合：ぜんぶ忘れる */
    void newMatch() {
        saved.clear(); seen.clear();
        opp = -1; activeMs = 0; spent = 0; oppAtkStage = oppDefStage = myAtkStage = myDefStage = 0;
    }

    /** 相手が入れかわった：今のを保存して、前に出てたやつならそのゲージから続ける */
    void switchOpponent(int mon) {
        if (mon == opp) return;
        if (opp >= 0) {
            Saved s = new Saved();
            s.activeMs = activeMs; s.spent = spent; s.fastChoice = fastChoice; s.oppFast = oppFast; s.oppCharged = oppCharged;
            s.oa = oppAtkStage; s.od = oppDefStage;
            saved.put(opp, s);
        }
        if (!seen.contains(mon) && seen.size() >= 3) newMatch(); // 4ひき目＝次の試合
        if (!seen.contains(mon)) seen.add(mon);
        Saved s = saved.get(mon);
        if (s == null) { setOpponent(mon); return; }
        opp = mon; activeMs = s.activeMs; spent = s.spent; fastChoice = s.fastChoice; oppFast = s.oppFast; oppCharged = s.oppCharged;
        oppAtkStage = s.oa; oppDefStage = s.od;
        myAtkStage = myDefStage = 0; // 入れかえるとバフ・デバフは消える
    }

    /** 画面に出た技の名前が相手のゲージ技なら、その技にいれかえて覚える（読めた技を優先） */
    void learnCharged(int move) {
        for (int c : oppCharged) if (c == move) return;
        boolean can = false;
        for (int c : db.monCharged[opp]) if (c == move) can = true;
        if (!can) return;
        if (oppCharged.length < 2) {
            int[] n = java.util.Arrays.copyOf(oppCharged, oppCharged.length + 1);
            n[n.length - 1] = move; oppCharged = n;
        } else oppCharged = new int[]{move, oppCharged[0]};
    }

    private int recLeague() { return league == 0 ? 0 : league == 1 ? 1 : 2; }

    /** 相手が出てきた（入れかわった） */
    void setOpponent(int mon) {
        opp = mon; activeMs = 0; spent = 0; fastChoice = 0; oppAtkStage = oppDefStage = 0; myDefStage = myAtkStage = 0;
        int[] r = db.rec[mon][recLeague()];
        if (r.length == 0) r = db.rec[mon][0];
        int[] fasts = db.monFast[mon];
        oppFast = r.length > 0 ? r[0] : (fasts.length > 0 ? fasts[0] : -1);
        if (r.length >= 3) oppCharged = new int[]{r[1], r[2]};
        else if (r.length == 2) oppCharged = new int[]{r[1]};
        else oppCharged = db.monCharged[mon].length > 2 ? new int[]{db.monCharged[mon][0], db.monCharged[mon][1]} : db.monCharged[mon];
    }

    /** 相手の技1を次の候補にする */
    void nextFast() {
        if (opp < 0) return;
        int[] fasts = db.monFast[opp];
        if (fasts.length == 0) return;
        fastChoice = (fastChoice + 1) % fasts.length;
        oppFast = fasts[fastChoice];
    }

    int fastCount() {
        if (oppFast < 0) return 0;
        return (int) (activeMs / (db.turns[oppFast] * 500L));
    }

    int energy() {
        if (oppFast < 0) return 0;
        return Math.max(0, Math.min(100, fastCount() * db.pvpEnergy[oppFast] - spent));
    }

    /** そのゲージ技まであと何発 */
    int fastsUntil(int charged) {
        if (oppFast < 0) return 99;
        int need = db.pvpEnergy[charged] - energy();
        if (need <= 0) return 0;
        int g = Math.max(1, db.pvpEnergy[oppFast]);
        return (need + g - 1) / g;
    }

    double secondsUntil(int charged) {
        if (oppFast < 0) return 99;
        int n = fastsUntil(charged);
        if (n == 0) return 0;
        long nextHit = (fastCount() + 1) * db.turns[oppFast] * 500L - activeMs;
        return (nextHit + (n - 1) * db.turns[oppFast] * 500L) / 1000.0;
    }

    /** 相手がゲージ技をうった */
    void oppUsed(int charged) {
        spent += Math.min(db.pvpEnergy[charged], Math.max(0, fastCount() * Math.max(0, oppFast >= 0 ? db.pvpEnergy[oppFast] : 0) - spent));
        double[] b = db.buff[charged];
        if (b[4] >= 0.99) { oppAtkStage += b[0]; oppDefStage += b[1]; myAtkStage += b[2]; myDefStage += b[3]; }
        clampStages();
    }

    /** 自分がゲージ技をうった（バフ・デバフだけ反映） */
    void myUsed(int charged) {
        double[] b = db.buff[charged];
        if (b[4] >= 0.99) { myAtkStage += b[0]; myDefStage += b[1]; oppAtkStage += b[2]; oppDefStage += b[3]; }
        clampStages();
    }

    private void clampStages() {
        oppAtkStage = Math.max(-4, Math.min(4, oppAtkStage)); oppDefStage = Math.max(-4, Math.min(4, oppDefStage));
        myAtkStage = Math.max(-4, Math.min(4, myAtkStage)); myDefStage = Math.max(-4, Math.min(4, myDefStage));
    }

    /** そのゲージ技を受けたらどれくらいへるか（自分のHPの何割）。わからなければ -1 */
    double hitRatio(int charged) {
        if (opp < 0 || me < 0) return -1;
        int[] r1 = calc.rank1(opp, league == 2 ? 3 : league, 98);
        if (r1 == null) return -1;
        Calc.Mon om = calc.mons[opp];
        double oc = calc.cpm[r1[3]];
        double oAtk = (om.atk + r1[0]) * oc * MoveDb.stage((int) oppAtkStage);
        double[] my;
        if (myEntry != null && myEntry.mon == me) my = Raid.stats(calc, myEntry);
        else {
            int[] m1 = calc.rank1(me, league == 2 ? 3 : league, 98);
            if (m1 == null) return -1;
            Calc.Mon mm = calc.mons[me]; double mc = calc.cpm[m1[3]];
            my = new double[]{(mm.atk + m1[0]) * mc, (mm.def + m1[1]) * mc, Math.floor((mm.hp + m1[2]) * mc)};
        }
        double myDef = my[1] * MoveDb.stage((int) myDefStage);
        int dmg = db.pvpDamage(charged, opp, oAtk, me, myDef);
        return dmg / my[2];
    }

    static String hitLabel(double r) {
        if (r < 0) return "";
        if (r >= 1) return "たおれる";
        if (r >= 0.5) return "半分以上へる";
        if (r >= 0.25) return "1/4くらい";
        return "少し";
    }
}
