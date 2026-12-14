# Shizzi+ changes

Changes made in the Shizzi+ fork, on top of Shizzi 0.6.0 by
[carlelieser](https://github.com/carlelieser/shizzi). The original history stays
in [CHANGELOG.md](CHANGELOG.md), untouched.

## [0.6.0-plus.3]

### Fixed

- Hotspot devices were not listed on some phones: the hotspot interface is now found even when tethering types it as unknown or Ethernet, an empty Wi-Fi station list falls back to the neighbor table, and the screen shows details when no device is found.

## [0.6.0-plus.2]

### Added

- **Hotspot devices screen** (devices icon on Home): name, MAC and IP of each
  connected device; devices stay listed when offline or blocked.
- **Per-device data usage**, for the session and in total, read from the Wi-Fi
  driver's per-station counters (nl80211) so it is not affected by the NAT
  that hides devices from the datapath.
- **Per-device data limit.** A device that reaches its limit is blocked
  automatically and you get a notification.
- **Manual block / unblock** through the hotspot's own blocked-client list.
- **Master data cap.** When all devices together reach it, the session stops,
  every device loses internet, and you get a notification.
- **Session history**: start, duration, data, peak devices, why it ended and
  each device's share.
- Per-device speed limit is shown as unavailable, with the reason.

### Notes

- New AIDL calls `getClients` / `setClientBlocked`; the helper restarts once
  after updating.
- Original `LICENSE` (MIT, Carlos Santos) added to the repository root.

## [0.6.0-plus.1]

### Changed

- **Name.** The app is now **Shizzi+**.
- **Package name.** `applicationId` is `com.dparadox.shizziplus`, so Shizzi+
  installs next to the original Shizzi instead of replacing it. Source
  packages (`namespace`) stay `dev.shizzi`, which keeps upstream merges easy.
  Shizuku permission must be granted to Shizzi+ again.
- **Logo.** Same logo with a white "+" added at the top.
- **Settings → About.** Shows "Forked from Shizzi, original author:
  carlelieser" (links to the original repository) and "New changes added by
  D.Paradox".
- **Automation.** Intent target package is now `com.dparadox.shizziplus`
  (the Setup dialog shows it). Action names (`dev.shizzi.action.*`) are
  unchanged, so existing Tasker/MacroDroid actions keep working once the
  package is updated.
- **Version.** `0.6.0-plus.1` (versionCode 9).
