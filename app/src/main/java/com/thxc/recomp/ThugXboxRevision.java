package com.thxc.recomp;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class ThugXboxRevision {
    private static final int TITLE_ID = 0x4156002D;
    private static final int MAGIC = 0x48454258;
    private static final byte[] SAMPLE = {
        0x78, (byte) 0xb3, (byte) 0xe1, 0x11, 0x6d, 0x1f, (byte) 0xa3, 0x45,
        0x75, 0x72, (byte) 0x80, (byte) 0xed, (byte) 0x9c, (byte) 0xc8, 0x26, (byte) 0x98,
        (byte) 0x8e, (byte) 0x8b, (byte) 0xcf, (byte) 0xf6, 0x20, 0x59, (byte) 0xf0, (byte) 0xe6,
        (byte) 0xe1, 0x44, (byte) 0xb1, (byte) 0xda, (byte) 0xd3, (byte) 0x86, (byte) 0xce, (byte) 0xe6,
    };
    // Same executable sections as SAMPLE, with the supplied European disc's
    // certificate header. Keep the whole-file check for unknown revisions.
    private static final byte[] EUROPE = {
        0x3f, 0x1d, 0x7e, (byte) 0x91, 0x2e, 0x26, (byte) 0xf1, 0x41,
        (byte) 0xfe, 0x16, 0x1a, 0x7c, 0x41, 0x4e, 0x40, (byte) 0xea,
        0x00, 0x32, 0x17, 0x63, (byte) 0xed, (byte) 0xaa, (byte) 0xcf, (byte) 0xda,
        (byte) 0xf1, (byte) 0xdf, 0x41, 0x71, 0x19, (byte) 0xf0, 0x1f, (byte) 0xe7,
    };

    enum Match { OTHER_GAME, UNDERGROUND, SAMPLE_REVISION }

    private ThugXboxRevision() {}

    static Match identify(byte[] xbe) throws NoSuchAlgorithmException {
        if (certificateId(xbe) != TITLE_ID) return Match.OTHER_GAME;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(xbe);
        return (MessageDigest.isEqual(SAMPLE, digest) || MessageDigest.isEqual(EUROPE, digest))
                ? Match.SAMPLE_REVISION : Match.UNDERGROUND;
    }

    static String titleId(byte[] xbe) {
        return String.format(java.util.Locale.ROOT, "%08X", certificateId(xbe));
    }

    private static int certificateId(byte[] xbe) {
        if (xbe.length < 0x11c) return -1;
        ByteBuffer header = ByteBuffer.wrap(xbe).order(ByteOrder.LITTLE_ENDIAN);
        if (header.getInt(0) != MAGIC) return -1;
        long certificate = Integer.toUnsignedLong(header.getInt(0x118))
                - Integer.toUnsignedLong(header.getInt(0x104));
        if (certificate < 0 || certificate > xbe.length - 12) return -1;
        return header.getInt((int) certificate + 8);
    }
}
