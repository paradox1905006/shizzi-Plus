# Hotspot devices (Shizzi+)

Added by D.Paradox on top of Shizzi by carlelieser. All of it runs through
Shizuku at shell privilege (UID 2000): no root, no modules.

## How each part works

| Part | Mechanism |
| --- | --- |
| Device list | The hotspot interface's neighbor table (`ip neigh`) for IP and MAC, plus the hostnames tethering learned over DHCP (`TetheringEventCallback.onClientsChanged`). If a device gave no hostname it shows as "Unknown device"; rename it to keep a name. |
| Data usage | Per-station byte counters from the Wi-Fi driver over generic netlink (nl80211, the data behind `iw station dump`). The hotspot's IPv4 traffic is NATed before it reaches Shizzi's datapath, so counting there cannot tell devices apart; the Wi-Fi layer can. Download is bytes sent to the device, upload is bytes received from it. |
| Per-device limit | Compared against the device's total usage after every poll (every 3 s). On reaching it the device is blocked and a notification is posted. "Reset usage" clears the total. |
| Block / unblock | The hotspot's blocked-client list (`SoftApConfiguration.setBlockedClientList`), editable at shell privilege. Wi-Fi hotspot devices only; USB and Ethernet clients cannot be blocked per device. |
| Master cap | The session's total tunnel traffic. At the cap the session is stopped, which turns the hotspot off for everyone. Per session. |
| History | One entry per finished session, last 50 kept on the phone. |

## What it cannot do

- **Per-device speed limit.** Shaping one device needs `tc` or `iptables`;
  both are refused to the shell (`Permission denied`). The hotspot API has no
  per-device rate either. It would need Shizuku running as root.
- **Usage and limits when the driver hides station statistics.** Some devices'
  SELinux policy or driver does not let the shell read nl80211. The screen then
  says usage is unavailable, and limits cannot trigger. Listing, manual block
  and the master cap still work.
- **Enforcement without polling.** Limits and the cap are checked while a
  Shizzi+ session runs or the Devices screen is open.
- Usage before the app first saw a device counts from that device's current
  Wi-Fi connection.

## Known risks

- Changing the hotspot's blocked list is a settings change. On most Android 11+
  builds it applies live; if a ROM restarts the hotspot instead, blocking a
  device also drops the session.
- The blocked list lives in the phone's hotspot settings, so blocks survive
  after the app is closed. Unblock from the Devices screen.
