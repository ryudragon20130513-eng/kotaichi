package com.uonly.kotaichi;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 手持ちリスト（スマホの中にファイルで保存） */
final class Box {

    static final class Entry {
        int mon, cp, hp, a = -1, d = -1, h = -1, lvIdx = -1, fast = -1;
        boolean exact;            // 評価で個体値をちゃんと見た
        int[] charged = new int[0];
        String nick = "";
        long time;

        String key() { return mon + ":" + cp + ":" + hp; }
    }

    final List<Entry> list = new ArrayList<>();
    private final File file;

    Box(File file) { this.file = file; load(); }

    synchronized void load() {
        list.clear();
        if (file == null || !file.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 13) continue;
                Entry e = new Entry();
                e.mon = Integer.parseInt(p[0]); e.cp = Integer.parseInt(p[1]); e.hp = Integer.parseInt(p[2]);
                e.a = Integer.parseInt(p[3]); e.d = Integer.parseInt(p[4]); e.h = Integer.parseInt(p[5]);
                e.lvIdx = Integer.parseInt(p[6]); e.exact = p[7].equals("1"); e.fast = Integer.parseInt(p[8]);
                if (!p[9].isEmpty()) {
                    String[] c = p[9].split(",");
                    e.charged = new int[c.length];
                    for (int i = 0; i < c.length; i++) e.charged[i] = Integer.parseInt(c[i]);
                }
                e.nick = p[10]; e.time = Long.parseLong(p[11]);
                list.add(e);
            }
        } catch (Exception ignored) { }
    }

    synchronized void save() {
        if (file == null) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            for (Entry e : list) {
                StringBuilder c = new StringBuilder();
                for (int i = 0; i < e.charged.length; i++) { if (i > 0) c.append(','); c.append(e.charged[i]); }
                w.write(e.mon + "\t" + e.cp + "\t" + e.hp + "\t" + e.a + "\t" + e.d + "\t" + e.h + "\t" + e.lvIdx + "\t"
                        + (e.exact ? 1 : 0) + "\t" + e.fast + "\t" + c + "\t" + e.nick.replace("\t", " ").replace("\n", " ") + "\t" + e.time + "\t-\n");
            }
        } catch (Exception ignored) { }
    }

    /** 同じポケモン（種類・CP・HPが同じ）があったら上書き。わかってる情報は消さない */
    synchronized Entry upsert(Entry n) {
        for (Entry e : list) {
            if (!e.key().equals(n.key())) continue;
            if (n.exact || !e.exact) { e.a = n.a; e.d = n.d; e.h = n.h; e.lvIdx = n.lvIdx; e.exact = n.exact || e.exact; }
            if (n.fast >= 0) e.fast = n.fast;
            if (n.charged.length > 0) e.charged = n.charged;
            if (!n.nick.isEmpty()) e.nick = n.nick;
            e.time = n.time;
            return e;
        }
        list.add(n);
        return n;
    }

    synchronized void clear() { list.clear(); save(); }
}
