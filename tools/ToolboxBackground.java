import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Makes the pattern behind the Dessert Toolbox's pages from tools/toolbox-desserts.jpg: each dessert cut out of the picture, on a see-through
 * tile whose edges fit together (drawable-nodpi/dessert_pattern.png), and the same for the dark theme (drawable-night-nodpi): lightness turned
 * round, colours kept. ui/Backdrop.java draws it, faintly.
 *   java tools/ToolboxBackground.java      (from the repository's folder; JDK 17+, nothing else)
 */
public class ToolboxBackground {
    static final String RES = "updater-app/res/";
    static final Color PAPER = new Color(0xFA, 0xF9, 0xF4);
    /** The tile: 9 x 4 places of 198 pixels, 1.5 pixels to the dp (Backdrop.SCALE). */
    static final int CELL = 198, COLS = 9, ROWS = 4, SIZE = 126;

    /** Where each dessert is in the picture (x, y, width, height). */
    static final int[][] CUT = {
            {45, 32, 158, 206},    // cupcake
            {464, 36, 218, 170},   // eclair
            {901, 33, 183, 220},   // gingerbread man
            {36, 228, 226, 194},   // ice cream sandwich
            {76, 390, 200, 170},   // lollipop
            {698, 41, 167, 204},   // sundae
            {246, 565, 203, 160},  // pie
            {1104, 539, 204, 186}, // pineapple cake
            {247, 33, 181, 181},   // doughnut
            {1122, 32, 185, 232},  // honeycomb
            {873, 552, 197, 176},  // tiramisu
            {356, 183, 136, 131},  // jelly bean
            {997, 428, 205, 152},  // nougat
            {38, 569, 180, 157},   // cookie
            {489, 535, 176, 188},  // cake
            {1064, 219, 243, 239}, // chocolate
            {378, 460, 140, 145},  // marshmallow
            {703, 511, 147, 213}}; // snow cone
    static final int[][] STARS = {{616, 180, 31, 27}, {864, 260, 36, 38}, {288, 273, 29, 30}, {1084, 57, 28, 29}, {1256, 276, 29, 28}, {965, 464, 27, 26}};

    public static void main(String[] a) throws Exception {
        BufferedImage src = ImageIO.read(new File("tools/toolbox-desserts.jpg"));
        int w = COLS * CELL, h = ROWS * CELL;
        BufferedImage tile = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = tile.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        java.util.Random by = new java.util.Random(86);   // always the same pattern
        for (int row = 0; row < ROWS; row++) for (int col = 0; col < COLS; col++) {
            int n = (row * COLS + col + (row >= 2 ? 4 : 0)) % CUT.length;   // the second time in other columns
            int[] c = CUT[n], st = STARS[(row * 5 + col) % STARS.length];
            double x = (col + (row % 2) / 2.0 + .25) * CELL + by.nextInt(21) - 10, y = (row + .5) * CELL + by.nextInt(21) - 10;
            around(g, cut(src, c, true), x, y, SIZE / (double) Math.max(c[2], c[3]), Math.toRadians(by.nextInt(29) - 14), w, h);
            around(g, cut(src, new int[] {st[0] - 3, st[1] - 3, st[2] + 6, st[3] + 6}, false), x + CELL / 2.0, y - CELL * .42, .8, 0, w, h);
        }
        g.dispose();
        write(tile, "drawable-nodpi/dessert_pattern.png");
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = tile.getRGB(x, y);
            tile.setRGB(x, y, c & 0xFF000000 | turn(c) & 0xFFFFFF);
        }
        write(tile, "drawable-night-nodpi/dessert_pattern.png");
    }

    /** Draws it with its middle at x, y, and again on the other side where it crosses the tile's edge. */
    static void around(Graphics2D g, BufferedImage i, double x, double y, double scale, double turn, int w, int h) {
        for (int dx = -w; dx <= w; dx += w) for (int dy = -h; dy <= h; dy += h) {
            java.awt.geom.AffineTransform t = java.awt.geom.AffineTransform.getTranslateInstance(x + dx, y + dy);
            t.rotate(turn);
            t.scale(scale, scale);
            t.translate(-i.getWidth() / 2.0, -i.getHeight() / 2.0);
            g.drawImage(i, t, null);
        }
    }

    /** A box of the picture without its paper; alone: only the biggest shape in it, not the edges of its neighbours. */
    static BufferedImage cut(BufferedImage src, int[] p, boolean alone) {
        int w = p[2], h = p[3];
        boolean[] keep = alone ? biggest(src, p[0], p[1], w, h) : null;
        BufferedImage cut = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = src.getRGB(p[0] + x, p[1] + y);
            int alpha = Math.max(0, Math.min(255, (ink(c) - 8) * 32));   // the paper itself is left out, with a soft edge
            if (keep != null && !keep[y * w + x]) alpha = 0;
            cut.setRGB(x, y, alpha << 24 | c & 0xFFFFFF);
        }
        return cut;
    }

    /** How far a colour is from the paper. */
    static int ink(int c) {
        return Math.abs((c >> 16 & 255) - PAPER.getRed()) + Math.abs((c >> 8 & 255) - PAPER.getGreen()) + Math.abs((c & 255) - PAPER.getBlue());
    }

    static boolean[] biggest(BufferedImage src, int x0, int y0, int w, int h) {
        int[] group = new int[w * h];
        int n = 0, best = 0, most = 0;
        java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
        for (int i = 0; i < w * h; i++) {
            if (group[i] != 0 || ink(src.getRGB(x0 + i % w, y0 + i / w)) <= 14) continue;
            int size = 0;
            group[i] = ++n;
            todo.add(i);
            while (!todo.isEmpty()) {
                int k = todo.poll(), x = k % w, y = k / w;
                size++;
                for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int a = x + d[0], b = y + d[1], z = b * w + a;
                    if (a < 0 || b < 0 || a >= w || b >= h || group[z] != 0 || ink(src.getRGB(x0 + a, y0 + b)) <= 14) continue;
                    group[z] = n;
                    todo.add(z);
                }
            }
            if (size > most) { most = size; best = n; }
        }
        boolean[] r = new boolean[w * h];
        for (int i = 0; i < w * h; i++) if (group[i] == best) for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {   // its soft edge
            int x = i % w + dx, y = i / w + dy;
            if (x >= 0 && y >= 0 && x < w && y < h) r[y * w + x] = true;
        }
        return r;
    }

    /** A colour with its lightness turned round (Oklab): paper becomes nearly black, dark lines become light, the hue stays. */
    static int turn(int c) {
        double r = lin(c >> 16 & 255), g = lin(c >> 8 & 255), b = lin(c & 255);
        double l = Math.cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b), m = Math.cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b),
                s = Math.cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b);
        double L = .2104542553 * l + .7936177850 * m - .0040720468 * s, A = 1.9779984951 * l - 2.4285922050 * m + .4505937099 * s,
                B = .0259040371 * l + .7827717662 * m - .8086757660 * s;
        double t = Math.max(0, .98 - L);
        L = .19 + 1.02 * t;                       // paper .98 -> .19, the title's dark green -> nearly white
        double k = 1.0 + .5 * Math.max(0, 1 - t / .25);   // the pale shapes behind the desserts need more colour in the dark
        if (t < .015) k = .6;                     // the paper itself stays grey
        A *= k;
        B *= k;
        L = Math.min(.96, L);
        l = L + .3963377774 * A + .2158037573 * B;
        m = L - .1055613458 * A - .0638541728 * B;
        s = L - .0894841775 * A - 1.2914855480 * B;
        l = l * l * l; m = m * m * m; s = s * s * s;
        return 255 << 24 | gam(4.0767416621 * l - 3.3077115913 * m + .2309699292 * s) << 16 | gam(-1.2684380046 * l + 2.6097574011 * m - .3413193965 * s) << 8
                | gam(-.0041960863 * l - .7034186147 * m + 1.7076147010 * s);
    }

    static double lin(int v) { double x = v / 255.0; return x <= .04045 ? x / 12.92 : Math.pow((x + .055) / 1.055, 2.4); }

    static int gam(double x) {
        x = Math.max(0, Math.min(1, x));
        return (int) Math.round(255 * (x <= .0031308 ? 12.92 * x : 1.055 * Math.pow(x, 1 / 2.4) - .055));
    }

    /** As a PNG with 256 colours (a third of the size): the fullest box of colours is halved until there are enough. */
    static void write(BufferedImage i, String name) throws Exception {
        int w = i.getWidth(), h = i.getHeight();
        java.util.Map<Integer, Integer> count = new java.util.HashMap<>();   // colours, 5 bits a channel -> how often
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) count.merge(coarse(i.getRGB(x, y)), 1, Integer::sum);
        java.util.List<java.util.List<Integer>> boxes = new java.util.ArrayList<>();
        count.remove(0);
        boxes.add(new java.util.ArrayList<>(count.keySet()));
        while (boxes.size() < 255) {
            int which = -1, shift = 0;
            double most = 0;
            for (int b = 0; b < boxes.size(); b++) {
                long n = 0;
                for (int c : boxes.get(b)) n += count.get(c);
                for (int sh = 0; sh < 32; sh += 8) {
                    int lo = 255, hi = 0;
                    for (int c : boxes.get(b)) { lo = Math.min(lo, c >>> sh & 255); hi = Math.max(hi, c >>> sh & 255); }
                    double v = (hi - lo) * Math.sqrt(n);
                    if (v > most) { most = v; which = b; shift = sh; }
                }
            }
            if (which < 0) break;
            java.util.List<Integer> box = boxes.get(which);
            final int sh = shift;
            box.sort(java.util.Comparator.comparingInt((Integer c) -> c >>> sh & 255).thenComparing(c -> c));
            int lo = box.get(0) >>> sh & 255, hi = box.get(box.size() - 1) >>> sh & 255, at = 1;
            while ((box.get(at) >>> sh & 255) <= (lo + hi) / 2) at++;
            boxes.add(new java.util.ArrayList<>(box.subList(at, box.size())));
            boxes.set(which, new java.util.ArrayList<>(box.subList(0, at)));
        }
        int[] palette = new int[256];   // 0: nothing there
        java.util.Map<Integer, Integer> place = new java.util.HashMap<>();
        place.put(0, 0);
        for (int b = 0; b < boxes.size(); b++) {
            long n = 0;
            long[] sum = new long[4];
            for (int c : boxes.get(b)) {
                int k = count.get(c);
                n += k;
                for (int ch = 0; ch < 4; ch++) sum[ch] += (long) k * (c >>> 8 * ch & 255);
                place.put(c, b + 1);
            }
            for (int ch = 0; ch < 4; ch++) palette[b + 1] |= (int) (sum[ch] / n) << 8 * ch;
        }
        BufferedImage o = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, new java.awt.image.IndexColorModel(8, 256, palette, 0, true, -1, java.awt.image.DataBuffer.TYPE_BYTE));
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) o.getRaster().setSample(x, y, 0, place.get(coarse(i.getRGB(x, y))));
        File f = new File(RES + name);
        f.getParentFile().mkdirs();
        ImageIO.write(o, "png", f);
        System.out.println(name + " " + f.length() + " bytes");
    }

    static int coarse(int c) {
        return (c >>> 24) < 16 ? 0 : c & 0xF8F8F8F8 | 0x04040404 | ((c >>> 24) >= 0xF8 ? 0xFF000000 : 0);
    }
}
