package com.thxc.recomp;

import java.io.*;
import java.nio.charset.StandardCharsets;

final class LayoutFile {
    static { System.loadLibrary("thug2_disc"); }
    private static native String normalize(String code);
    private static final String MAGIC = "THXC-controls-v1";

    static String checked(String payload) throws IOException {
        if (!payload.matches("(-1|[0-7]):(THPS4-[A-Za-z0-9+/]{1,400}={0,2})?"))
            throw new IOException("Invalid control profile");
        int start = payload.indexOf(':') + 1;
        String code = payload.substring(start);
        if (!code.isEmpty()) {
            String encoded = code.substring(6);
            try {
                byte[] raw = java.util.Base64.getDecoder().decode(encoded);
                if (!encoded.equals(java.util.Base64.getEncoder().encodeToString(raw)))
                    throw new IOException("Noncanonical layout");
            } catch (IllegalArgumentException bad) { throw new IOException("Invalid layout encoding", bad); }
        }
        String valid = normalize(code);
        if (valid == null) throw new IOException("Invalid layout");
        return payload.substring(0, start) + (code.isEmpty() ? valid : code);
    }

    static byte[] encode(String game, String payload) throws IOException {
        return (MAGIC + "\n" + game + "\n" + checked(payload) + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    record Profile(String game, String payload) {}

    static Profile read(InputStream input) throws IOException {
        byte[] bytes = new byte[1024];
        int size = 0;
        while (size < bytes.length) {
            int n = input.read(bytes, size, bytes.length - size);
            if (n < 0) break;
            size += n;
        }
        String[] parts = new String(bytes, 0, size, StandardCharsets.US_ASCII).split("\\r?\\n", -1);
        if (size == bytes.length || parts.length != 4 || !parts[0].equals(MAGIC)
                || !parts[1].matches("THUG2?|THAW|THPS[34]") || !parts[3].isEmpty()
                || parts[2].endsWith(":")) throw new IOException("Invalid layout file");
        return new Profile(parts[1], checked(parts[2]));
    }
}
