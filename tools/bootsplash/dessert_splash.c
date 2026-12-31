/* dessert-splash: the full-screen "Installing update" screen of stage0, unless Toolbox > Settings > Display >
 * "Start screen" is on Text (LEGACY_BOOT_SCREEN=1 in dessert.cfg). usb/sysupdate.sh starts it while it installs, undoes or
 * refuses an update and tells it what to show through a small status file; it draws on the framebuffer simpledrm gives stage0
 * (/dev/fb0) and puts the console in graphics mode meanwhile. Look: the layout of docs/bootscreen-preview.html in the colours of
 * the Toolbox's icon, with its desserts behind (owner, 2026-12-31). Built static by tools/build_splash.sh into usb/installer/bin/dessert-splash; tested by
 * tools/test_splash.sh.
 *
 *   dessert-splash version                                  the sha256 of the sources it was built from
 *   dessert-splash run STATUS                               draw until SIGTERM/SIGINT (SPLASH_FB, SPLASH_TTY override the devices)
 *   dessert-splash start                                    the start screen, until Android draws (SPLASH_VCS too)
 *   dessert-splash render STATUS OUT.ppm WIDTH HEIGHT SECS  one frame, SECS after start, as a PPM (tests and previews)
 *   dessert-splash panel DIR, panel-render, text            the installer's screens: panel.c, which this file includes
 *
 * STATUS: key=value lines, rewritten whole (written to STATUS.part and renamed), read again when it changes:
 *   mode=progress|done|error   title=  text=  footer=  from=N  to=N   (percent: the bar creeps from `from` towards `to`, never
 *   past it, while a step runs; from=to=N is an exact value). done fills the bar, then shows a check and title/text; error
 *   shows a mark and title/text at once; mode=start is the start screen (render only). Anything it cannot use is ignored: a broken status file never stops an update.
 *
 * start: the icon and a moving line from usb/early_patch.sh on, while the drivers load and Android starts. It outlives stage0
 * (switch_root moves /dev, so it keeps that folder open) and changes to the new framebuffer when a graphics driver replaces
 * simpledrm. It ends by itself: when another program has the display (Android's SurfaceFlinger; FBIOPAN_DISPLAY says EBUSY), a few
 * seconds later so the last picture stays until Android's first; at once when anybody writes on the text console (stage0's failure
 * screen, a shell), which is then shown; and after two minutes in any case. */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <linux/kd.h>
#include <math.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include "assets.h"

#ifndef DESSERT_SRC_SHA
#define DESSERT_SRC_SHA "unknown"
#endif

enum { F_TITLE, F_BODY, F_STATUS, F_SMALL };
typedef struct { float r, g, b; } rgb;
/* the colours of the Toolbox's icon in the dark: blue frosting, amber toolbox, cherry (only for what went wrong) */
static const rgb C_BG = {16, 22, 31}, C_INK = {230, 236, 244}, C_MUT = {161, 174, 191}, C_ACC = {166, 200, 245},
                 C_AMBER = {240, 201, 138}, C_CHERRY = {232, 131, 138}, C_PALE = {214, 228, 247}, C_WHITE = {255, 255, 255};

/* ------------------------------------------------------------------------------------------------ canvas */
static int W, H;
static uint32_t *bg, *cv;        /* background (drawn once) and the frame being drawn, 0x00RRGGBB */
static float GA = 1;             /* global alpha: the view being faded */
static const scale_t *SC;
static float S;

static inline float clampf(float v, float a, float b) { return v < a ? a : v > b ? b : v; }
static inline rgb mix(rgb a, rgb b, float t) { return (rgb){a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t}; }

static inline void put(int x, int y, rgb c, float a) {
    if ((unsigned)x >= (unsigned)W || (unsigned)y >= (unsigned)H) return;
    a *= GA;
    if (a <= 0.002f) return;
    if (a > 1) a = 1;
    uint32_t *p = &cv[y * W + x], d = *p;
    float dr = d >> 16 & 255, dg = d >> 8 & 255, db = d & 255;
    int r = (int)(dr + (c.r - dr) * a + .5f), g = (int)(dg + (c.g - dg) * a + .5f), b = (int)(db + (c.b - db) * a + .5f);
    *p = (uint32_t)(r << 16 | g << 8 | b);
}

static void draw_img(const img_t *im, int x0, int y0, float alpha) {
    for (int y = 0; y < im->h; y++)
        for (int x = 0; x < im->w; x++) {
            uint32_t s = img_pool[im->off + (unsigned)(y * im->w + x)];
            float sa = (s >> 24) / 255.f;
            if (sa <= 0) continue;
            /* premultiplied: un-premultiply and blend */
            rgb c = {(s >> 16 & 255) / sa, (s >> 8 & 255) / sa, (s & 255) / sa};
            put(x0 + x, y0 + y, c, sa * alpha);
        }
}

static float text_w(int f, const char *t, float track) {
    const font_t *fo = &SC->font[f];
    float w = 0;
    int n = 0;
    for (; *t; t++, n++) {
        unsigned ch = (unsigned char)*t;
        if (ch < 32 || ch > 126) ch = '?';
        w += fo->g[ch - 32].adv64 / 64.f;
    }
    return n ? w + track * (n - 1) : 0;
}

static void draw_text(int f, const char *t, float x, int base, rgb c, float alpha, float track) {
    const font_t *fo = &SC->font[f];
    for (; *t; t++) {
        unsigned ch = (unsigned char)*t;
        if (ch < 32 || ch > 126) ch = '?';
        const glyph_t *g = &fo->g[ch - 32];
        int gx = (int)lroundf(x) + g->left, gy = base + g->top;
        for (int y = 0; y < g->h; y++)
            for (int i = 0; i < g->w; i++) {
                unsigned char cov = glyph_pool[g->off + (unsigned)(y * g->w + i)];
                if (cov) put(gx + i, gy + y, c, alpha * cov / 255.f);
            }
        x += g->adv64 / 64.f + track;
    }
}

/* text cut to fit `maxw` with "..." */
static void fit(char *out, size_t n, int f, const char *t, float maxw) {
    if (out != t) snprintf(out, n, "%s", t);
    if (text_w(f, out, 0) <= maxw) return;
    size_t l = strlen(out);
    if (n < 4) return;
    if (l > n - 4) l = n - 4;
    while (l > 0) {
        l--;
        while (l > 0 && out[l - 1] == ' ') l--;
        memcpy(out + l, "...", 4);
        if (text_w(f, out, 0) <= maxw) return;
    }
}

/* soft round glow */
static void glow(float cx, float cy, float sigma, rgb c, float a) {
    int r = (int)(sigma * 3), x0 = (int)cx - r, y0 = (int)cy - r;
    float col[2 * r + 1];   /* e^-(x2+y2) = e^-x2 * e^-y2: one line of them is enough */
    for (int i = 0; i <= 2 * r; i++) { float d = x0 + i + .5f - cx; col[i] = expf(-d * d / (2 * sigma * sigma)); }
    for (int j = 0; j <= 2 * r; j++) {
        float d = y0 + j + .5f - cy, k = a * expf(-d * d / (2 * sigma * sigma));
        for (int i = 0; i <= 2 * r; i++) put(x0 + i, y0 + j, c, k * col[i]);
    }
}

/* distance from a pixel centre to a horizontal capsule (x0..x1, centre cy, radius r), minus r */
static inline float capsule_d(float px, float py, float x0, float x1, float cy, float r) {
    float ax = x0 + r, bx = x1 - r;
    if (bx < ax) ax = bx = (x0 + x1) / 2;
    float qx = px < ax ? ax : px > bx ? bx : px;
    float dx = px - qx, dy = py - cy;
    return sqrtf(dx * dx + dy * dy) - r;
}

/* ------------------------------------------------------------------------------------------------ background */
/* The Toolbox's desserts at a place given in units of 1080p, averaged over a pixel; none behind the words in the middle. */
static rgb desserts(rgb c, int x, int y) {
    float ex = (x - W / 2.f) / (330 * S), ey = (y - H / 2.f) / (270 * S), far = clampf((sqrtf(ex * ex + ey * ey) - 1) / .5f, 0, 1);
    if (far <= 0) return c;
    float r = 0, g = 0, b = 0, a = 0, k = TILE_SCALE / S;
    for (int i = 0; i < 4; i++) {
        int tx = (int)((x + .25f + .5f * (i & 1)) * k) % TILE_W, ty = (int)((y + .25f + .5f * (i >> 1)) * k) % TILE_H;
        unsigned p = tile_colour[tile[ty * TILE_W + tx]];
        float pa = (p >> 24) / 1020.f;
        r += pa * (p >> 16 & 255);
        g += pa * (p >> 8 & 255);
        b += pa * (p & 255);
        a += pa;
    }
    if (a <= 0) return c;
    return mix(c, (rgb){r / a, g / a, b / a}, a * .34f * far);
}

static void make_bg(void) {
    static const float bayer[4][4] = {{0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}};
    float g1x = W / 2.f, g1y = 60 * S, g1s = 300 * S;
    float g2x = W * .82f - 260 * S, g2y = H + 20 * S, g2s = 250 * S;
    float vx = W / 2.f, vy = H / 2.f, vmax = sqrtf(vx * vx + vy * vy);
    for (int y = 0; y < H; y++)
        for (int x = 0; x < W; x++) {
            float d1 = ((x - g1x) * (x - g1x) + (y - g1y) * (y - g1y)) / (g1s * g1s);
            float d2 = ((x - g2x) * (x - g2x) + (y - g2y) * (y - g2y)) / (g2s * g2s);
            float a1 = .24f * expf(-d1), a2 = .14f * expf(-d2);
            rgb c = mix(C_BG, C_ACC, a1);
            c = mix(c, C_AMBER, a2);
            c = desserts(c, x, y);
            float v = sqrtf((x - vx) * (x - vx) + (y - vy) * (y - vy)) / vmax;
            float t = clampf((v - .3f) / .7f, 0, 1);
            float k = 1 - .55f * t * t * (3 - 2 * t);
            float dth = bayer[y & 3][x & 3] / 16.f;
            int r = (int)clampf(c.r * k + dth, 0, 255), g = (int)clampf(c.g * k + dth, 0, 255), b = (int)clampf(c.b * k + dth, 0, 255);
            bg[y * W + x] = (uint32_t)(r << 16 | g << 8 | b);
        }
}

/* ------------------------------------------------------------------------------------------------ state */
typedef struct {
    char mode[16], title[160], text[400], footer[120];
    float from, to;
} status_t;
static status_t st;
static float t_status;           /* time the status was read */
static float disp;               /* the bar as drawn, 0..100 */
static float t_done = -1;        /* time the done/error view started fading in */
static char shown_text[400], old_text[400];
static float t_text = -10;       /* time the status line last changed */

static void parse_status(const char *path, float now) {
    FILE *f = fopen(path, "r");
    if (!f) return;
    status_t n = {"progress", "Installing update", "", "", 0, 0};
    char line[600];
    while (fgets(line, sizeof line, f)) {
        line[strcspn(line, "\r\n")] = 0;
        char *v = strchr(line, '=');
        if (!v) continue;
        *v++ = 0;
        if (!strcmp(line, "mode")) snprintf(n.mode, sizeof n.mode, "%s", v);
        else if (!strcmp(line, "title")) snprintf(n.title, sizeof n.title, "%s", v);
        else if (!strcmp(line, "text")) snprintf(n.text, sizeof n.text, "%s", v);
        else if (!strcmp(line, "footer")) snprintf(n.footer, sizeof n.footer, "%s", v);
        else if (!strcmp(line, "from")) n.from = clampf(strtof(v, 0), 0, 100);
        else if (!strcmp(line, "to")) n.to = clampf(strtof(v, 0), 0, 100);
    }
    fclose(f);
    if (n.to < n.from) n.to = n.from;
    int was_final = !strcmp(st.mode, "done") || !strcmp(st.mode, "error");
    int final = !strcmp(n.mode, "done") || !strcmp(n.mode, "error");
    if (!final && was_final) t_done = -1;   /* a new step after a result: back to the progress view */
    if (strcmp(n.text, shown_text) && !final) {
        snprintf(old_text, sizeof old_text, "%s", shown_text);
        snprintf(shown_text, sizeof shown_text, "%s", n.text);
        t_text = now;
    }
    if (!strcmp(n.mode, "error") && t_done < 0) t_done = now;
    st = n;
    t_status = now;
}

static void step(float now, float dt) {
    float target;
    if (!strcmp(st.mode, "done")) target = 100;
    else if (!strcmp(st.mode, "error")) target = disp;
    else {
        float tau = 15;   /* seconds: a step reaches 98 % of its span after a minute */
        target = st.from + (st.to - st.from) * (1 - expf(-(now - t_status) / tau));
    }
    if (target < disp && strcmp(st.mode, "progress")) target = disp;
    disp += (target - disp) * clampf(dt * 5, 0, 1);
    if (fabsf(target - disp) < .05f) disp = target;
    if (!strcmp(st.mode, "done") && disp >= 99.5f && t_done < 0) t_done = now + .45f;
}

/* ------------------------------------------------------------------------------------------------ views */
static int L(float v) { return (int)lroundf(v * S); }

static void spinner(float cx, float cy, float now) {
    float R = 7 * S - .75f * S, hw = .75f * S;
    float ang = fmodf(now / 1.4f, 1) * 2 * (float)M_PI;
    int r = (int)(R + hw + 2);
    for (int y = (int)cy - r; y <= (int)cy + r; y++)
        for (int x = (int)cx - r; x <= (int)cx + r; x++) {
            float dx = x + .5f - cx, dy = y + .5f - cy, d = sqrtf(dx * dx + dy * dy);
            float cov = clampf(hw + .5f - fabsf(d - R), 0, 1);
            if (cov <= 0) continue;
            float a = atan2f(dx, -dy) - ang;   /* 0 = straight up, then turned */
            a = fmodf(a + 3 * (float)M_PI, 2 * (float)M_PI) - (float)M_PI;
            float strong = clampf((.785f - fabsf(a)) / .2f + .5f, 0, 1);
            put(x, y, C_ACC, cov * (.25f + .75f * strong));
        }
}

static void bar(float x0, float y0, float w, float h, float pct, float now) {
    float r = h / 2, cy = y0 + h / 2;
    float fw = w * pct / 100;
    float sig = 8 * S;
    if (fw > .5f) {   /* glow around the fill */
        int pad = (int)(sig * 3);
        for (int y = (int)(y0 - pad); y <= (int)(y0 + h + pad); y++)
            for (int x = (int)(x0 - pad); x <= (int)(x0 + fw + pad); x++) {
                float d = capsule_d(x + .5f, y + .5f, x0, x0 + fw, cy, r);
                if (d > 0) put(x, y, C_ACC, .45f * expf(-d * d / (2 * sig * sig)));
            }
    }
    float bw = .45f * fw, p = fmodf(now, 2.2f) / 2.2f;
    p = p < .5f ? 2 * p * p : 1 - 2 * (1 - p) * (1 - p);   /* ease-in-out */
    float bx = x0 + bw * (-1 + 3.5f * p);
    for (int y = (int)y0 - 1; y <= (int)(y0 + h) + 1; y++)
        for (int x = (int)x0 - 1; x <= (int)(x0 + w) + 1; x++) {
            float px = x + .5f, py = y + .5f;
            float ct = clampf(.5f - capsule_d(px, py, x0, x0 + w, cy, r), 0, 1);
            if (ct <= 0) continue;
            put(x, y, C_WHITE, ct * .08f);
            if (fw <= 0) continue;
            float cf = clampf(.5f - capsule_d(px, py, x0, x0 + fw, cy, r), 0, 1);
            if (cf <= 0) continue;
            float t = clampf((px - x0) / fw, 0, 1);
            rgb c = t < .55f ? mix(C_PALE, C_ACC, t / .55f) : mix(C_ACC, C_AMBER, (t - .55f) / .45f);
            put(x, y, c, cf);
            if (bw > 1) {
                float u = (px - bx) / bw;
                if (u > 0 && u < 1) put(x, y, (rgb){244, 250, 255}, cf * .55f * (1 - fabsf(2 * u - 1)));
            }
        }
}

static void view_progress(float now, float alpha) {
    GA = alpha;
    int cx = W / 2, colw = L(440);
    if (colw > W - L(48)) colw = W - L(48);
    int x0 = cx - colw / 2, y = H / 2 - L(379) / 2;
    float pulse = (1 - cosf(now / 4.5f * 2 * (float)M_PI)) / 2;
    glow(cx, y + L(48), 36 * S, mix(C_ACC, C_AMBER, pulse), .16f + .10f * pulse);
    draw_img(&SC->logo, cx - SC->logo.w / 2, y, 1);
    y += L(96 + 34);
    const char *title = "Project Dessert";
    draw_text(F_TITLE, title, cx - text_w(F_TITLE, title, -.5f * S) / 2, y + SC->font[F_TITLE].ascent - L(4), C_INK, 1, -.5f * S);
    y += L(36 + 8);
    char sub[160];
    fit(sub, sizeof sub, F_BODY, st.title[0] ? st.title : "Installing update", colw - L(30));
    float sw = L(14) + L(8) + text_w(F_BODY, sub, 0), sx = cx - sw / 2;
    spinner(sx + L(7), y + L(10.5f), now);
    draw_text(F_BODY, sub, sx + L(22), y + L(15), C_MUT, 1, 0);
    y += L(21 + 44);
    bar(x0, y, colw, L(6), disp, now);
    y += L(6 + 14);
    char pct[8], line[400];
    snprintf(pct, sizeof pct, "%d%%", (int)disp);
    float pw = text_w(F_STATUS, pct, 0);
    draw_text(F_STATUS, pct, x0 + colw - pw, y + L(14), C_AMBER, 1, 0);
    float tt = now - t_text;   /* status line: the old one fades out, the new one in */
    const char *msg = tt < .15f ? old_text : shown_text;
    float ma = tt < .15f ? 1 - tt / .15f : clampf((tt - .15f) / .15f, 0, 1);
    fit(line, sizeof line, F_STATUS, msg, colw - pw - L(16));
    draw_text(F_STATUS, line, x0, y + L(14), C_MUT, ma, 0);
    y += L(20 + 56);
    if (st.footer[0]) {
        char up[120];
        size_t i = 0;
        for (; st.footer[i] && i < sizeof up - 1; i++) up[i] = (st.footer[i] >= 'a' && st.footer[i] <= 'z') ? st.footer[i] - 32 : st.footer[i];
        up[i] = 0;
        fit(up, sizeof up, F_SMALL, up, colw);
        float tr = 2.4f * S;
        draw_text(F_SMALL, up, cx - text_w(F_SMALL, up, tr) / 2, y + L(12), C_WHITE, .25f, tr);
    }
    y += L(16 + 10);
    const char *warn = "Keep the laptop plugged in. It continues by itself.";
    draw_text(F_STATUS, warn, cx - text_w(F_STATUS, warn, 0) / 2, y + L(13), C_WHITE, .4f, 0);
}

/* up to 3 centred lines of `t`, wrapped at spaces */
static int wrap(char lines[3][200], int f, const char *t, float maxw) {
    int n = 0;
    const char *p = t;
    while (*p && n < 3) {
        while (*p == ' ') p++;
        if (!*p) break;
        char cur[200] = "";
        const char *best = NULL;
        const char *q = p;
        while (*q) {
            const char *e = strchr(q, ' ');
            if (!e) e = q + strlen(q);
            char tmp[200];
            snprintf(tmp, sizeof tmp, "%.*s", (int)(e - p), p);
            if (text_w(f, tmp, 0) > maxw && best) break;
            snprintf(cur, sizeof cur, "%s", tmp);
            best = e;
            q = *e ? e + 1 : e;
            if (!*e) break;
        }
        if (n == 2 && best && *best) {   /* last line: whatever is left, cut */
            fit(lines[n++], 200, f, p, maxw);
            break;
        }
        fit(lines[n++], 200, f, cur, maxw);
        p = best ? best : p + strlen(p);
    }
    return n;
}

/* the start screen: the icon, breathing, and a line that comes and goes; it does not know how long the start takes */
static void view_start(float now) {
    GA = 1;
    int cx = W / 2, cy = H / 2, w = L(300), h = L(7);
    float pulse = (1 - cosf(now / 4.5f * 2 * (float)M_PI)) / 2;
    glow(cx, cy - L(30), 81 * S, mix(C_ACC, C_AMBER, pulse), .16f + .10f * pulse);
    draw_img(&SC->big, cx - SC->big.w / 2, cy - L(30) - SC->big.h / 2, 1);
    float x0 = cx - w / 2.f, y0 = cy + L(118), r = h / 2.f, lcy = y0 + r;
    float p = fmodf(now, 1.8f) / 1.8f;
    p = p < .5f ? 2 * p * p : 1 - 2 * (1 - p) * (1 - p);
    float sw = .42f * w, sx = x0 - sw + (w + sw) * p;
    for (int y = (int)y0 - 1; y <= (int)(y0 + h) + 1; y++)
        for (int x = (int)x0 - 1; x <= (int)(x0 + w) + 1; x++) {
            float ct = clampf(.5f - capsule_d(x + .5f, y + .5f, x0, x0 + w, lcy, r), 0, 1);
            if (ct <= 0) continue;
            put(x, y, C_WHITE, ct * .08f);
            float cs = clampf(.5f - capsule_d(x + .5f, y + .5f, sx, sx + sw, lcy, r), 0, 1);
            if (cs > 0) put(x, y, mix(C_ACC, C_AMBER, clampf((x + .5f - sx) / sw, 0, 1)), ct * cs);
        }
}

static void view_result(float alpha) {
    GA = alpha;
    int err = !strcmp(st.mode, "error");
    int cx = W / 2, colw = L(440);
    if (colw > W - L(48)) colw = W - L(48);
    char lines[3][200];
    int n = wrap(lines, F_BODY, st.text, colw);
    int y = H / 2 - L(177 + 21 * (n > 1 ? n - 1 : 0)) / 2;
    const img_t *ic = err ? &SC->bad : &SC->ok;
    glow(cx, y + L(40), 20 * S, err ? C_CHERRY : C_ACC, .22f);
    draw_img(ic, cx - ic->w / 2, y, 1);
    y += L(80 + 30);
    char t[160];
    fit(t, sizeof t, F_TITLE, st.title[0] ? st.title : (err ? "Update not installed" : "Update installed"), colw);
    draw_text(F_TITLE, t, cx - text_w(F_TITLE, t, -.5f * S) / 2, y + SC->font[F_TITLE].ascent - L(4), C_INK, 1, -.5f * S);
    y += L(36 + 10);
    for (int i = 0; i < n; i++, y += L(21)) draw_text(F_BODY, lines[i], cx - text_w(F_BODY, lines[i], 0) / 2, y + L(15), C_MUT, 1, 0);
}

/* draw the frame into cv; returns the rows it touched */
static void frame(float now, int *ry0, int *ry1) {
    int start = !strcmp(st.mode, "start"), half = start ? L(280) : L(260), y0 = H / 2 - half, y1 = H / 2 + half;
    if (y0 < 0) y0 = 0;
    if (y1 > H) y1 = H;
    memcpy(cv + (size_t)y0 * W, bg + (size_t)y0 * W, (size_t)(y1 - y0) * W * 4);
    float v = t_done < 0 || now < t_done ? 0 : clampf((now - t_done) / .7f, 0, 1);
    if (start) view_start(now);
    if (!start && v < 1) view_progress(now, 1 - v);
    if (!start && v > 0) view_result(v);
    GA = 1;
    *ry0 = y0;
    *ry1 = y1;
}

/* ------------------------------------------------------------------------------------------------ main */
static void pick_scale(void) {
    float want = (float)H / 1080 < (float)W / 1920 ? (float)H / 1080 : (float)W / 1920;
    SC = &scales[0];
    for (int i = 0; i < NSCALES; i++)
        if (scales[i].scale <= want * 1.1f) SC = &scales[i];
    S = SC->scale;
}

static int canvas(int w, int h) {
    W = w;
    H = h;
    free(bg);
    free(cv);
    bg = malloc((size_t)W * H * 4);
    cv = malloc((size_t)W * H * 4);
    if (!bg || !cv) return -1;
    pick_scale();
    make_bg();
    memcpy(cv, bg, (size_t)W * H * 4);
    return 0;
}

static float mono(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec + ts.tv_nsec / 1e9f;
}

static volatile sig_atomic_t stop;
static void on_sig(int s) { (void)s; stop = 1; }

static int cmd_render(const char *status, const char *out, int w, int h, float secs) {
    if (canvas(w, h)) return 1;
    parse_status(status, 0);
    int a, b;
    for (float t = 0; t < secs; t += 1 / 30.f) step(t, 1 / 30.f);
    frame(secs, &a, &b);
    FILE *f = fopen(out, "wb");
    if (!f) return 1;
    fprintf(f, "P6\n%d %d\n255\n", W, H);
    for (int i = 0; i < W * H; i++) {
        unsigned char px[3] = {cv[i] >> 16 & 255, cv[i] >> 8 & 255, cv[i] & 255};
        fwrite(px, 1, 3, f);
    }
    return fclose(f) ? 1 : 0;
}

/* ------------------------------------------------------------------------------------------------ the screen */
static struct { int fd, swap; uint8_t *mem; size_t len; struct fb_var_screeninfo vi; struct fb_fix_screeninfo fi; } fb = {.fd = -1};

static const char *fb_open(int dir, const char *path) {   /* NULL, or what is wrong */
    static char why[120];
    if ((fb.fd = openat(dir, path, O_RDWR | O_CLOEXEC)) < 0) { snprintf(why, sizeof why, "%s: %s", path, strerror(errno)); return why; }
    const char *bad = NULL;
    if (ioctl(fb.fd, FBIOGET_VSCREENINFO, &fb.vi) || ioctl(fb.fd, FBIOGET_FSCREENINFO, &fb.fi)) bad = "not a framebuffer";
    else if (fb.vi.bits_per_pixel != 32) { snprintf(why, sizeof why, "%u bits per pixel, only 32 is drawn", fb.vi.bits_per_pixel); bad = why; }
    else {
        fb.len = fb.fi.smem_len;
        fb.mem = mmap(NULL, fb.len, PROT_READ | PROT_WRITE, MAP_SHARED, fb.fd, 0);
        if (fb.mem == MAP_FAILED) { fb.mem = NULL; snprintf(why, sizeof why, "mmap: %s", strerror(errno)); bad = why; }
        else if (canvas((int)fb.vi.xres, (int)fb.vi.yres)) { munmap(fb.mem, fb.len); fb.mem = NULL; bad = "no memory"; }
    }
    if (bad) { close(fb.fd); fb.fd = -1; return bad; }
    fb.swap = fb.vi.red.offset == 0;   /* XBGR */
    fprintf(stderr, "dessert-splash: %dx%d, scale %.1f\n", W, H, S);
    return NULL;
}

static void fb_close(void) {
    if (fb.mem) munmap(fb.mem, fb.len);
    if (fb.fd >= 0) close(fb.fd);
    fb.mem = NULL;
    fb.fd = -1;
}

static uint8_t *fb_row(int y) { return fb.mem + (size_t)(y + fb.vi.yoffset) * fb.fi.line_length + fb.vi.xoffset * 4; }

static void blit(int a, int b, float light) {   /* rows a..b, light 0..1 */
    unsigned k = (unsigned)(light * 256);
    for (int y = a; y < b; y++) {
        uint32_t *dst = (uint32_t *)fb_row(y), *src = cv + (size_t)y * W;
        if (!fb.swap && k >= 256) { memcpy(dst, src, (size_t)W * 4); continue; }
        for (int x = 0; x < W; x++) {
            uint32_t p = src[x], R = (p >> 16 & 255) * k >> 8, G = (p >> 8 & 255) * k >> 8, B = (p & 255) * k >> 8;
            dst[x] = fb.swap ? B << 16 | G << 8 | R : R << 16 | G << 8 | B;
        }
    }
}

static void fb_black(void) { for (int y = 0; y < H; y++) memset(fb_row(y), 0, (size_t)W * 4); }

static void signals(void) {
    signal(SIGTERM, on_sig);
    signal(SIGINT, on_sig);
    signal(SIGHUP, on_sig);
}

static void nap(int ms) { struct timespec ts = {0, ms * 1000000L}; nanosleep(&ts, NULL); }
static const char *env(const char *name, const char *other) { const char *v = getenv(name); return v ? v : other; }

static int cmd_run(const char *status) {
    const char *bad = fb_open(AT_FDCWD, env("SPLASH_FB", "/dev/fb0"));
    if (bad) { fprintf(stderr, "dessert-splash: %s\n", bad); return 1; }
    int tty = open(env("SPLASH_TTY", "/dev/tty1"), O_RDWR);
    if (tty >= 0) ioctl(tty, KDSETMODE, KD_GRAPHICS);
    signals();
    struct stat last = {0};
    float t0 = mono(), prev = 0;
    int full = 1;
    while (!stop) {
        float now = mono() - t0;
        struct stat sb;
        if (!stat(status, &sb) && (sb.st_mtim.tv_sec != last.st_mtim.tv_sec || sb.st_mtim.tv_nsec != last.st_mtim.tv_nsec ||
                                   sb.st_ino != last.st_ino || sb.st_size != last.st_size)) {
            last = sb;
            parse_status(status, now);
        }
        step(now, now - prev);
        prev = now;
        int a, b;
        frame(now, &a, &b);
        if (full) { a = 0; b = H; full = 0; }
        blit(a, b, 1);
        nap(33);
    }
    fb_black();
    if (tty >= 0) ioctl(tty, KDSETMODE, KD_TEXT);
    return 0;
}

static int console_text(int vcs) {   /* is there anything on the text console? */
    char c[4096];
    off_t at = 0;
    ssize_t n;
    while (vcs >= 0 && (n = pread(vcs, c, sizeof c, at)) > 0) {
        for (ssize_t i = 0; i < n; i++) if (c[i] != ' ' && c[i]) return 1;
        at += n;
    }
    return 0;
}

static int cmd_start(void) {
    const float LONGEST = 120, STAY = 5, FADE = .5f;
    int dev = open("/dev", O_RDONLY | O_DIRECTORY | O_CLOEXEC);   /* stays this folder when stage0 moves it under Android */
    const char *path = env("SPLASH_FB", "fb0"), *why = "two minutes are over";
    const char *bad;
    signals();
    for (float s0 = mono(), most = strtof(env("SPLASH_WAIT", "30"), 0); (bad = fb_open(dev, path)); nap(100))   /* none before a driver? */
        if (stop || mono() - s0 >= most) { fprintf(stderr, "dessert-splash: start: %s\n", bad); return 1; }
    int tty = openat(dev, env("SPLASH_TTY", "tty1"), O_RDWR | O_CLOEXEC), vcs = openat(dev, env("SPLASH_VCS", "vcs1"), O_RDONLY | O_CLOEXEC);
    if (console_text(vcs)) { fprintf(stderr, "dessert-splash: start: the console has text, not shown\n"); return 0; }
    if (tty >= 0) ioctl(tty, KDSETMODE, KD_GRAPHICS);
    snprintf(st.mode, sizeof st.mode, "start");
    float t0 = mono(), looked = -1, all = -9, taken = -1, now;
    while ((now = mono() - t0) < LONGEST) {
        if (stop) { why = "asked to"; break; }
        if (now - looked > .25f) {
            looked = now;
            if (console_text(vcs)) { why = "text on the console"; break; }
            if (fb.fd >= 0 && ioctl(fb.fd, FBIOPAN_DISPLAY, &fb.vi)) {
                if (errno == ENODEV) { fb_close(); fprintf(stderr, "dessert-splash: start: the framebuffer went away at %.1f s\n", now); }
                else if (errno == EBUSY && taken < 0) { taken = now; fprintf(stderr, "dessert-splash: start: Android has the display at %.1f s\n", now); }
            } else if (fb.fd >= 0) taken = -1;
        }
        if (taken >= 0 && now - taken > STAY) { why = "Android draws"; break; }
        if (fb.fd < 0) {   /* between simpledrm and the real driver */
            if (fb_open(dev, path)) { fb.fd = -1; nap(50); continue; }
            all = -9;
        }
        int a, b;
        frame(now, &a, &b);
        if (now < FADE || now - all > 2) { if (now >= FADE) all = now; a = 0; b = H; }   /* all of it now and then: the new driver may clear it */
        blit(a, b, clampf(now / FADE, 0, 1));
        nap(40);
    }
    if (fb.fd >= 0 && taken < 0) fb_black();
    if (tty >= 0) ioctl(tty, KDSETMODE, KD_TEXT);
    fprintf(stderr, "dessert-splash: start: ended after %.1f s: %s\n", now, why);
    return 0;
}

#include "panel.c"

int main(int argc, char **argv) {
    if (argc == 2 && !strcmp(argv[1], "version")) { puts(DESSERT_SRC_SHA); return 0; }
    if (argc == 3 && !strcmp(argv[1], "run")) return cmd_run(argv[2]);
    if (argc == 2 && !strcmp(argv[1], "start")) return cmd_start();
    if (argc == 3 && !strcmp(argv[1], "panel")) return cmd_panel(argv[2]);
    if (argc == 2 && !strcmp(argv[1], "text")) return cmd_text();
    if ((argc == 7 || argc == 8) && !strcmp(argv[1], "panel-render")) return cmd_panel_render(argv + 2, argc - 2);
    if (argc == 7 && !strcmp(argv[1], "render")) return cmd_render(argv[2], argv[3], atoi(argv[4]), atoi(argv[5]), strtof(argv[6], 0));
    fprintf(stderr, "usage: dessert-splash version | run STATUS | start | panel DIR | text | render STATUS OUT.ppm WIDTH HEIGHT SECS | "
                    "panel-render SCREEN OUT.ppm WIDTH HEIGHT SECS [TYPED]\n");
    return 2;
}
