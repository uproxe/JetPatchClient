package vad.dashing.winpatch;

/**
 * Update server address and certificate pin. Filled in at build time by tools/online_cfg.py (variables JPS_URL and
 * JPS_PIN of tools/build.sh); a build without them has no online part. Kept masked, not as plain strings.
 */
final class OnlineConfig {
    static final int K = 0;
    static final int[] A = {};
    static final int[] P = {};

    private OnlineConfig() {
    }

    static boolean enabled() {
        return A.length > 0 && P.length > 0;
    }

    /** https://host:port, no trailing slash. */
    static String server() {
        return unmask(A, K);
    }

    /** base64(sha256(SubjectPublicKeyInfo)) of the server certificate. */
    static String pin() {
        return unmask(P, K ^ 0x2c6b19d3);
    }

    static String unmask(int[] data, int key) {
        char[] out = new char[data.length];
        for (int i = 0; i < data.length; i++) {
            int k = (key >>> ((i & 3) * 8)) & 0xff;
            out[i] = (char) ((data[i] ^ k ^ ((i * 31 + 7) & 0xff)) & 0xff);
        }
        return new String(out);
    }
}
