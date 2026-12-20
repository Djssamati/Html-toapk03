package com.htmlapk.builder;

import java.io.Closeable;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * كاتب ZIP يضمن أن الملفات غير المضغوطة (مثل resources.arsc) تبدأ على حدود 4 بايت،
 * وهو شرط في أندرويد 11+ للتطبيقات التي تستهدف API 30 فأعلى.
 */
public final class AlignedZipWriter implements Closeable {

    private static final class Counter extends FilterOutputStream {
        long count;

        Counter(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }
    }

    private final Counter counter;
    private final ZipOutputStream zip;
    private final Set<String> names = new HashSet<>();

    public AlignedZipWriter(OutputStream out) {
        counter = new Counter(out);
        zip = new ZipOutputStream(counter);
    }

    /** ملف غير مضغوط ومحاذى على 4 بايت. */
    public void addStored(String name, byte[] data) throws IOException {
        if (!names.add(name)) return;
        zip.closeEntry();
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        e.setCrc(crc.getValue());

        int nameLen = name.getBytes(StandardCharsets.UTF_8).length;
        long dataStart = counter.count + 30 + nameLen;
        int pad = (int) ((4 - (dataStart % 4)) % 4);
        if (pad != 0) {
            byte[] extra = new byte[4 + pad];
            extra[0] = 0x35;
            extra[1] = (byte) 0xD9;
            extra[2] = (byte) pad;
            e.setExtra(extra);
        }
        zip.putNextEntry(e);
        zip.write(data, 0, data.length);
        zip.closeEntry();
    }

    public void addDeflated(String name, byte[] data) throws IOException {
        if (!names.add(name)) return;
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data, 0, data.length);
        zip.closeEntry();
    }

    public void addDeflated(String name, InputStream in) throws IOException {
        if (!names.add(name)) return;
        zip.putNextEntry(new ZipEntry(name));
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) zip.write(buf, 0, n);
        zip.closeEntry();
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}
