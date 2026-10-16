package jvmprobe6;

import net.rim.device.api.ui.UiApplication;
import net.rim.device.api.ui.container.MainScreen;
import net.rim.device.api.ui.component.RichTextField;
import net.rim.device.api.system.ControlledAccess;
import net.rim.device.api.system.CodeSigningKey;
import net.rim.device.api.system.EventLogger;

/**
 * JvmProbe6 v1.0.0
 *
 * Completes the run-time gate map. JvmProbe5 pinned CodeSigningKey.get as
 * uncatchably denied; this probe (a) reads actual EventLogger semantics and
 * (b) tests ControlledAccess.verifySignatures, then (c) publishes the
 * accumulated results by deliberately throwing an uncaught RuntimeException
 * whose MESSAGE carries the values (the only channel an unsigned module has:
 * EventLogger silently no-ops and the screen is torn down when the app dies).
 *
 * Ordering: safe first (m1/m2), risky last (m3). If the app dies in m3, the
 * uncaught log frame names m3 => ControlledAccess is gated too. If it reaches
 * the dump, the RuntimeException message carries every result string.
 */
public class JvmProbe6 extends UiApplication {

    private static final long GUID = 0x4A564D50524F4236L; // "JVMPROB6"

    private final StringBuffer _sb = new StringBuffer();
    private final StringBuffer _res = new StringBuffer();
    private MainScreen _sc;

    public static void main(String[] args) {
        new JvmProbe6().enterEventDispatcher();
    }

    public JvmProbe6() {
        _sc = new MainScreen();
        _sc.setTitle("JVM Probe6 v1.0.0");
        pushScreen(_sc);
        line("JvmProbe6 start");
        Thread t = new Thread(new Runnable() { public void run() { steps(); } });
        t.start();
    }

    private void line(final String s) {
        _sb.append(s).append('\n');
        final RichTextField f = new RichTextField(s.length() == 0 ? " " : s);
        invokeLater(new Runnable() { public void run() { try { _sc.add(f); } catch (Throwable ignore) {} } });
    }

    private void sleep(long ms) { try { Thread.sleep(ms); } catch (Throwable t) {} }

    // safe steps ------------------------------------------------------------
    private String m1() { return "reg=" + EventLogger.register(GUID, "jvmprobe6", EventLogger.ALWAYS_LOG); }
    private String m2() { return "rname=" + EventLogger.getRegisteredAppName(GUID) + ",rvt=" + EventLogger.getRegisteredViewerType(GUID); }

    // risky step ------------------------------------------------------------
    private String m3() { return "caRRT=" + ControlledAccess.verifySignatures(true, CodeSigningKey.RRT_SIGNER_ID); }

    private void runStep(String tag, Step s) {
        line(">> " + tag);
        sleep(500);
        try { String r = s.go(); _res.append(tag).append(" => ").append(r).append(" | "); line("   " + r); sleep(500); }
        catch (Throwable t) { _res.append(tag).append(" => EX ").append(t.getClass().getName()).append(" | "); line("   EX " + t.getClass().getName()); sleep(500); }
    }

    private interface Step { String go(); }

    private void steps() {
        sleep(1000);
        runStep("m1 EventLogger.register", new Step() { public String go() { return m1(); } });
        runStep("m2 EventLogger.getRegistered*", new Step() { public String go() { return m2(); } });
        runStep("m3 ControlledAccess.verifySignatures", new Step() { public String go() { return m3(); } });

        line(">> dump");
        sleep(500);
        throw new RuntimeException("RESULT " + _res.toString());
    }
}
