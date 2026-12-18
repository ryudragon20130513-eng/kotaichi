package com.uonly.kotaichi;

import java.text.Normalizer;

final class Kana {
    /** 全角→半角、ひらがな→カタカナ、空白と記号をけす */
    static String norm(String s) {
        s = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x3041 && c <= 0x3096) c = (char) (c + 0x60);
            if (Character.isWhitespace(c) || c == '♂' || c == '♀' || c == '・' || c == '/' || c == '✎' || c == '|') continue;
            b.append(c);
        }
        return b.toString();
    }
}
