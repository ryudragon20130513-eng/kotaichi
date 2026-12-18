package com.uonly.kotaichi;

import java.util.ArrayList;
import java.util.List;

/** 配列・数字・文字だけの小さいJSON読み */
final class Json {
    private final String s; private int p;
    private Json(String s) { this.s = s; }
    static Object parse(String s) { Json j = new Json(s); j.ws(); return j.val(); }
    private void ws() { while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++; }
    private Object val() {
        char c = s.charAt(p);
        if (c == '[') {
            p++; List<Object> l = new ArrayList<>(); ws();
            if (s.charAt(p) == ']') { p++; return l; }
            while (true) {
                ws(); l.add(val()); ws();
                char e = s.charAt(p++);
                if (e == ']') return l;
            }
        }
        if (c == '"') {
            StringBuilder b = new StringBuilder(); p++;
            while (true) {
                char ch = s.charAt(p++);
                if (ch == '"') return b.toString();
                if (ch == '\\') {
                    char n = s.charAt(p++);
                    if (n == 'u') { b.append((char) Integer.parseInt(s.substring(p, p + 4), 16)); p += 4; }
                    else if (n == 'n') b.append('\n'); else b.append(n);
                } else b.append(ch);
            }
        }
        int st = p;
        while (p < s.length() && "+-0123456789.eE".indexOf(s.charAt(p)) >= 0) p++;
        String n = s.substring(st, p);
        if (n.contains(".") || n.contains("e") || n.contains("E")) return Double.parseDouble(n);
        return Long.parseLong(n);
    }
}
