package jvmprobe5;

import net.rim.device.api.ui.UiApplication;
import net.rim.device.api.ui.container.MainScreen;
import net.rim.device.api.ui.component.RichTextField;
import net.rim.device.api.system.ControlledAccess;
import net.rim.device.api.system.CodeSigningKey;
import net.rim.device.api.system.EventLogger;

/**
 * JvmProbe5 v1.0.0
 *
 * Pins the exact API call that raises the session34/35 runtime fault.
 *
 * Unlike JvmProbe3 (all calls inside one method "steps"), each risky call lives
 * in its OWN named method (n1..n6) and the try/catch stays in the caller. Two
 * things are learned at once:
 *   1. If the VM's denial is a per-method (verify/link) fault, moving the call
 *      across a method boundary lets the caller's catch(Throwable) catch it and
 *      the app survives -> on-screen results readable by screenshot.
 *   2. If it is uncatchable, the uncaught exception is auto-logged (type:3) and
 *      the stack NAMES the faulting method (e.g. "JvmProbe5.n4"), so the exact
 *      gated API is identified even though the app dies.
 *
 * The module references ONLY secureIndex==255 classes so it links cleanly.
 * Baseline n1/n2 call KNOWN-reachable natives/methods to test whether the gate
 * is "all native methods" or only a specific secure API set.
 */
public class JvmProbe5 extends UiApplication {

    private static final long GUID = 0x4A564D50524F4235L; // "JVMPROB5"

    private final StringBuffer _sb = new StringBuffer();
    private MainScreen _sc;

    public static void main(String[] args) {
        new JvmProbe5().enterEventDispatcher();
    }

    public JvmProbe5() {
        _sc = new MainScreen();
        _sc.setTitle("JVM Probe5 v1.0.0");
        pushScreen(_sc);
        line("JvmProbe5 start " + System.currentTimeMillis());
        Thread t = new Thread(new Runnable() { public void run() { steps(); } });
        t.start();
    }

    private void line(final String s) {
        _sb.append(s).append('\n');
        final RichTextField f = new RichTextField(s.length() == 0 ? " " : s);
        invokeLater(new Runnable() { public void run() { try { _sc.add(f); } catch (Throwable ignore) {} } });
    }

    private void pre(String s) { line(">> " + s); sleep(600); }
    private void post(String s) { line("   " + s); sleep(400); }

    private static String tn(Throwable t) {
        String m = t.getMessage();
        return t.getClass().getName() + (m == null ? "" : (": " + m));
    }

    private void sleep(long ms) { try { Thread.sleep(ms); } catch (Throwable t) {} }

    // --- baseline: reachable on any module ---
    private long n1() { return System.currentTimeMillis(); }       // native, 255
    private String n2() { return Integer.toHexString(0xDEADBEEF); }// lib

    // --- secure-ish APIs, all secureIndex==255 ---
    private boolean n3() { return EventLogger.register(GUID, "jvmprobe5", EventLogger.ALWAYS_LOG); }
    private void n4() { EventLogger.logEvent(GUID, "hi".getBytes(), EventLogger.ALWAYS_LOG); }
    private String n5() { CodeSigningKey k = CodeSigningKey.get(CodeSigningKey.RRT_SIGNER_ID, 0); return k == null ? "null" : ("signerId=" + k.getSignerId()); }
    private boolean n6() { return ControlledAccess.verifySignatures(true, CodeSigningKey.RRT_SIGNER_ID); }

    private void run1(String tag, Runnable r) {
        pre(tag);
        try { r.run(); post("ok"); }
        catch (Throwable t) { post("EX " + tn(t)); }
    }

    private void steps() {
        run1("n0 noop", new Runnable() { public void run() { } });

        pre("n1 System.currentTimeMillis (native)");
        try { post("ok " + n1()); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n2 Integer.toHexString (lib)");
        try { post("ok 0x" + n2()); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n3 EventLogger.register");
        try { post("ok " + n3()); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n4 EventLogger.logEvent");
        try { n4(); post("ok"); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n5 CodeSigningKey.get");
        try { post("ok " + n5()); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n6 ControlledAccess.verifySignatures");
        try { post("ok " + n6()); } catch (Throwable t) { post("EX " + tn(t)); }

        pre("n7 done");
        post("END (app still running)");
    }
}
