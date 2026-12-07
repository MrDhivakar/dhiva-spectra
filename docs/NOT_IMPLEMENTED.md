# What is NOT implemented in this version (and why)

**Cannot be done on ordinary phone hardware**
- Seeing arbitrary nearby radio signals through the cellular modem; spectrum/waterfall without an SDR receiver.
- ICMP ping / traceroute from an unprivileged app (TCP connect timing is used instead).
- Reading LAN hosts' MAC addresses; reading other people's Wi-Fi passwords (never attempted).
- Detecting IMSI catchers with certainty; detecting people with normal Wi-Fi scans.

**Not built yet (feasible, but missing from this delivery)**
- RTL-SDR USB driver and live spectrum; CSI data input and motion estimation.
- ARCore/depth 3D mapping, mmWave integration. (Wi-Fi QR scan/generate and the manual-floor-plan heatmap were added in Group 1; saved-credential display is intentionally never implemented.)
- Bluetooth Classic discovery; download/upload speed test; traceroute.
- Alert Center and notifications (no background monitoring exists; scans run only while you start them).
- OpenStreetMap maps for IP location or towers; tower coordinates (none are ever invented).
- Full Tamil translation (only name, tagline, navigation); Android instrumented UI tests; first-run permission UI tests.

**Verification status**
- Group 1 (QR + heatmap) is unbuilt and untested in any CI run by me. The earlier code was reported by the owner as building without errors; I could not verify that. Run the GitHub Action and fix any errors it reports.
