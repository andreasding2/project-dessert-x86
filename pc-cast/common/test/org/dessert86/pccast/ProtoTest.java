package org.dessert86.pccast;

/**
 * Plain-Java tests of the PC Cast wire protocol (pure Java, no Android, no network).
 * Run by tools/test_pccast_core.sh. Prints one line per check; any FAIL exits the suite non-zero.
 */
public class ProtoTest {
    static int fails = 0;
    static void ok(String m) { System.out.println("ok - " + m); }
    static void bad(String m) { System.out.println("FAIL: " + m); fails++; }
    static void check(String m, boolean c) { if (c) ok(m); else bad(m); }
    interface Body { void run() throws Exception; }
    static void throwsWith(String m, String needle, Body b) {
        try { b.run(); bad(m + " (no error)"); }
        catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains(needle)) ok(m);
            else bad(m + " (wrong error: " + e + ")");
        }
    }
    static boolean eq(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    public static void main(String[] a) {
        // hello round-trip
        Hello h = Proto.decodeHello(Proto.encodeHello(123456));
        check("hello version", h.version == 1);
        check("hello code", h.code == 123456);

        // magic prefix
        byte[] hello = Proto.encodeHello(1);
        byte[] magic = "DCAST1".getBytes();
        boolean pre = true;
        for (int i = 0; i < magic.length; i++) if (hello[i] != magic[i]) pre = false;
        check("hello starts with magic", pre);

        // bad magic / short / bad version
        byte[] flipped = Proto.encodeHello(7); flipped[0] ^= 0x5A;
        throwsWith("hello bad magic rejected", "bad magic", () -> Proto.decodeHello(flipped));
        throwsWith("hello short rejected", "short", () -> Proto.decodeHello(new byte[]{1, 2, 3}));
        byte[] badVer = Proto.encodeHello(7); badVer[6] = 2;
        throwsWith("hello bad version rejected", "bad version", () -> Proto.decodeHello(badVer));

        // hello reply
        Proto.HelloReply r = Proto.decodeHelloReply(Proto.encodeHelloReply(true, 2256, 1504));
        check("reply ok", r.ok);
        check("reply width", r.width == 2256);
        check("reply height", r.height == 1504);

        // frame header
        FrameHeader fh = Proto.decodeFrameHeader(Proto.encodeFrameHeader(Proto.TYPE_FRAME, 40000));
        check("frame header type", fh.type == Proto.TYPE_FRAME);
        check("frame header len", fh.len == 40000);

        // frame payload
        Proto.Frame f = Proto.decodeFramePayload(Proto.encodeFramePayload(1234567L, true, new byte[]{1, 2, 3}));
        check("frame pts", f.ptsUs == 1234567L);
        check("frame keyframe", f.keyframe);
        check("frame avc", eq(f.avc, new byte[]{1, 2, 3}));

        // touch
        Touch t = Proto.decodeTouch(Proto.encodeTouch(Proto.ACTION_MOVE, 0, 1000, 0));
        check("touch action", t.action == Proto.ACTION_MOVE);
        check("touch pid", t.pointerId == 0);
        check("touch x", t.xPerMille == 1000);
        check("touch y", t.yPerMille == 0);
        throwsWith("touch short rejected", "short", () -> Proto.decodeTouch(new byte[]{1, 2, 3}));

        System.out.println(fails == 0 ? "PCCAST_PROTO_TEST_PASS" : ("PCCAST_PROTO_TEST_FAIL " + fails));
        if (fails != 0) System.exit(1);
    }
}
