# UDR Architecture

Android 11+ ordinary APK. No root, bootloader unlock, firmware modification, system signing, Shizuku, or Accessibility dependency.

## Two connection paths
- Native/system discovery: best effort only where OEM firmware exposes a usable receiver implementation.
- Companion path: primary supported path using NSD/mDNS discovery, local pairing, and WebRTC media.

## Components
1. Receiver UI: start/stop, receiver name, pairing code, connection approval.
2. Capability probe: Android/API/OEM and network capability reporting.
3. Discovery: Android NSD/mDNS for UDR senders; optional Wi-Fi P2P adapter later.
4. Pairing/signaling: short-lived code and authenticated local signaling.
5. Media receiver: WebRTC audio/video, H.264 hardware decode, Surface rendering.
6. Sender clients: Android MediaProjection sender and browser/desktop sender.
7. Security: explicit approval, short-lived credentials, LAN-only default.

Use WebRTC for media and NSD/mDNS for discovery. Do not invent a custom UDP video protocol.

Do not claim a regular APK can universally become a Miracast Sink. Do not use Accessibility or Shizuku to bypass platform signature permissions.
