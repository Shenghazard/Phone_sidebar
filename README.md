# Cockpit for OPPO Find N6

Phone version of the Windows cockpit bar: a thin glowing edge tab on the cover screen that opens a frosted glass panel,
and a slim docked column of lenses on the unfolded inner screen.

- **Tab grows into a pill** for ~4 s on real events: charger in (W, %, full-at time), earbuds connected, phone getting
  warm or hot, the night before an alarm, 80% while charging, 20% left
- **Heat as colour**: battery arc and tab glow are cyan / amber / rose from Android's thermal status (gentle pulse when
  throttling); the other rings stay neutral grey; labels say "about 9 h left" or "full at 14:20"
- **Real frosted glass**: the panel is a small floating window using Android's background blur; solid in battery saver
- **Since last charge**: time off the charger, % used, drain per hour, unlocks, a battery-today line, time left
- **Clip shelf**: whatever you copied is saved when the panel opens; pin, share, remove, drag into apps; pinned clips are
  kept after restart; today's screenshots too
- **Swipeable pages** (Glance, Shelf, Apps), reopens on the last one; shortcuts into apps (a chat, a route) from the
  apps' own shortcut pickers; pinned apps and Ask Claude
- Home screen widget with the rings

No internet permission. No notification access, SMS, accessibility or "all apps" permissions, so Play Protect's
Singapore fraud check doesn't block the install. No toggles or music controls: ColorOS Control Center has those.

## Build
GitHub Actions builds `Cockpit-N.apk` on every push to `main` and attaches it to a release.
