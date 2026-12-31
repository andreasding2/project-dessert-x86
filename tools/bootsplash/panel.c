/* The installer's screens (part of dessert_splash.c, which includes this file): the start menu of a USB stick (usb/stage0_init.sh) and
 * every question, progress view and result of usb/install.sh. The shell side is usb/installer/ui.sh.
 *
 *   dessert-splash panel DIR                                      draws DIR/screen until SIGTERM; makes DIR/ready after the first picture
 *   dessert-splash panel-render SCREEN OUT.ppm W H SECS [TYPED]   one frame as a PPM; TYPED: keys pressed first (tests and previews)
 *   dessert-splash text                                           the console back to text and normal keys, after a panel that was killed
 *
 * DIR/screen: key=value lines, rewritten whole (written elsewhere and renamed), read again when it changes. A screen with id=N is a
 * question: the answer goes to DIR/answer.N, once.
 *   screen=menu|input|steps   title=  accent= (rest of the title, coloured)  tone=danger (that colour is cherry)  sub=  text= (a paragraph,
 *   repeatable)  settle=SECONDS (keys pressed that early are no answer; default 0.3)
 *   menu:  item=VALUE|ICON|FLAGS|TITLE|DESCRIPTION (repeatable; flag d: dangerous)  default=VALUE  timeout=SECONDS (then the default is the
 *          answer; any key stops the clock)  esc=VALUE (what Esc answers; without it Esc does nothing)
 *          Without a default the first line is the chosen one, and there is no clock.
 *          A number only moves to that line: whoever types "2, Enter", as in the text menu, must not answer the next question with the Enter.
 *   input: card=LABEL|VALUE|FLAGS (repeatable; flag m: large, one width)  prompt=  error=  enter= (what Enter does, for the footer).
 *          Esc and an empty line both answer with an empty line.
 *   steps: step=done|now|next|LABEL (repeatable)  pct=N (without it the bar only moves)  left=  detail=  footer=
 * What it cannot use is ignored. Text is ASCII. */
#include <termios.h>

enum { P_TITLE, P_SUB, P_ITEM, P_DESC, P_BODY, P_NOW, P_KEY, P_MONO, P_NFONTS };
static const struct { int atlas; float px; } P_FONT[P_NFONTS] = {{1, 66}, {0, 28}, {1, 28}, {0, 20.5f}, {0, 24}, {0, 34}, {1, 19}, {2, 40}};
typedef struct { int left, top, w, h; float adv; unsigned char *cov; } pglyph;
static struct { float ascent; pglyph g[NGLYPHS]; } pf[P_NFONTS];
static const rgb P_ONSEL = {12, 35, 64}, P_ONSEL2 = {42, 69, 102}, P_CARD = {24, 34, 49}, P_DIM = {111, 125, 144};

static float PS, PX, PY;         /* pixels to a unit of 1080p, and where that 1920x1080 area starts */
static float X(float v) { return PX + v * PS; }
static float Y(float v) { return PY + v * PS; }

/* ------------------------------------------------------------------------------------------------ pictures of any size */
/* the mean of the source over [x0,x1) x [y0,y1); n channels of 8 bits */
static void area(const unsigned char *src, int w, int h, int n, float x0, float x1, float y0, float y1, float *out) {
    float sum = 0;
    for (int c = 0; c < n; c++) out[c] = 0;
    for (int y = (int)floorf(y0); y < y1; y++) {
        float wy = fminf(y1, y + 1) - fmaxf(y0, y);
        for (int x = (int)floorf(x0); x < x1; x++) {
            float k = wy * (fminf(x1, x + 1) - fmaxf(x0, x));
            sum += k;
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            for (int c = 0; c < n; c++) out[c] += k * src[(y * w + x) * n + c];
        }
    }
    for (int c = 0; c < n; c++) out[c] = sum > 0 ? out[c] / sum : 0;
}

static void panel_fonts(void) {
    for (int f = 0; f < P_NFONTS; f++) {
        const atlas_t *a = &atlas[P_FONT[f].atlas];
        float k = a->px / (P_FONT[f].px * PS);
        pf[f].ascent = a->ascent / k;
        for (int i = 0; i < NGLYPHS; i++) {
            const glyph_t *s = &a->g[i];
            pglyph *d = &pf[f].g[i];
            free(d->cov);
            d->cov = NULL;
            d->adv = s->adv64 / 64.f / k;
            d->w = d->h = 0;
            if (!s->w || !s->h) continue;
            d->left = (int)floorf(s->left / k);
            d->top = (int)floorf(s->top / k);
            d->w = (int)ceilf((s->left + s->w) / k) - d->left;
            d->h = (int)ceilf((s->top + s->h) / k) - d->top;
            if (!(d->cov = malloc((size_t)d->w * d->h))) { d->w = d->h = 0; continue; }
            for (int y = 0; y < d->h; y++)
                for (int x = 0; x < d->w; x++) {
                    float v, sx = (d->left + x) * k - s->left, sy = (d->top + y) * k - s->top;
                    area(glyph_pool + s->off, s->w, s->h, 1, sx, sx + k, sy, sy + k, &v);
                    d->cov[y * d->w + x] = (unsigned char)(v + .5f);
                }
        }
    }
}

static int gl(char c) { return c < 32 || c > 126 ? '?' - 32 : c - 32; }
static float p_w(int f, const char *t) { float w = 0; for (; *t; t++) w += pf[f].g[gl(*t)].adv; return w; }
static float p_text(int f, const char *t, float x, float base, rgb c, float alpha) {
    for (; *t; t++) {
        const pglyph *g = &pf[f].g[gl(*t)];
        int x0 = (int)lroundf(x) + g->left, y0 = (int)lroundf(base) + g->top;
        for (int y = 0; y < g->h; y++)
            for (int i = 0; i < g->w; i++)
                if (g->cov[y * g->w + i]) put(x0 + i, y0 + y, c, alpha * g->cov[y * g->w + i] / 255.f);
        x += g->adv;
    }
    return x;
}
static void p_fit(char *out, size_t n, int f, const char *t, float maxw) {
    snprintf(out, n, "%s", t);
    size_t l = strlen(out);
    if (p_w(f, out) <= maxw || l < 4) return;
    if (l > n - 4) l = n - 4;
    while (l > 0) { memcpy(out + --l, "...", 4); if (p_w(f, out) <= maxw) return; }
}
static void p_line(int f, const char *t, float x, float base, rgb c, float alpha, float maxw) {
    char s[400];
    p_fit(s, sizeof s, f, t, maxw);
    p_text(f, s, x, base, c, alpha);
}
/* a paragraph, broken at spaces (a word that is too long, anywhere); returns the y below it. draw=0 only measures. */
static float p_para(int f, const char *t, float x, float y, float maxw, float lineh, rgb c, int draw) {
    while (*t == ' ') t++;
    while (*t) {
        char s[400] = "";
        size_t n = 0, brk = 0;
        for (size_t i = 0; t[i] && i < sizeof s - 1; i++) {
            s[i] = t[i];
            s[i + 1] = 0;
            if (p_w(f, s) > maxw) break;
            n = i + 1;
            if (!t[i + 1] || t[i + 1] == ' ') brk = n;
        }
        if (!n) n = 1;
        if (brk) n = brk;
        s[n] = 0;
        if (draw) p_text(f, s, x, y + lineh * .72f, c, 1);
        y += lineh;
        t += n;
        while (*t == ' ') t++;
    }
    return y;
}

static void p_icon(int icon, float cx, float cy, float size, rgb c) {   /* size: of its 24 units */
    if (icon < 0 || icon >= NICONS) return;
    int n = (int)ceilf(size), x0 = (int)lroundf(cx - size / 2), y0 = (int)lroundf(cy - size / 2);
    float k = ICON_PX / size;
    for (int y = 0; y < n; y++)
        for (int x = 0; x < n; x++) {
            float v;
            area(icon_pool + (size_t)icon * ICON_PX * ICON_PX, ICON_PX, ICON_PX, 1, x * k, (x + 1) * k, y * k, (y + 1) * k, &v);
            if (v > .5f) put(x0 + x, y0 + y, c, v / 255);
        }
}

/* a rectangle with round corners; line > 0 draws only a frame of that width */
static void p_box(float x0, float y0, float w, float h, float r, rgb c, float alpha, float line) {
    if (r > h / 2) r = h / 2;
    for (int y = (int)y0 - 1; y <= (int)(y0 + h) + 1; y++)
        for (int x = (int)x0 - 1; x <= (int)(x0 + w) + 1; x++) {
            float dx = fabsf(x + .5f - x0 - w / 2) - w / 2 + r, dy = fabsf(y + .5f - y0 - h / 2) - h / 2 + r;
            float d = (dx > 0 && dy > 0 ? sqrtf(dx * dx + dy * dy) : fmaxf(dx, dy)) - r;
            float a = clampf(.5f - d, 0, 1);
            if (line > 0) a *= clampf(d + line + .5f, 0, 1);
            if (a > 0) put(x, y, c, a * alpha);
        }
}

/* what does not change: colours, the desserts, the cupcake with its light */
static void panel_bg(void) {
    static const float bayer[4][4] = {{0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}};
    const rgb in = {29, 51, 80}, mid = C_BG, out = {11, 15, 22};
    float cx = X(1475), cy = Y(485), far = 0, k = TILE_SCALE / PS;
    for (int i = 0; i < 4; i++) { float dx = (i & 1 ? W : 0) - cx, dy = (i & 2 ? H : 0) - cy, d = sqrtf(dx * dx + dy * dy); if (d > far) far = d; }
    for (int y = 0; y < H; y++)
        for (int x = 0; x < W; x++) {
            float dx = x + .5f - cx, dy = y + .5f - cy, t = sqrtf(dx * dx + dy * dy) / far;
            rgb c = t < .45f ? mix(in, mid, t / .45f) : mix(mid, out, (t - .45f) / .55f);
            float a = .24f * clampf((.62f - t) / .32f, 0, 1) * clampf((x - X(760)) / (380 * PS), 0, 1);   /* none behind the words */
            if (a > 0) {
                unsigned p = tile_colour[tile[(int)(y * k) % TILE_H * TILE_W + (int)(x * k) % TILE_W]];
                c = mix(c, (rgb){p >> 16 & 255, p >> 8 & 255, p & 255}, a * (p >> 24) / 255.f);
            }
            float d = bayer[y & 3][x & 3] / 16.f;
            bg[(size_t)y * W + x] = (uint32_t)(c.r + d) << 16 | (uint32_t)(c.g + d) << 8 | (uint32_t)(c.b + d);
        }
    uint32_t *keep = cv;
    cv = bg;
    GA = 1;
    glow(cx, cy, 150 * PS, C_ACC, .24f);
    float size = 430 * PS, q = ART_PX / size;
    int n = (int)ceilf(size), x0 = (int)(cx - size / 2), y0 = (int)(cy - size / 2);
    for (int y = 0; y < n; y++)
        for (int x = 0; x < n; x++) {
            float v[4];   /* B G R A, premultiplied */
            area((const unsigned char *)art_pool, ART_PX, ART_PX, 4, x * q, (x + 1) * q, y * q, (y + 1) * q, v);
            if (v[3] > 1) put(x0 + x, y0 + y, (rgb){v[2] * 255 / v[3], v[1] * 255 / v[3], v[0] * 255 / v[3]}, v[3] / 255);
        }
    for (int x = (int)X(170); x < (int)X(1750); x++) put(x, (int)Y(944), C_WHITE, .11f);
    cv = keep;
}

static int panel_canvas(void) {
    PS = clampf((float)H / 1080 < (float)W / 1920 ? (float)H / 1080 : (float)W / 1920, .3f, 2.2f);
    PX = (W - 1920 * PS) / 2;
    PY = (H - 1080 * PS) / 2;
    panel_fonts();
    panel_bg();
    memcpy(cv, bg, (size_t)W * H * 4);
    return 0;
}

/* ------------------------------------------------------------------------------------------------ what to show */
enum { MAXI = 16, MAXT = 8, SHOWN = 5 };
typedef struct { char value[40]; int icon, danger; char title[160], desc[240]; } pitem;
static struct {
    char screen[12], title[80], accent[80], sub[240], def[40], esc[40], prompt[160], error[240], enter[60], left[80], detail[300], footer[160];
    char text[MAXT][900], card[MAXT][3][200], step[MAXI][2][160];
    pitem item[MAXI];
    int id, danger, has_def, has_esc, ntext, ncard, nstep, nitem;
    float timeout, settle, pct;
} pp;
static int sel, first, typed_n, clock_on;
static float sel_y, first_y, p_since, p_pct;
static char typed[200];

static int icon_no(const char *n) { for (int i = 0; i < NICONS; i++) if (!strcmp(icon_name[i], n)) return i; return -1; }
static void cut(char *line, char **part, int n) {   /* at '|'; the last part keeps the rest */
    for (int i = 0; i < n; i++) {
        part[i] = line;
        char *e = i < n - 1 ? strchr(line, '|') : NULL;
        if (e) { *e = 0; line = e + 1; } else line += strlen(line);
    }
}

static int panel_read(const char *path, float now) {
    FILE *f = fopen(path, "r");
    if (!f) return -1;
    int before = pp.id;
    char kind[12];
    snprintf(kind, sizeof kind, "%s", pp.screen);
    memset(&pp, 0, sizeof pp);
    pp.settle = .3f;
    pp.pct = -1;
    char line[1200], *p[5];
    while (fgets(line, sizeof line, f)) {
        line[strcspn(line, "\r\n")] = 0;
        char *v = strchr(line, '=');
        if (!v) continue;
        *v++ = 0;
#define STR(name) else if (!strcmp(line, #name)) snprintf(pp.name, sizeof pp.name, "%s", v)
        if (!strcmp(line, "id")) pp.id = atoi(v);
        else if (!strcmp(line, "tone")) pp.danger = !strcmp(v, "danger");
        else if (!strcmp(line, "timeout")) pp.timeout = clampf(strtof(v, 0), 0, 3600);
        else if (!strcmp(line, "settle")) pp.settle = clampf(strtof(v, 0), 0, 10);
        else if (!strcmp(line, "pct")) pp.pct = clampf(strtof(v, 0), 0, 100);
        else if (!strcmp(line, "default")) pp.has_def = 1, snprintf(pp.def, sizeof pp.def, "%s", v);
        else if (!strcmp(line, "text") && pp.ntext < MAXT) snprintf(pp.text[pp.ntext++], sizeof pp.text[0], "%s", v);
        else if (!strcmp(line, "card") && pp.ncard < MAXT) {
            cut(v, p, 3);
            for (int i = 0; i < 3; i++) snprintf(pp.card[pp.ncard][i], sizeof pp.card[0][0], "%s", p[i]);
            pp.ncard++;
        } else if (!strcmp(line, "step") && pp.nstep < MAXI) {
            cut(v, p, 2);
            for (int i = 0; i < 2; i++) snprintf(pp.step[pp.nstep][i], sizeof pp.step[0][0], "%s", p[i]);
            pp.nstep++;
        } else if (!strcmp(line, "item") && pp.nitem < MAXI) {
            cut(v, p, 5);
            pitem *it = &pp.item[pp.nitem++];
            snprintf(it->value, sizeof it->value, "%s", p[0]);
            it->icon = icon_no(p[1]);
            it->danger = !!strchr(p[2], 'd');
            snprintf(it->title, sizeof it->title, "%s", p[3]);
            snprintf(it->desc, sizeof it->desc, "%s", p[4]);
        } else if (!strcmp(line, "esc")) { pp.has_esc = 1; snprintf(pp.esc, sizeof pp.esc, "%s", v); }
        STR(screen); STR(title); STR(accent); STR(sub); STR(prompt); STR(error); STR(enter); STR(left); STR(detail); STR(footer);
#undef STR
    }
    fclose(f);
    if (pp.id != before || strcmp(kind, pp.screen)) {   /* another screen, not only news on the same one */
        p_since = now;
        p_pct = pp.pct > 0 ? pp.pct : 0;
        sel = first = typed_n = 0;
        typed[0] = 0;
        for (int i = 0; i < pp.nitem; i++) if (pp.has_def && !strcmp(pp.item[i].value, pp.def)) sel = i;
        clock_on = pp.has_def && pp.timeout > 0;
        if (sel >= SHOWN) first = sel - SHOWN + 1;
        sel_y = sel;
        first_y = first;
    }
    if (pp.pct >= 0 && pp.pct < p_pct) p_pct = pp.pct;
    return 0;
}

/* ------------------------------------------------------------------------------------------------ the picture */
static float key_hint(const char *key, float x, float base) {
    float w = strcmp(key, "up") && strcmp(key, "down") ? p_w(P_KEY, key) : 18 * PS, bw = w + 26 * PS, h = 40 * PS, y = base - 27 * PS;
    p_box(x, y, bw, h, 9 * PS, (rgb){28, 38, 52}, 1, 0);
    p_box(x, y, bw, h, 9 * PS, (rgb){58, 74, 96}, 1, fmaxf(1, 1.2f * PS));
    if (!strcmp(key, "up") || !strcmp(key, "down")) p_icon(icon_no(key), x + bw / 2, y + h / 2, 24 * PS, C_INK);
    else p_text(P_KEY, key, x + 13 * PS, base, C_INK, 1);
    return x + bw + 10 * PS;
}
static float hint(const char *text, float x, float base) { return p_text(P_DESC, text, x + 2 * PS, base, C_MUT, 1) + 46 * PS; }

static void panel_keys(void) {
    float x = X(170), b = Y(1010);
    if (!strcmp(pp.screen, "input")) {
        x = hint(pp.enter[0] ? pp.enter : "Go on", key_hint("Enter", x, b), b);
        hint("Cancel", key_hint("Esc", x, b), b);
    } else if (pp.nitem) {
        if (pp.nitem > 1) {
            x = hint("Move", key_hint("down", key_hint("up", x, b), b), b);
            x = hint("Choose", key_hint("Enter", x, b), b);
            char n[16];
            snprintf(n, sizeof n, "1-%d", pp.nitem < 9 ? pp.nitem : 9);
            x = hint("Go to that line", key_hint(n, x, b), b);
        } else x = hint(pp.item[0].title, key_hint("Enter", x, b), b);
        if (pp.has_esc) hint("Cancel", key_hint("Esc", x, b), b);
    } else p_line(P_DESC, pp.footer, x, b, C_MUT, 1, 1500 * PS);
}

static void panel_items(float y, float now) {
    const float RH = 108, GAP = 12;
    int n = pp.nitem < SHOWN ? pp.nitem : SHOWN;
    float x = X(170), w = 880 * PS;
    int top = (int)(y * PS + PY) - 1, end = (int)((y + n * (RH + GAP)) * PS + PY);
    float py = Y(y + (sel_y - first_y) * (RH + GAP));
    if (pp.nitem) p_box(x, py, w, RH * PS, RH * PS / 2, C_ACC, 1, 0);
    for (int i = 0; i < pp.nitem; i++) {
        float ry = Y(y + (i - first_y) * (RH + GAP)), cy = ry + RH * PS / 2;
        if (ry < top - 2 || ry + RH * PS > end + 2) continue;
        const pitem *it = &pp.item[i];
        int on = i == sel;
        rgb ink = on ? P_ONSEL : it->danger ? C_CHERRY : C_INK;
        char count[80];
        const char *desc = it->desc;
        if (clock_on && !strcmp(it->value, pp.def)) {
            int s = (int)ceilf(pp.timeout - (now - p_since));
            snprintf(count, sizeof count, "Starts by itself in %d second%s", s < 1 ? 1 : s, s <= 1 ? "" : "s");
            desc = count;
        }
        p_icon(it->icon, x + 60 * PS, cy, 42 * PS, on ? P_ONSEL : it->danger ? C_CHERRY : C_AMBER);
        float tw = (on ? 700 : 750) * PS;
        p_line(P_ITEM, it->title, x + 106 * PS, cy + (desc[0] ? -6 : 10) * PS, ink, 1, tw);
        if (desc[0]) p_line(P_DESC, desc, x + 106 * PS, cy + 27 * PS, on ? P_ONSEL2 : C_MUT, 1, tw);
        if (on) p_icon(icon_no("go"), x + w - 56 * PS, cy, 38 * PS, P_ONSEL);
    }
    if (pp.nitem > SHOWN) {   /* a thin line shows where in a long list this is */
        float h = n * (RH + GAP) - GAP;
        p_box(X(1072), Y(y), 5 * PS, h * PS, 3 * PS, C_WHITE, .10f, 0);
        p_box(X(1072), Y(y + h * first_y / pp.nitem), 5 * PS, h * n / pp.nitem * PS, 3 * PS, C_ACC, 1, 0);
    }
}

static void panel_steps(float y, float now) {
    float x = X(170), w = 880 * PS;
    for (int i = 0; i < pp.nstep; i++) {
        const char *how = pp.step[i][0], *t = pp.step[i][1];
        if (!strcmp(how, "done")) {
            p_icon(icon_no("check"), x + 16 * PS, Y(y + 20), 32 * PS, C_ACC);
            p_line(P_SUB, t, x + 44 * PS, Y(y + 30), C_ACC, 1, w - 44 * PS);
            y += 60;
        } else if (strcmp(how, "now")) {
            p_line(P_SUB, t, x, Y(y + 30), P_DIM, 1, w);
            y += 60;
        } else {
            p_line(P_NOW, t, x, Y(y + 34), C_INK, 1, w);
            y += 62;
            float bh = 14 * PS, r = bh / 2, y0 = Y(y), cy = y0 + r, fw, fx = x;
            if (pp.pct >= 0) fw = fmaxf(w * p_pct / 100, bh);
            else {   /* it does not know how long: a part of the line comes and goes */
                float p = fmodf(now, 2.2f) / 2.2f;
                p = p < .5f ? 2 * p * p : 1 - 2 * (1 - p) * (1 - p);
                fw = .34f * w;
                fx = x - fw + (w + fw) * p;
            }
            for (int py = (int)y0 - 1; py <= (int)(y0 + bh) + 1; py++)
                for (int px = (int)x - 1; px <= (int)(x + w) + 1; px++) {
                    float a = clampf(.5f - capsule_d(px + .5f, py + .5f, x, x + w, cy, r), 0, 1);
                    if (a <= 0) continue;
                    put(px, py, C_WHITE, a * .09f);
                    float b = clampf(.5f - capsule_d(px + .5f, py + .5f, fx, fx + fw, cy, r), 0, 1);
                    if (b > 0) put(px, py, mix(C_ACC, C_AMBER, clampf((px + .5f - fx) / fw, 0, 1)), a * b);
                }
            y += 26;
            float pw = 0;
            if (pp.pct >= 0) {
                char pct[8];
                snprintf(pct, sizeof pct, "%d%%", (int)(p_pct + .5f));
                pw = p_w(P_BODY, pct) + 24 * PS;
                p_text(P_BODY, pct, x + w - pw + 24 * PS, Y(y + 24), C_AMBER, 1);
            }
            p_line(P_DESC, pp.left[0] ? pp.left : pp.detail, x, Y(y + 23), C_MUT, 1, w - pw);
            y += 66;
        }
    }
}

static void panel_input(float y, float now) {
    float x = X(170), w = 880 * PS;
    if (pp.ncard) {
        float h = 28;
        for (int i = 0; i < pp.ncard; i++) h += strchr(pp.card[i][2], 'm') ? 98 : 84;
        p_box(x, Y(y), w, h * PS, 30 * PS, P_CARD, .92f, 0);
        float cy = y + 22;
        for (int i = 0; i < pp.ncard; i++) {
            int big = !!strchr(pp.card[i][2], 'm');
            p_line(P_DESC, pp.card[i][0], x + 40 * PS, Y(cy + 22), C_MUT, 1, w - 80 * PS);
            p_line(big ? P_MONO : P_ITEM, pp.card[i][1], x + 40 * PS, Y(cy + (big ? 70 : 58)), big ? C_AMBER : C_INK, 1, w - 80 * PS);
            cy += big ? 98 : 84;
        }
        y += h + 30;
    }
    p_line(P_BODY, pp.prompt, x, Y(y + 22), C_MUT, 1, w);
    y += 42;
    rgb edge = pp.error[0] && !typed_n ? C_CHERRY : C_ACC;
    p_box(x, Y(y), w, 88 * PS, 24 * PS, C_BG, .8f, 0);
    p_box(x, Y(y), w, 88 * PS, 24 * PS, edge, 1, 3 * PS);
    const char *t = typed;
    while (*t && p_w(P_MONO, t) > w - 90 * PS) t++;   /* the end is what is being typed */
    float cx = p_text(P_MONO, t, x + 34 * PS, Y(y + 58), C_INK, 1);
    if (fmodf(now - p_since, 1.1f) < .6f) p_box(cx + 5 * PS, Y(y + 21), fmaxf(2, 3 * PS), 46 * PS, 0, C_ACC, 1, 0);
    y += 104;
    if (pp.error[0]) p_para(P_DESC, pp.error, x, Y(y), w, 30 * PS, C_CHERRY, 1);
}

static void panel_frame(float now) {
    int right = (int)X(1100) < W ? (int)X(1100) : W;      /* the cupcake stays */
    for (int y = 0; y < H; y++) memcpy(cv + (size_t)y * W, bg + (size_t)y * W, (size_t)(y > (int)Y(945) ? W : right) * 4);
    GA = clampf((now - p_since) / .22f, 0, 1);
    float x = p_text(P_TITLE, pp.title, X(170), Y(223), C_INK, 1);
    if (pp.accent[0]) p_text(P_TITLE, pp.accent, pp.title[0] ? x + pf[P_TITLE].g[0].adv : x, Y(223), pp.danger ? C_CHERRY : C_ACC, 1);
    float y = 250, w = 880 * PS;
    if (pp.sub[0]) y = (p_para(P_SUB, pp.sub, X(170), Y(y), w, 40 * PS, C_MUT, 1) - PY) / PS;
    if (pp.ntext) y += 18;
    for (int i = 0; i < pp.ntext; i++) y = (p_para(P_BODY, pp.text[i], X(170), Y(y), w, 35 * PS, C_INK, 1) - PY) / PS + 10;
    y += pp.ntext ? 22 : 36;
    if (!strcmp(pp.screen, "input")) panel_input(y, now);
    else if (!strcmp(pp.screen, "steps")) panel_steps(y, now);
    else panel_items(y, now);
    panel_keys();
    GA = 1;
}

/* ------------------------------------------------------------------------------------------------ keys */
/* 1: `answer` is what the person chose */
static int panel_key(int k, char *answer, size_t n) {   /* a character, or 'U'+256, 'D'+256 for the arrows */
    enum { UP = 'U' + 256, DOWN = 'D' + 256 };
    clock_on = 0;
    if (!strcmp(pp.screen, "input")) {
        if (k == '\r' || k == '\n' || k == 27) { snprintf(answer, n, "%s", k == 27 ? "" : typed); return 1; }
        if ((k == 127 || k == 8) && typed_n) typed[--typed_n] = 0;
        else if (k == 21) typed[typed_n = 0] = 0;
        else if (k >= 32 && k < 127 && typed_n < (int)sizeof typed - 1) { typed[typed_n++] = (char)k; typed[typed_n] = 0; }
        return 0;
    }
    if (!pp.nitem) return 0;
    if (k == UP) sel = (sel + pp.nitem - 1) % pp.nitem;
    else if (k == DOWN || k == '\t') sel = (sel + 1) % pp.nitem;
    else if (k >= '1' && k <= '9' && k - '1' < pp.nitem) sel = k - '1';
    else if (k == '\r' || k == '\n') { snprintf(answer, n, "%s", pp.item[sel].value); return 1; }
    else if (k == 27 && pp.has_esc) { snprintf(answer, n, "%s", pp.esc); return 1; }
    if (sel < first) first = sel;
    if (sel >= first + SHOWN) first = sel - SHOWN + 1;
    return 0;
}
/* every key in b, of which the last may be half an arrow key; *half says so, and how much of b it is */
static int panel_keys_in(const char *b, int n, int *half, char *answer, size_t an) {
    *half = 0;
    for (int i = 0; i < n; i++) {
        int k = (unsigned char)b[i];
        if (k == 27) {
            if (i + 1 >= n) { *half = 1; return 0; }
            if (b[i + 1] == '[' || b[i + 1] == 'O') {
                int e = i + 2;
                while (e < n && (b[e] < 64 || (e == i + 2 && b[e] == '['))) e++;   /* the Linux console's F1 is ESC [ [ A */
                if (e >= n) { *half = n - i; return 0; }
                k = e != i + 2 ? 0 : b[e] == 'A' ? 'U' + 256 : b[e] == 'B' ? 'D' + 256 : 0;
                i = e;
                if (!k) continue;
            }
        }
        if (panel_key(k, answer, an)) return 1;
    }
    return 0;
}

static int cmd_panel_render(char **a, int n) {
    if (canvas(atoi(a[2]), atoi(a[3])) || panel_canvas()) return 1;
    char answer[200] = "";
    int half = 0;
    snprintf(pp.screen, sizeof pp.screen, "none");
    if (panel_read(a[0], 0)) return 1;
    if (n > 5 && panel_keys_in(a[5], (int)strlen(a[5]), &half, answer, sizeof answer)) printf("answer:%s\n", answer);
    else if (half == 1 && panel_key(27, answer, sizeof answer)) printf("answer:%s\n", answer);
    sel_y = sel;
    first_y = first;
    p_pct = pp.pct;
    panel_frame(strtof(a[4], 0));
    FILE *f = fopen(a[1], "wb");
    if (!f) return 1;
    fprintf(f, "P6\n%d %d\n255\n", W, H);
    for (int i = 0; i < W * H; i++) { unsigned char px[3] = {cv[i] >> 16 & 255, cv[i] >> 8 & 255, cv[i] & 255}; fwrite(px, 1, 3, f); }
    return fclose(f) ? 1 : 0;
}

static int cmd_text(void) {
    int tty = open(env("SPLASH_TTY", "/dev/tty1"), O_RDWR | O_NOCTTY | O_NONBLOCK);
    struct termios t;
    if (tty < 0) return 1;
    ioctl(tty, KDSETMODE, KD_TEXT);
    if (!tcgetattr(tty, &t)) {
        t.c_iflag |= ICRNL | IXON;
        t.c_oflag |= OPOST | ONLCR;
        t.c_lflag |= ICANON | ECHO | ECHOE | ECHOK | ISIG | IEXTEN;
        tcsetattr(tty, TCSANOW, &t);
    }
    return 0;
}

static int panel_answer(const char *dir, const char *answer) {
    char part[300], path[300];
    snprintf(part, sizeof part, "%s/answer.part", dir);
    snprintf(path, sizeof path, "%s/answer.%d", dir, pp.id);
    FILE *f = fopen(part, "w");
    if (!f) return -1;
    fprintf(f, "%s\n", answer);
    return fclose(f) || rename(part, path) ? -1 : 0;
}

static int cmd_panel(const char *dir) {
    char path[300], ready[300], b[64], answer[200];
    snprintf(path, sizeof path, "%s/screen", dir);
    snprintf(ready, sizeof ready, "%s/ready", dir);
    const char *bad = fb_open(AT_FDCWD, env("SPLASH_FB", "/dev/fb0"));
    if (bad) { fprintf(stderr, "dessert-splash: panel: %s\n", bad); return 1; }
    int tty = open(env("SPLASH_TTY", "/dev/tty1"), O_RDWR | O_NOCTTY | O_NONBLOCK | O_CLOEXEC);
    struct termios old, raw;
    if (tty < 0 || tcgetattr(tty, &old)) { fprintf(stderr, "dessert-splash: panel: no keyboard\n"); return 1; }
    signals();
    uint32_t *shown = malloc((size_t)W * H * 4);
    if (!shown || panel_canvas()) return 1;
    snprintf(pp.screen, sizeof pp.screen, "none");
    raw = old;
    cfmakeraw(&raw);
    raw.c_oflag = old.c_oflag;     /* the text version writes meanwhile, and is read if this program dies */
    tcsetattr(tty, TCSAFLUSH, &raw);
    ioctl(tty, KDSETMODE, KD_GRAPHICS);
    struct stat last = {0}, sb;
    float t0 = mono(), prev = 0, checked = 0, esc_at = 0;
    int all = 1, dirty = 1, have = 0, blink = 0, secs = 0, asked = 0, answered = 0;
    while (!stop) {
        float now = mono() - t0, dt = now - prev;
        prev = now;
        if (!stat(path, &sb) && (sb.st_mtim.tv_sec != last.st_mtim.tv_sec || sb.st_mtim.tv_nsec != last.st_mtim.tv_nsec ||
                                 sb.st_ino != last.st_ino || sb.st_size != last.st_size)) {
            last = sb;
            if (!panel_read(path, now)) dirty = 1;
            if (pp.id != asked) { asked = pp.id; answered = 0; have = 0; }
        }
        if (now - checked > .2f) {   /* another graphics driver takes over from simpledrm */
            checked = now;
            if (fb.fd >= 0 && ioctl(fb.fd, FBIOPAN_DISPLAY, &fb.vi) && errno == ENODEV) fb_close();
            if (fb.fd < 0) {
                if (fb_open(AT_FDCWD, env("SPLASH_FB", "/dev/fb0"))) { fb.fd = -1; nap(50); continue; }
                free(shown);
                if (!(shown = malloc((size_t)W * H * 4)) || panel_canvas()) break;
                all = 1;
            }
        }
        if (fb.fd < 0) { nap(50); continue; }

        ssize_t n = read(tty, b + have, sizeof b - (size_t)have);
        int open_q = pp.id && !answered, done = 0, half = 0;
        if (n > 0) {
            if (!open_q || now - p_since < pp.settle) have = 0;
            else {
                have += (int)n;
                done = panel_keys_in(b, have, &half, answer, sizeof answer);
                if (half) { memmove(b, b + have - half, (size_t)half); esc_at = now; }
                have = half;
                dirty = 1;
            }
        } else if (have && now - esc_at > .08f) {   /* nothing followed: it was the Esc key */
            if (have == 1 && open_q) done = panel_key(27, answer, sizeof answer);
            have = 0;
            dirty = 1;
        }
        if (open_q && !done && clock_on && now - p_since >= pp.timeout) { snprintf(answer, sizeof answer, "%s", pp.def); done = 1; }
        if (done) {
            if (panel_answer(dir, answer)) { fprintf(stderr, "dessert-splash: panel: the answer cannot be written\n"); break; }
            answered = 1;
            clock_on = 0;
        }

        float k = clampf(dt * 16, 0, 1);
        int moving = now - p_since < .4f || !strcmp(pp.screen, "steps");
        if (fabsf(sel - sel_y) > .003f) { sel_y += (sel - sel_y) * k; moving = 1; } else sel_y = sel;
        if (fabsf(first - first_y) > .003f) { first_y += (first - first_y) * k; moving = 1; } else first_y = first;
        if (pp.pct >= 0) p_pct += (pp.pct - p_pct) * clampf(dt * 5, 0, 1);
        if ((int)((now - p_since) / .3f) != blink) { blink = (int)((now - p_since) / .3f); if (!strcmp(pp.screen, "input")) dirty = 1; }
        if (clock_on && (int)(now - p_since) != secs) { secs = (int)(now - p_since); dirty = 1; }
        if (dirty || moving || all) {
            panel_frame(now);
            for (int y = 0; y < H; y++)   /* only the lines that changed go to the screen */
                if (all || memcmp(shown + (size_t)y * W, cv + (size_t)y * W, (size_t)W * 4)) {
                    blit(y, y + 1, 1);
                    memcpy(shown + (size_t)y * W, cv + (size_t)y * W, (size_t)W * 4);
                }
            if (all) { int fd = open(ready, O_WRONLY | O_CREAT | O_CLOEXEC, 0644); if (fd >= 0) close(fd); }
            all = dirty = 0;
        }
        nap(!strcmp(pp.screen, "steps") ? 60 : 25);     /* the copying has the computer first */
    }
    if (fb.fd >= 0) fb_black();
    tcsetattr(tty, TCSAFLUSH, &old);
    ioctl(tty, KDSETMODE, KD_TEXT);
    unlink(ready);
    return 0;
}
