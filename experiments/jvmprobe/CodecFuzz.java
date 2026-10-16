package codecfuzz;

import net.rim.device.api.ui.UiApplication;
import net.rim.device.api.ui.container.MainScreen;
import net.rim.device.api.ui.component.RichTextField;
import net.rim.device.api.system.EncodedImage;
import net.rim.device.api.system.Bitmap;

/**
 * CodecFuzz v1.0.0 — Track B step 2.
 *
 * Deterministic, REPLAYABLE structure-aware fuzzer for the 255-class native image
 * codecs. All inputs derive from a fixed LCG seed, so if a case hard-crashes the
 * native decoder (app freezes, no RESULT in the event log) the on-screen case index
 * uniquely recovers the exact bytes offline via codecfuzz_replay.py (same LCG +
 * mutation algorithm + the same hard-coded PNG/GIF base images).
 *
 * Only PNG and GIF bases are used so the corpus is byte-exactly reproducible in
 * Python; JPEG is deferred (its seed buffer is produced at runtime).
 *
 * Mutation modes (all driven by the LCG, in this order per case):
 *   0  random single-byte writes (1..8 bytes anywhere)
 *   1  targeted field stomp: pick a header offset, a width (1/2/4/8), and an
 *      "interesting" value; write it big-endian at that offset
 *   2  append 1..6 random bytes (chunk/stream tail extension)
 *
 * The screen shows "#case ok= v= ex=" so a freeze pinpoints the case; a surviving
 * sweep throws an uncaught RESULT that lands in the device event log.
 */
public class CodecFuzz extends UiApplication {

    private static final int SEED = 0x1337C0DE;
    private static final int NCASES = 1200;

    private static final byte[] PNG_1x1 = new byte[] {
        (byte)0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte)0xC4, (byte)0x89,
        0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
        0x78, (byte)0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
        0x0D, 0x0A, 0x2D, (byte)0xB4,
        0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, (byte)0xAE, 0x42, 0x60, (byte)0x82
    };
    private static final byte[] GIF_1x1 = new byte[] {
        0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
        (byte)0x80, 0x00, 0x00, 0x00, 0x00, 0x00, (byte)0xFF, (byte)0xFF, (byte)0xFF,
        0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
    };

    // Targeted header offsets (IHDR bytes + IDAT len; GIF screen desc + image desc + LZW).
    private static final int[] PNG_OFF = {16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 33, 34, 35, 36, 41, 42};
    private static final int[] GIF_OFF = {6, 7, 8, 9, 10, 11, 12, 24, 25, 26, 27, 28, 29, 30, 31};
    private static final int[] INTV = {0x00, 0x01, 0x02, 0x7F, 0x80, 0xFF, 0x7FFF, 0xFFFF, 0x8000, 0x0100};

    private final StringBuffer _res = new StringBuffer();
    private MainScreen _sc;
    private int _s = SEED;
    private int _i = 0, _ok = 0, _valid = 0, _ex = 0;

    public static void main(String[] args) { new CodecFuzz().enterEventDispatcher(); }

    public CodecFuzz() {
        _sc = new MainScreen();
        _sc.setTitle("CodecFuzz v1.0.0");
        pushScreen(_sc);
        line("CodecFuzz seed=" + Integer.toHexString(SEED) + " N=" + NCASES);
        Thread t = new Thread(new Runnable() { public void run() { steps(); } });
        t.start();
    }

    private void line(final String s) {
        final RichTextField f = new RichTextField(s.length() == 0 ? " " : s);
        invokeLater(new Runnable() { public void run() { try { _sc.add(f); } catch (Throwable ignore) {} } });
    }
    private void sleep(long ms) { try { Thread.sleep(ms); } catch (Throwable t) {} }
    private static String tn(Throwable t) { String m = t.getMessage(); return t.getClass().getName() + (m == null ? "" : (":" + m)); }

    // ---- deterministic PRNG (mirrored in codecfuzz_replay.py) ----
    private int rnd() { _s = _s * 1103515245 + 12345; return _s; }
    private int ri(int n) { int v = rnd(); if (v < 0) v = -v; return v % n; }

    private byte[] copy(byte[] a) { byte[] d = new byte[a.length]; System.arraycopy(a, 0, d, 0, a.length); return d; }

    private byte[] build(int kind, int[] off) {
        byte[] d = copy(kind == 0 ? PNG_1x1 : GIF_1x1);
        int mode = ri(3);
        if (mode == 0) {
            int n = 1 + ri(8);
            for (int k = 0; k < n; k++) { int o = ri(d.length); d[o] = (byte)ri(256); }
        } else if (mode == 1) {
            int n = 1 + ri(3);
            for (int k = 0; k < n; k++) {
                int o = off[ri(off.length)];
                int w = 1 << ri(3);           // 1,2,4,8 bytes
                int val = INTV[ri(INTV.length)];
                for (int j = 0; j < w && (o + j) < d.length; j++) d[o + j] = (byte)(val >>> (8 * (w - 1 - j)));
            }
        } else {
            int n = 1 + ri(6);
            byte[] e = new byte[d.length + n];
            System.arraycopy(d, 0, e, 0, d.length);
            for (int k = 0; k < n; k++) e[d.length + k] = (byte)ri(256);
            d = e;
        }
        return d;
    }

    private String trial(byte[] d) {
        try {
            EncodedImage e = EncodedImage.createEncodedImage(d, 0, d.length);
            if (e == null) return "null";
            _valid++;
            Bitmap b = e.getBitmap();
            if (b != null) { b.getWidth(); b.getHeight(); }
            _ok++;
            return "ok t=" + e.getImageType();
        } catch (Throwable t) { _ex++; return "EX " + tn(t); }
    }

    private void steps() {
        sleep(1500);
        for (_i = 0; _i < NCASES; _i++) {
            int kind = ri(2);
            int[] off = kind == 0 ? PNG_OFF : GIF_OFF;
            byte[] d = build(kind, off);
            String r = trial(d);
            if ((_i % 4) == 0) line("#" + _i + " k=" + kind + " n=" + d.length + " ok=" + _ok + " v=" + _valid + " ex=" + _ex);
            if (r.startsWith("EX")) _res.append(_i).append(":").append(r).append(" ");
            sleep(6);
        }
        line("##### DONE cases=" + NCASES + " ok=" + _ok + " valid=" + _valid + " ex=" + _ex);
        sleep(400);
        throw new RuntimeException("RESULT seed=" + Integer.toHexString(SEED) + " cases=" + NCASES + " ok=" + _ok + " valid=" + _valid + " ex=" + _ex + " :: " + _res.toString());
    }
}
