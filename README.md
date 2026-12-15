# Cockpit for OPPO Find N6

Phone version of the Windows cockpit bar: a thin glowing edge tab on the cover screen that opens a glass panel,
and a slim docked column of lenses on the unfolded inner screen.

- Rings: battery, temperature, storage (cyan / amber / rose)
- Charging speed and time to full, earbuds battery, screen time, next alarm
- Toggles: Wi-Fi and Bluetooth panels, Do Not Disturb, torch, auto-rotate
- Music controls (play/pause/skip as media keys), live pill when charging starts
- No notification access, SMS or accessibility permissions, so Play Protect's Singapore fraud check doesn't block the install
- Shelf: copied text (saved when you open the panel or tap "Save clip") and today's screenshots; drag into apps
- Pinned apps, Ask Claude, app pairs that open side by side on the inner screen
- Home screen widget with the three rings

No internet permission. Nothing leaves the phone.

## Build
GitHub Actions builds `Cockpit-N.apk` on every push to `main` and attaches it to a release.
