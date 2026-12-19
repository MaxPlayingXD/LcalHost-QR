# LocalHost QR

Android app to host a selected website folder over the local network, detect local IPv4 addresses, preview the site, and create QR codes for either the hosted site or a custom URL.

## Features
- Pick a website folder with Android's system folder picker.
- Start and stop an embedded HTTP server.
- Detect IPv4 addresses assigned to the phone.
- Generate a QR code for the local site or any custom URL.
- Open a local preview and copy the URL.
- Keep the server running with a foreground notification.

## Build
Pushes to main and manual workflow runs build a debug APK. Download it from **Actions → Android APK → Artifacts**.

## Network limitations
The phone and client devices must be on the same network and that network must allow device-to-device connections. Some Android hotspot implementations isolate connected clients or block access to the hotspot host; an app cannot bypass those restrictions. The address list shows addresses assigned to the phone, but not every address is necessarily reachable by other devices.
