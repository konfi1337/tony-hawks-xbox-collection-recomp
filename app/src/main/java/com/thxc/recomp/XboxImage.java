package com.thxc.recomp;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

final class XboxImage {
    static {
        System.loadLibrary("thug2_disc");
    }

    private XboxImage() {}

    static byte[] readExecutable(Path image) {
        return readExecutable(image.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static native byte[] readExecutable(byte[] path);
}
