# Toolbox dashboard: plan

Spec: docs/superpowers/specs/2026-12-30-toolbox-dashboard-design.md. App only (updater-app/), Java 8 language level, no libraries, API 30+.

1. `core/CpuStats.java`: load of each core from /proc/stat text or a cpuidle tree, clocks, cores from threads. Test: CoreTest, with a made-up tree.
2. `core/SoundCurve.java`: the presets' filters and their response in dB. Test: CoreTest compares every filter with usb/audio/dsp/*.ini.
3. `ui/Pager.java`, `M3.pagedScreen`, `ui/FloatingBar.java` with the pages' names and a dot.
4. `ui/Charts.java`: `Line` (last minute), `Cores`, `Equalizer`. `M3Theme.accent`.
5. `Dashboard.java` (the cards, moved out of MainActivity) and `SoundCard.java`; MainActivity keeps the update cards.
6. Banner: `tools/ToolboxBanner.java` makes the strip and the dark versions from dessert_header.jpg.
7. Checks: tools/test_updater_core.sh, a build, the whole system in QEMU (light, dark, narrow, SELinux blocking).

To watch: a core that sleeps longer than one sample; a laptop with no battery; one with many cores; no root helper (live USB); a preset set by hand.
