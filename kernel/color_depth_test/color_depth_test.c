/* For tools/qemu_color_depth_test.py: mode changes on a virtual screen, and what its "max bpc" is after each. The screen takes 6 to 16. */
#include <drm/drm.h>
#include <drm/drm_mode.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>

#define PARAM "/sys/module/drm/parameters/dessert_max_bpc"
static int fd, bad;
static uint32_t conn, crtc, fb, p_bpc, p_crtc;
static struct drm_mode_modeinfo mode;

static int io(unsigned long r, void *a) { return ioctl(fd, r, a); }
static void limit(const char *v) { FILE *f = fopen(PARAM, "w"); if (!f || fputs(v, f) < 0 || fclose(f)) printf("FAIL cannot write %s\n", PARAM), bad++; }

static uint64_t props(void)		/* finds the two properties, returns "max bpc" */
{
	uint32_t id[64]; uint64_t val[64], now = 0;
	struct drm_mode_obj_get_properties o = { .props_ptr = (uintptr_t)id, .prop_values_ptr = (uintptr_t)val, .count_props = 64,
		.obj_id = conn, .obj_type = DRM_MODE_OBJECT_CONNECTOR };

	if (io(DRM_IOCTL_MODE_OBJ_GETPROPERTIES, &o)) return 0;
	for (unsigned int i = 0; i < o.count_props && i < 64; i++) {
		struct drm_mode_get_property p = { .prop_id = id[i] };

		io(DRM_IOCTL_MODE_GETPROPERTY, &p);
		if (!strcmp(p.name, "max bpc")) p_bpc = id[i], now = val[i];
		if (!strcmp(p.name, "CRTC_ID")) p_crtc = id[i];
	}
	return now;
}

static int set_mode(void)
{
	struct drm_mode_crtc c = { .set_connectors_ptr = (uintptr_t)&conn, .count_connectors = 1, .crtc_id = crtc, .fb_id = fb, .mode_valid = 1, .mode = mode };

	return io(DRM_IOCTL_MODE_SETCRTC, &c) ? -errno : 0;
}

static int atomic(uint32_t prop, uint64_t val, uint32_t flags)
{
	uint32_t n = 1;
	struct drm_mode_atomic a = { .flags = flags, .count_objs = 1, .objs_ptr = (uintptr_t)&conn, .count_props_ptr = (uintptr_t)&n,
		.props_ptr = (uintptr_t)&prop, .prop_values_ptr = (uintptr_t)&val };

	return io(DRM_IOCTL_MODE_ATOMIC, &a) ? -errno : 0;
}

static void is(const char *what, int err, uint64_t want)
{
	uint64_t got = props();
	int ok = !err && got == want;

	printf("%s %s: %d, max bpc %d (wanted %d)\n", ok ? "ok  " : "FAIL", what, err, (int)got, (int)want);
	bad += !ok;
}

int main(int argc, char **argv)
{
	uint32_t conns[4], crtcs[4], encs[4];
	struct drm_mode_modeinfo modes[64];
	struct drm_set_client_cap cap = { DRM_CLIENT_CAP_ATOMIC, 1 };
	struct drm_mode_card_res r = { .connector_id_ptr = (uintptr_t)conns, .count_connectors = 4, .crtc_id_ptr = (uintptr_t)crtcs, .count_crtcs = 4 };
	struct drm_mode_get_connector c = { .modes_ptr = (uintptr_t)modes, .count_modes = 64, .encoders_ptr = (uintptr_t)encs, .count_encoders = 4 };
	struct drm_mode_create_dumb d = { .bpp = 32 };
	struct drm_mode_fb_cmd f = { .bpp = 32, .depth = 24 };

	setvbuf(stdout, NULL, _IONBF, 0);
	fd = open(argc > 1 ? argv[1] : "/dev/dri/card0", O_RDWR);
	if (fd < 0 || io(DRM_IOCTL_SET_CLIENT_CAP, &cap) || io(DRM_IOCTL_MODE_GETRESOURCES, &r) || !r.count_connectors) return printf("FAIL no screen: %s\n", strerror(errno)), 1;
	conn = c.connector_id = conns[0]; crtc = crtcs[0];
	if (io(DRM_IOCTL_MODE_GETCONNECTOR, &c) || !c.count_modes || c.count_modes > 64) return printf("FAIL no mode\n"), 1;
	mode = modes[0];
	d.width = f.width = mode.hdisplay; d.height = f.height = mode.vdisplay;
	if (io(DRM_IOCTL_MODE_CREATE_DUMB, &d)) return printf("FAIL no memory for the picture\n"), 1;
	f.pitch = d.pitch; f.handle = d.handle;
	if (io(DRM_IOCTL_MODE_ADDFB, &f)) return printf("FAIL no picture\n"), 1;
	fb = f.fb_id;

	is("no limit: the driver's own", set_mode(), 16);
	limit("8");
	is("limit 8, a commit that may not change the mode", atomic(p_crtc, crtc, 0), 16);
	is("limit 8, a test-only commit", atomic(p_crtc, crtc, DRM_MODE_ATOMIC_TEST_ONLY | DRM_MODE_ATOMIC_ALLOW_MODESET), 16);
	is("limit 8, a mode change", set_mode(), 8);
	is("limit 8 stays in later commits", atomic(p_crtc, crtc, 0), 8);
	limit("10");
	is("limit 10, a program asks for 12", atomic(p_bpc, 12, DRM_MODE_ATOMIC_ALLOW_MODESET), 10);
	is("limit 10, a program asks for 8", atomic(p_bpc, 8, DRM_MODE_ATOMIC_ALLOW_MODESET), 8);
	limit("3");
	is("limit 3: not below what the screen takes", set_mode(), 6);
	limit("0");
	is("no limit again, a program asks for 12", atomic(p_bpc, 12, DRM_MODE_ATOMIC_ALLOW_MODESET), 12);
	puts(bad ? "COLOR_DEPTH_FAIL" : "COLOR_DEPTH_PASS");
	return !!bad;
}
