import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.*;
import javax.imageio.stream.FileImageOutputStream;

/**
 * Makes the Dessert Toolbox's other banners from its picture, updater-app/res/drawable-nodpi/dessert_header.jpg (16:9, light):
 * dessert_strip.jpg (the same desserts around the same title, 2400x420, for wide windows) and both for the dark theme (drawable-night-nodpi):
 * lightness turned round, colours kept.
 *   java tools/ToolboxBanner.java      (from the repository's folder; JDK 17+, nothing else)
 */
public class ToolboxBanner {
    static final String RES = "updater-app/res/";
    static final Color PAPER = new Color(0xFA, 0xF9, 0xF4);

    /** Where each dessert is in the picture (x, y, width, height), and the middle, scale of its place in the strip. */
    static final double[][] PUT = {
            {45, 32, 158, 206, 95, 112, .88},      // cupcake
            {247, 33, 181, 181, 275, 105, .88},    // doughnut
            {464, 36, 218, 170, 480, 100, .85},    // eclair
            {356, 183, 136, 131, 655, 80, .80},    // jelly bean
            {76, 390, 200, 170, 110, 312, .92},    // lollipop
            {36, 228, 226, 194, 305, 308, .84},    // ice cream sandwich
            {246, 565, 203, 160, 500, 318, .92},   // pie
            {378, 460, 140, 145, 680, 318, .85},   // marshmallow
            {698, 41, 167, 204, 1740, 110, .85},   // sundae
            {901, 33, 183, 220, 1910, 112, .82},   // gingerbread man
            {1122, 32, 185, 232, 2095, 116, .82},  // honeycomb
            {1064, 219, 243, 239, 2290, 118, .80}, // chocolate
            {703, 511, 147, 213, 1725, 312, .84},  // snow cone
            {873, 552, 197, 176, 1880, 316, .90},  // tiramisu
            {997, 428, 205, 152, 2055, 325, .84},  // nougat
            {1104, 539, 204, 186, 2255, 322, .86}, // pineapple cake
            {489, 535, 176, 188, 1200, 0, 0},      // cake: no room beside the title
            {38, 562, 180, 164, 1200, 0, 0}};      // cookie: the same
    /** The two lines of the title; all of what is in these boxes is kept. */
    static final double[][] TITLE = {{290, 330, 764, 112, 1200, 172, 1.05}, {556, 440, 232, 60, 1200, 266, 1.05}};

    public static void main(String[] a) throws Exception {
        BufferedImage src = ImageIO.read(new File(RES + "drawable-nodpi/dessert_header.jpg"));
        BufferedImage strip = new BufferedImage(2400, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = strip.createGraphics();
        g.setColor(PAPER);
        g.fillRect(0, 0, 2400, 420);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        for (double[] p : PUT) if (p[6] > 0) put(g, src, p, true);
        for (double[] p : TITLE) put(g, src, p, false);
        // the picture's own stars, where the strip has gaps
        double[][] stars = {{616, 180, 31, 27, 190, 205, 1}, {864, 260, 36, 38, 395, 205, 1}, {288, 273, 29, 30, 590, 195, 1}, {1084, 57, 28, 29, 1000, 70, 1},
                {1256, 276, 29, 28, 1420, 60, 1}, {965, 464, 27, 26, 1010, 365, 1}, {872, 483, 53, 13, 1410, 360, 1},
                {288, 273, 29, 30, 1815, 212, 1}, {1084, 57, 28, 29, 1995, 215, 1}, {616, 180, 31, 27, 2170, 232, 1}};
        for (double[] p : stars) put(g, src, new double[] {p[0] - 3, p[1] - 3, p[2] + 6, p[3] + 6, p[4], p[5], p[6]}, false);
        g.dispose();
        new File(RES + "drawable-night-nodpi").mkdirs();
        write(strip, "drawable-nodpi/dessert_strip.jpg");
        write(dark(strip), "drawable-night-nodpi/dessert_strip.jpg");
        write(dark(src), "drawable-night-nodpi/dessert_header.jpg");
        System.out.printf("dark background %06X%n", turn(PAPER.getRGB()) & 0xFFFFFF);
    }

    /** Draws a box of the picture without its paper; alone: only the biggest shape in it, not the edges of its neighbours. */
    static void put(Graphics2D g, BufferedImage src, double[] p, boolean alone) {
        int w = (int) p[2], h = (int) p[3];
        boolean[] keep = alone ? biggest(src, (int) p[0], (int) p[1], w, h) : null;
        BufferedImage cut = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = src.getRGB((int) p[0] + x, (int) p[1] + y);
            int d = ink(c);
            int alpha = Math.max(0, Math.min(255, (d - 8) * 32));   // the paper itself is left out, with a soft edge
            if (keep != null && !keep[y * w + x]) alpha = 0;
            cut.setRGB(x, y, alpha << 24 | c & 0xFFFFFF);
        }
        int dw = (int) Math.round(w * p[6]), dh = (int) Math.round(h * p[6]);
        g.drawImage(cut, (int) p[4] - dw / 2, (int) p[5] - dh / 2, dw, dh, null);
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

    static BufferedImage dark(BufferedImage s) {
        BufferedImage r = new BufferedImage(s.getWidth(), s.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < s.getHeight(); y++) for (int x = 0; x < s.getWidth(); x++) r.setRGB(x, y, turn(s.getRGB(x, y)));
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

    static void write(BufferedImage i, String name) throws Exception {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(.9f);
        File f = new File(RES + name);
        f.delete();
        try (FileImageOutputStream o = new FileImageOutputStream(f)) {
            w.setOutput(o);
            w.write(null, new IIOImage(i, null, null), p);
        }
        w.dispose();
        System.out.println(name + " " + f.length() + " bytes");
    }
}
