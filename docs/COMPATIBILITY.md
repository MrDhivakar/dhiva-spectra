# Feature compatibility matrix

| Feature | Phone only | Android-version dependent | External hardware | Status in this build |
|---|---|---|---|---|
| Network type, operator, roaming, data state | ✔ | `READ_PHONE_STATE` needed | – | Implemented |
| Cell ID, TAC/LAC, MCC/MNC, dBm | ✔ | Location permission; some fields vary by OEM/modem | – | Implemented |
| RSRP / RSRQ / SINR | ✔ | API 26+ (LTE), 29+ (NR); modem may hide them | – | Implemented, shows "Unavailable" when hidden |
| RSSI (LTE) | ✔ | API 29+ | – | Implemented |
| Band / frequency | rarely | not reliably exposed | – | Not shown (by design) |
| Dual-SIM names | ✔ | needs SIM + phone permission | – | Slot/carrier list only |
| Wi-Fi scan, channel, band, security | ✔ | Scan throttling (API 28+); location permission | – | Implemented |
| Wi-Fi 6 GHz | – | needs Wi-Fi 6E hardware and API 30+ | – | Shown if present in scan results |
| BLE discovery | ✔ | API 31+ uses BLUETOOTH_SCAN/CONNECT | – | Implemented |
| Bluetooth Classic discovery | ✔ | – | – | Not implemented |
| Public IP / ISP / ASN / approximate location | ✔ | – | Internet + consent | Implemented via ipwho.is |
| DNS lookup, TCP latency/loss | ✔ | – | – | Implemented |
| ICMP ping, traceroute | ✘ | not available to unprivileged apps | – | Not implemented |
| LAN discovery | ✔ | blocked by client isolation/VPN/firewall | – | Best-effort /24 reachability sweep |
| MAC addresses of LAN hosts | ✘ | hidden from apps on Android 10+ | – | Never shown |
| RTL-SDR spectrum / waterfall | ✘ | needs USB host | RTL-SDR dongle + OTG + driver | Detection only; no driver bundled |
| Wi-Fi CSI sensing | ✘ | – | CSI-capable device | Explanatory screen only |
| Room/3D mapping (ARCore/LiDAR/mmWave) | ✘ | ARCore-supported devices | depth/mmWave sensor | Not implemented |
| Wi-Fi QR scan (camera, on-device decoding) | ✔ | needs camera | – | Group 1 |
| Wi-Fi QR generate / save PNG | ✔ | – | – | Group 1 |
| Add scanned network to Android | ✔ | API 30+: system "add network" dialog; API 29: network suggestion; API 26-28: not possible (manual); WEP never | – | Group 1 |
| Wi-Fi heatmap (manual plan, real RSSI of connected network) | ✔ | location permission for RSSI | – | Group 1; estimates limited to 3 m from a measurement |
