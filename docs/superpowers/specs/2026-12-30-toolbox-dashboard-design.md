# Dessert Toolbox: a home of three pages

The app opens as a dashboard of the laptop. Everything about updates moves to a second page next to it.

## What the user sees
- A bar like frosted glass floats over the lower end of the pages, with "Dashboard" and "Updates" (owner, 2026-12-30; it replaces two tabs under the app bar). The dashboard has three columns from 1100dp, two from 840dp, else one. A swipe (touchscreen, or two fingers on the touchpad) or a click changes the page. A dot on
  "Updates" shows that an update is ready or waiting for a restart.
- **Start** (owner, 2026-12-31: like the Play Store): the big icon on a plain window, it fades, then the bar, the top, and the cards rise into place
  (ui/StartScreen, Android 12 and newer).
- **Icon** (owner, 2026-12-31): a cupcake whose cup is an amber toolbox, blue frosting. Buttons of a dashboard card have the colours of its icon.
- **Behind the pages** (owner, 2026-12-31; it replaces the banner): the desserts as a faint pattern that stays in place; cards are 94% solid.
- **Dashboard:** chips for battery, Wi-Fi and uptime, and six cards, each with its
  own colour: This PC, Processor, Disk, Sound, RAM, Icons. Two columns from 840dp, else one.
- **Updates:** updates, installed system, Googlebook OS, bug report, install from a folder, remove waiting updates: as before.
- **Settings** (owner, 2026-12-31; it replaces the gear): the everyday settings and laptop options. At its end "Developer settings" opens a page of
  its own: update source, system flags, diagnostics, security, memory, and what is marked experimental or beta (CfgOptions.isDevelopment).
- A notification and Android's Settings > Software update open "Updates"; the launcher icon opens "Dashboard".

## Rules
- Real numbers only. What a laptop does not report is hidden, never invented.
- Sound has presets only, no adjustable bands (owner, 2026-12-30). The graph is computed from the preset's own filters and changes with the choice. The card looks like the owner's picture: bars
  from the lower edge, five dB lines, a curve, and a pill with the preset's name, which opens the list.
- PC and disk cards look like the owner's picture too, with what a laptop really reports. Left out: SSD health (nothing reads it yet), and serial
  numbers (people share screenshots). Secure Boot comes from the kernel's boot data, disk speeds from /proc/diskstats, kept open.
- Icons: six of the laptop's apps show the chosen pack before it is used (owner, 2026-12-30).
  A choice is saved as SPEAKER_PROFILE and applies at the next start.
- No "optimize memory": Android manages memory itself.
- Icons: the installed icon packs, on the dashboard only.
- "Use the system colors" also replaces the cards' own colours.
- No new permission, no library, no change to the root helper.

## Approaches
- Processor load: the root helper (one service start for every sample: too heavy every 2 s), or files the app can open itself. Chosen: /proc/stat,
  and where SELinux blocks it, the idle time of each core in /sys/devices/system/cpu.
- Pages: two activities (no swipe), or one activity with a small pager of our own. Chosen: the pager, as the app has no libraries.
- Sound graph: a picture for each preset, or computed. Chosen: computed; a test compares the app's table with usb/audio/dsp.
