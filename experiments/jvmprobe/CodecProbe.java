package codecprobe;

import net.rim.device.api.ui.UiApplication;
import net.rim.device.api.ui.container.MainScreen;
import net.rim.device.api.ui.component.RichTextField;
import net.rim.device.api.system.EncodedImage;
import net.rim.device.api.system.Bitmap;
import net.rim.device.api.system.PNGEncodedImage;
import net.rim.device.api.system.JPEGEncodedImage;
import net.rim.device.api.system.GIFEncodedImage;

/**
 * CodecProbe v1.0.0
 *
 * Track B step 1: prove an UNSIGNED module can drive the 255-class native image
 * codecs with attacker-chosen bytes, and observe whether malformed input fails
 * gracefully (Java exception) or hard-crashes the native decoder.
 *
 * Entry points exercised (all secureIndex==255, per recon/device/cldc_secure.txt):
 *   EncodedImage.isImageValid(byte[],int,int)   -> native sniff (getImageType)
 *   EncodedImage.createEncodedImage(byte[],int,int) -> subclass + native populate
 *   EncodedImage.getBitmap() / getWidth()/getHeight() -> native decode (fastjpeg/libpng)
 *
 * Phases:
 *   A  valid PNG / GIF / JPEG -> decode (reachability baseline)
 *   B  PNG truncation sweep   (len = 1..N)
 *   C  GIF truncation sweep
 *   D  PNG single-byte mutations over the first 40 bytes (xor 0x80)
 *
 * Progress is shown on-screen (live counter) so a native crash freezes the last
 * case label; if the whole sweep survives, an uncaught RuntimeException carries
 * the summary into the device event log (the only channel an unsigned module has).
 */
public class CodecProbe extends UiApplication {

    private static final long GUID = 0x434F444543505231L; // "CODECPR1"

    // Canonical 1x1 transparent PNG (67 bytes).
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

    // Canonical 1x1 GIF89a (35 bytes).
    private static final byte[] GIF_1x1 = new byte[] {
        0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
        (byte)0x80, 0x00, 0x00, 0x00, 0x00, 0x00, (byte)0xFF, (byte)0xFF, (byte)0xFF,
        0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
    };

    private final StringBuffer _res = new StringBuffer();
    private MainScreen _sc;
    private int _case = 0;
    private int _ok = 0, _exc = 0, _valid = 0, _crash0 = 0;

    public static void main(String[] args) {
        new CodecProbe().enterEventDispatcher();
    }

    public CodecProbe() {
        _sc = new MainScreen();
        _sc.setTitle("CodecProbe v1.0.0");
        pushScreen(_sc);
        line("CodecProbe start");
        Thread t = new Thread(new Runnable() { public void run() { steps(); } });
        t.start();
    }

    private void line(final String s) {
        final RichTextField f = new RichTextField(s.length() == 0 ? " " : s);
        invokeLater(new Runnable() { public void run() { try { _sc.add(f); } catch (Throwable ignore) {} } });
    }

    private void sleep(long ms) { try { Thread.sleep(ms); } catch (Throwable t) {} }

    private static String tn(Throwable t) {
        String m = t.getMessage();
        return t.getClass().getName() + (m == null ? "" : (":" + m));
    }

    /**
     * One trial: sniff then decode. Returns a short tag. Any Throwable is caught
     * so a *graceful* failure is recorded rather than killing the sweep; a native
     * bug that corrupts the VM will kill the sweep (visible as a frozen counter).
     */
    private String trial(String label, byte[] data, int off, int len) {
        _case++;
        if ((_case % 8) == 0) line("#" + _case + " " + label + " len=" + len + " ok=" + _ok + " v=" + _valid + " ex=" + _exc);
        try {
            // createEncodedImage is itself native: it sniffs the header (getImageType)
            // and populates the codec-specific structs. This is the primary parser
            // surface; getBitmap() then runs the pixel decoder.
            EncodedImage e = EncodedImage.createEncodedImage(data, off, len);
            if (e == null) return "null";
            _valid++;
            int type = e.getImageType();
            Bitmap b = e.getBitmap();
            int w = b == null ? -1 : b.getWidth();
            int h = b == null ? -1 : b.getHeight();
            _ok++;
            return "ok t=" + type + " " + w + "x" + h;
        } catch (Throwable t) {
            _exc++;
            return "EX " + tn(t);
        }
    }

    private byte[] slice(byte[] src, int len) {
        byte[] d = new byte[len];
        System.arraycopy(src, 0, d, 0, len);
        return d;
    }

    private void sweep(String tag, byte[] base) {
        line("== " + tag + " sweep N=" + base.length + " ==");
        for (int len = 1; len <= base.length; len++) {
            byte[] d = slice(base, len);
            String r = trial(tag + "@" + len, d, 0, len);
            if (r.startsWith("EX")) _res.append(tag).append("@").append(len).append(" ").append(r).append(" | ");
            sleep(40);
        }
        line("== " + tag + " done ==");
    }

    private void steps() {
        sleep(1500);
        line("GUID=" + Long.toString(GUID, 16));

        // ---- Phase A: reachability baseline on well-formed images ----
        line("A: valid PNG");
        _res.append("A.png ").append(trial("png", PNG_1x1, 0, PNG_1x1.length)).append(" | ");
        sleep(300);
        line("A: valid GIF");
        _res.append("A.gif ").append(trial("gif", GIF_1x1, 0, GIF_1x1.length)).append(" | ");
        sleep(300);
        line("A: encode PNG/JPEG from a Bitmap then decode");
        try {
            Bitmap bmp = new Bitmap(1, 1);
            PNGEncodedImage p = PNGEncodedImage.encode(bmp);
            byte[] pd = p.getData();
            _res.append("A.png.enc=ok n=").append(pd.length).append(" | ");
            _res.append("A.png.rt ").append(trial("pngrt", pd, 0, pd.length)).append(" | ");
            JPEGEncodedImage j = JPEGEncodedImage.encode(bmp, 75);
            byte[] jd = j.getData();
            _res.append("A.jpg.enc=ok n=").append(jd.length).append(" | ");
            _res.append("A.jpg ").append(trial("jpg", jd, 0, jd.length)).append(" | ");
        } catch (Throwable t) {
            _res.append("A.enc=EX ").append(tn(t)).append(" | ");
        }
        sleep(300);

        // ---- Phase B: PNG truncation sweep ----
        sweep("PNG-trunc", PNG_1x1);

        // ---- Phase C: GIF truncation sweep ----
        sweep("GIF-trunc", GIF_1x1);

        // ---- Phase D: PNG single-byte mutations (first 40 bytes, xor 0x80) ----
        line("== PNG-mutate ==");
        for (int off = 0; off < 40 && off < PNG_1x1.length; off++) {
            byte[] d = new byte[PNG_1x1.length];
            System.arraycopy(PNG_1x1, 0, d, 0, d.length);
            d[off] = (byte)(d[off] ^ 0x80);
            String r = trial("mut" + off, d, 0, d.length);
            if (r.startsWith("EX")) _res.append("PNG-mut@").append(off).append(" ").append(r).append(" | ");
            sleep(40);
        }
        line("== PNG-mutate done ==");

        // ---- Phase E: PNG IHDR dimension mutations (integer overflow bait) ----
        line("== PNG-dim ==");
        int[][] dims = new int[][] {
            {0x00000000, 0x00000000}, {0x7FFFFFFF, 0x7FFFFFFF}, {0x0000FFFF, 0x0000FFFF},
            {0x00010000, 0x00010000}, {0x7FFFFFFF, 0x00000001}, {0x00000001, 0x7FFFFFFF}
        };
        for (int i = 0; i < dims.length; i++) {
            byte[] d = new byte[PNG_1x1.length];
            System.arraycopy(PNG_1x1, 0, d, 0, d.length);
            putInt(d, 16, dims[i][0]);
            putInt(d, 20, dims[i][1]);
            String r = trial("dim" + i, d, 0, d.length);
            _res.append("PNG-dim[").append(i).append("]=").append(dims[i][0]).append("x").append(dims[i][1]).append(" ").append(r).append(" | ");
            sleep(40);
        }
        line("== PNG-dim done ==");

        line("##### DONE cases=" + _case + " ok=" + _ok + " valid=" + _valid + " ex=" + _exc);
        sleep(500);
        throw new RuntimeException("RESULT cases=" + _case + " ok=" + _ok + " valid=" + _valid + " ex=" + _exc + " :: " + _res.toString());
    }

    private static void putInt(byte[] d, int off, int v) {
        d[off] = (byte)(v >>> 24);
        d[off + 1] = (byte)(v >>> 16);
        d[off + 2] = (byte)(v >>> 8);
        d[off + 3] = (byte)v;
    }
}
