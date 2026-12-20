package com.htmlapk.builder;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * يعدّل ملف AndroidManifest.xml الثنائي (AXML) دون أي أدوات خارجية:
 * - يستبدل نصوصاً داخل جدول النصوص (اسم التطبيق، اسم الحزمة، اسم الإصدار)
 * - يغيّر قيمة versionCode الرقمية
 * أرقام فهارس النصوص لا تتغير، لذلك تبقى بقية أجزاء الملف سليمة.
 */
public final class AxmlPatcher {

    private static final int TYPE_XML = 0x0003;
    private static final int TYPE_STRING_POOL = 0x0001;
    private static final int TYPE_START_ELEMENT = 0x0102;
    private static final int FLAG_SORTED = 0x1;
    private static final int FLAG_UTF8 = 0x100;

    private AxmlPatcher() {}

    public static byte[] patch(byte[] in, Map<String, String> replacements, int versionCode) {
        if (u16(in, 0) != TYPE_XML) {
            throw new IllegalArgumentException("AndroidManifest.xml ليس بصيغة AXML ثنائية");
        }
        int fileHeaderSize = u16(in, 2);
        int poolPos = fileHeaderSize;
        if (u16(in, poolPos) != TYPE_STRING_POOL) {
            throw new IllegalArgumentException("جدول النصوص غير موجود في المانيفست");
        }
        int poolHeaderSize = u16(in, poolPos + 2);
        int poolSize = (int) u32(in, poolPos + 4);
        int stringCount = (int) u32(in, poolPos + 8);
        int styleCount = (int) u32(in, poolPos + 12);
        int flags = (int) u32(in, poolPos + 16);
        int stringsStart = (int) u32(in, poolPos + 20);
        int stylesStart = (int) u32(in, poolPos + 24);
        boolean utf8 = (flags & FLAG_UTF8) != 0;

        List<String> strings = new ArrayList<>(stringCount);
        for (int i = 0; i < stringCount; i++) {
            int off = (int) u32(in, poolPos + poolHeaderSize + 4 * i);
            strings.add(readString(in, poolPos + stringsStart + off, utf8));
        }
        for (int i = 0; i < strings.size(); i++) {
            String r = replacements.get(strings.get(i));
            if (r != null) strings.set(i, r);
        }

        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offsets = new int[stringCount];
        for (int i = 0; i < stringCount; i++) {
            offsets[i] = data.size();
            writeString(data, strings.get(i), utf8);
        }
        while (data.size() % 4 != 0) data.write(0);
        byte[] stringData = data.toByteArray();

        byte[] styleOffsets = new byte[0];
        byte[] styleData = new byte[0];
        if (styleCount > 0) {
            styleOffsets = new byte[4 * styleCount];
            System.arraycopy(in, poolPos + poolHeaderSize + 4 * stringCount, styleOffsets, 0, styleOffsets.length);
            int end = poolPos + poolSize;
            styleData = new byte[end - (poolPos + stylesStart)];
            System.arraycopy(in, poolPos + stylesStart, styleData, 0, styleData.length);
        }

        int newStringsStart = poolHeaderSize + 4 * stringCount + 4 * styleCount;
        int newStylesStart = styleCount > 0 ? newStringsStart + stringData.length : 0;
        int newPoolSize = newStringsStart + stringData.length + styleData.length;

        byte[] pool = new byte[newPoolSize];
        System.arraycopy(in, poolPos, pool, 0, poolHeaderSize);
        putU32(pool, 4, newPoolSize);
        putU32(pool, 16, flags & ~FLAG_SORTED);
        putU32(pool, 20, newStringsStart);
        putU32(pool, 24, newStylesStart);
        int p = poolHeaderSize;
        for (int i = 0; i < stringCount; i++, p += 4) putU32(pool, p, offsets[i]);
        System.arraycopy(styleOffsets, 0, pool, p, styleOffsets.length);
        p += styleOffsets.length;
        System.arraycopy(stringData, 0, pool, p, stringData.length);
        p += stringData.length;
        System.arraycopy(styleData, 0, pool, p, styleData.length);

        int restStart = poolPos + poolSize;
        int restLen = in.length - restStart;
        byte[] out = new byte[fileHeaderSize + newPoolSize + restLen];
        System.arraycopy(in, 0, out, 0, fileHeaderSize);
        putU32(out, 4, out.length);
        System.arraycopy(pool, 0, out, fileHeaderSize, newPoolSize);
        System.arraycopy(in, restStart, out, fileHeaderSize + newPoolSize, restLen);

        patchVersionCode(out, fileHeaderSize + newPoolSize, strings, versionCode);
        return out;
    }

    private static void patchVersionCode(byte[] out, int start, List<String> strings, int versionCode) {
        int pos = start;
        while (pos + 8 <= out.length) {
            int type = u16(out, pos);
            int size = (int) u32(out, pos + 4);
            if (size < 8) return;
            if (type == TYPE_START_ELEMENT) {
                int nameIdx = (int) u32(out, pos + 20);
                if (nameIdx >= 0 && nameIdx < strings.size() && "manifest".equals(strings.get(nameIdx))) {
                    int attrStart = u16(out, pos + 24);
                    int attrSize = u16(out, pos + 26);
                    int attrCount = u16(out, pos + 28);
                    int base = pos + 16 + attrStart;
                    for (int i = 0; i < attrCount; i++) {
                        int a = base + i * attrSize;
                        int an = (int) u32(out, a + 4);
                        if (an >= 0 && an < strings.size() && "versionCode".equals(strings.get(an))) {
                            putU32(out, a + 8, -1);       // rawValue = none
                            out[a + 15] = 0x10;           // TYPE_INT_DEC
                            putU32(out, a + 16, versionCode);
                            return;
                        }
                    }
                    return;
                }
            }
            pos += size;
        }
    }

    // ---------- strings ----------

    private static String readString(byte[] a, int pos, boolean utf8) {
        int p = pos;
        if (utf8) {
            int n = a[p++] & 0xFF;
            if ((n & 0x80) != 0) p++;                       // طول UTF-16 (غير مستخدم)
            int len = a[p++] & 0xFF;
            if ((len & 0x80) != 0) len = ((len & 0x7F) << 8) | (a[p++] & 0xFF);
            return new String(a, p, len, StandardCharsets.UTF_8);
        } else {
            int n = u16(a, p);
            p += 2;
            if ((n & 0x8000) != 0) {
                n = ((n & 0x7FFF) << 16) | u16(a, p);
                p += 2;
            }
            return new String(a, p, n * 2, StandardCharsets.UTF_16LE);
        }
    }

    private static void writeString(ByteArrayOutputStream o, String s, boolean utf8) {
        if (utf8) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            writeLen8(o, s.length());
            writeLen8(o, b.length);
            o.write(b, 0, b.length);
            o.write(0);
        } else {
            int n = s.length();
            if (n > 0x7FFF) {
                write16(o, (n >>> 16) | 0x8000);
                write16(o, n & 0xFFFF);
            } else {
                write16(o, n);
            }
            byte[] b = s.getBytes(StandardCharsets.UTF_16LE);
            o.write(b, 0, b.length);
            write16(o, 0);
        }
    }

    private static void writeLen8(ByteArrayOutputStream o, int n) {
        if (n > 0x7FFF) throw new IllegalArgumentException("النص طويل جداً");
        if (n > 0x7F) {
            o.write((n >> 8) | 0x80);
            o.write(n & 0xFF);
        } else {
            o.write(n);
        }
    }

    private static void write16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >> 8) & 0xFF);
    }

    private static int u16(byte[] a, int p) {
        return (a[p] & 0xFF) | ((a[p + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] a, int p) {
        return (a[p] & 0xFFL) | ((a[p + 1] & 0xFFL) << 8) | ((a[p + 2] & 0xFFL) << 16) | ((a[p + 3] & 0xFFL) << 24);
    }

    private static void putU32(byte[] a, int p, int v) {
        a[p] = (byte) v;
        a[p + 1] = (byte) (v >> 8);
        a[p + 2] = (byte) (v >> 16);
        a[p + 3] = (byte) (v >> 24);
    }
}
