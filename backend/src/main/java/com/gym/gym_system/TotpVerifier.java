package com.gym.gym_system;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class TotpVerifier {
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private TotpVerifier() {}

    static byte[] decode(String secret) {
        String cleaned = secret.strip().toUpperCase(Locale.ROOT).replaceAll("\\s", "");
        if (!cleaned.matches("[A-Z2-7]{32,103}(?:={1,6})?")) throw invalid();
        cleaned = cleaned.replaceAll("=+$", "");
        if (cleaned.chars().distinct().count() < 8) throw invalid();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int pending = 0, bits = 0;
        for (char symbol : cleaned.toCharArray()) {
            pending = (pending << 5) | BASE32.indexOf(symbol);
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                out.write((pending >> bits) & 255);
                pending &= (1 << bits) - 1;
            }
        }
        if (out.size() < 20 || pending != 0) throw invalid();
        return out.toByteArray();
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("Configure a randomly generated 160-bit-plus operator TOTP secret.");
    }

    static long matchingStep(byte[] secret, String supplied, Instant now) {
        if (supplied == null || !supplied.matches("[0-9]{6}")) return -1;
        byte[] given = supplied.getBytes(StandardCharsets.US_ASCII);
        long current = now.getEpochSecond() / 30;
        long accepted = -1;
        for (long step = Math.max(0, current - 1); step <= current + 1; step++) {
            boolean match = MessageDigest.isEqual(given, code(secret, step).getBytes(StandardCharsets.US_ASCII));
            if (match) accepted = step;
        }
        return accepted;
    }

    static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1"); // RFC 6238 authenticator interoperability.
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int p = hash[hash.length - 1] & 15;
            int value = ((hash[p] & 127) << 24) | ((hash[p + 1] & 255) << 16)
                | ((hash[p + 2] & 255) << 8) | (hash[p + 3] & 255);
            return String.format(Locale.ROOT, "%06d", value % 1_000_000);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Authenticator verification unavailable.", e);
        }
    }
}
