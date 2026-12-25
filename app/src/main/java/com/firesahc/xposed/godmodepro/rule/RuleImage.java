package com.firesahc.xposed.godmodepro.rule;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.zip.CRC32;

/** Bound PNG payloads before publication. Only the target decodes pixels. */
final class RuleImage {
    private static final long PNG = 0x89504e470d0a1a0aL;
    private static final int IHDR = 0x49484452, IDAT = 0x49444154, IEND = 0x49454e44;

    private RuleImage() {}

    static void validate(String image) {
        check(image.length() <= 4096);
        byte[] data = Base64.getDecoder().decode(image);
        check(Base64.getEncoder().encodeToString(data).equals(image));
        ByteBuffer in = ByteBuffer.wrap(data);
        check(in.remaining() >= 33 && in.getLong() == PNG);
        boolean pixels = false;
        while (in.remaining() >= 12) {
            int size = in.getInt();
            int start = in.position();
            int type = in.getInt();
            check(size >= 0 && size <= in.remaining() - 4);
            if (start == 12) {
                check(type == IHDR && size == 13);
                int width = in.getInt(), height = in.getInt();
                check(width > 0 && width <= 256 && height > 0 && height <= 256);
            } else {
                check(type != IHDR);
            }
            CRC32 crc = new CRC32();
            crc.update(data, start, size + 4);
            in.position(start + size + 4);
            check((int) crc.getValue() == in.getInt());
            if (type == IDAT && size > 0) pixels = true;
            if (type == IEND) {
                check(size == 0 && pixels && !in.hasRemaining());
                return;
            }
        }
        throw new IllegalArgumentException("Missing PNG end");
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid rule PNG");
    }
}
