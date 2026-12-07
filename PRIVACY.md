# Privacy Policy (template — review and adapt before public distribution)

**App:** DHIVA SPECTRA  **Contact:** <your contact email>  **Last updated:** <date>

## Data stored on your device
Scan observations (cellular signal and cell IDs, Wi-Fi networks seen, Bluetooth LE advertisements you scanned), settings, and the last public-IP lookup result. Stored locally in a private app database. Nothing is uploaded.
Observations may include identifiers of *nearby* networks and devices (SSIDs, BSSIDs, Bluetooth addresses). Do not share exports unless you are comfortable with that.

Floor plans and heatmap measurements (positions you tapped, signal level, network name/BSSID) are stored locally and removed by Settings → Delete all local data.
Generated QR codes contain the password you typed; the image is saved only where you choose.

## Data sent off your device
Only when you press a lookup and approve the consent prompt: a request to **ipwho.is** to look up your public IP address (or an IP you typed). That service sees your public IP and standard connection metadata. Consent can be withdrawn in Settings. DNS lookups and TCP latency tests contact the host you enter.

## Not used
No account, no advertising SDK, no analytics or crash-reporting SDK, no backend.

## Permissions
- Location: Android requires it for Wi-Fi scan results and cell identity. The app does not read or store your GPS position.
- Phone state: network type, operator, SIM slot names.
- Bluetooth scan/connect (Android 12+): discover nearby BLE advertisements and read names. Android 11 and older use location instead.
- Camera: scan Wi-Fi QR codes. Frames are processed on the device by a bundled decoder and are not stored or uploaded. Scanned passwords are shown only on screen.
- Internet / network state: user-approved lookups and online/offline detection.
- Wi-Fi state / change Wi-Fi state: read scan results and request a scan.

## Your controls
Export (CSV/PDF) and delete-all-data are in Reports and Settings; retention is configurable.
