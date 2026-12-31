# Icon packs

Google's launcher reads no icon packs. Dessert puts the pack's pictures into the apps' own icons instead, with Android's resource overlays
("fabricated" ones, the kind Android itself uses for wallpaper colours). No app is changed, and everything that shows an icon follows.

* **Toolbox:** the Icons card of the dashboard, or Settings > General > Icon pack (`IconPacks.java`) sends the root service the request `icons` with `pack PACKAGE` or `pack none`.
  Under the list, a preview shows six of the laptop's apps with the chosen pack's icons before anything is changed (`org.dessert86.icons.Preview`, with
  the tool's own `Pack.java`).
* **`usb/icons.sh`** (root) runs `usb/icon-tool.jar` (`icon-tool/`, `sh icon-tool/build.sh`): `render` gives up root, reads the pack and writes
  pictures and a plan to `/data/local/tmp/dessert-icons`; `apply` makes the overlays. State: `/data/misc/dessert86/icons`.
* **Service `dessert_icons`** waits for `/data/system/packages.list` to change and gives new and updated apps their icon. It ends at once when no pack is chosen.

What had to be found out (Googlebook OS build 17068098):

* An overlay can hold a picture, not an XML file, and the launcher shrinks a plain picture onto a white disc. So the app's adaptive icon stays and
  one of its layers becomes the picture (`LayerPick.java`). Apps whose icon has no such layer (drawn inside the XML, a `<bitmap>` tag, a layer whose
  name the app's builder removed) get the small picture.
* A picture inside a `<bitmap>` tag cannot be swapped: Android then shows its default icon.
* Apps that list what may be overlaid (Chrome, Contacts, Files) refuse overlays of `com.android.shell`. Overlays of a system app made for Android 9
  or older are not checked, so ours belong to `com.android.cts.ctsshim`. Only root may do that.
* The launcher reloads an icon when its package changed. The tool sets one activity of the app to "enabled" and back to its default; the launcher
  and the app keep running.
* `idmapd` may read pictures of the SELinux type `apk_tmp_file`, not `shell_data_file`. Refused, it only says `commit failed`; nothing is logged.
* The daily account is user 10.

Tests: `sh tools/test_icons.sh` (no Android needed), `tools/qemu_icons_test.py TREE` (whole system, with the pack in `tests/icon-pack`).
