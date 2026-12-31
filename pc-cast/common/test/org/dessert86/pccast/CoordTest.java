package org.dessert86.pccast;

/** Tests the per-mille -> absolute (0..32767) coordinate scaling and the inject opcode round-trip. */
public class CoordTest {
    static int fails = 0;
    static void check(String m, boolean c) { if (c) System.out.println("ok - " + m); else { System.out.println("FAIL: " + m); fails++; } }

    public static void main(String[] a) {
        check("toAbs 0", Coord.toAbs(0) == 0);
        check("toAbs 1000", Coord.toAbs(1000) == 32767);
        check("toAbs 500", Coord.toAbs(500) == 16384);
        check("toAbs clamps negative", Coord.toAbs(-5) == 0);
        check("toAbs clamps over 1000", Coord.toAbs(1500) == 32767);

        Proto.Inject in = Proto.decodeInject(Proto.encodeInject(Proto.ACTION_DOWN, 100, 32767));
        check("inject action", in.action == Proto.ACTION_DOWN);
        check("inject absX", in.absX == 100);
        check("inject absY", in.absY == 32767);

        System.out.println(fails == 0 ? "PCCAST_COORD_TEST_PASS" : ("PCCAST_COORD_TEST_FAIL " + fails));
        if (fails != 0) System.exit(1);
    }
}
