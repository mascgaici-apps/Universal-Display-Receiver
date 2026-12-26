# Universal Display Receiver (UDR)

Independent Android wireless-display receiver project.

- Minimum Android: 11 (API 30)
- Ordinary APK; no root, bootloader unlock, or firmware modification
- Current milestone: M1 LAN discovery and pairing foundation

## Compatibility boundary

A normal third-party APK cannot universally register itself as a system Miracast/Wi-Fi Display Sink on stock Android devices. Accessibility permission does not grant this capability.

UDR uses two paths:
1. Native/system discovery where OEM firmware exposes a supported receiver path.
2. Companion sender path using local-network discovery, pairing, and WebRTC media transport.

The companion path is the dependable product path. Samsung Smart View, Huawei Wireless Projection, and Windows Win+K compatibility must be tested per device and cannot be promised universally.

## Milestones

- M0: Android project skeleton and receiver lifecycle
- M1: NSD/mDNS advertisement, local HTTP info endpoint, pairing-code handshake
- M2: WebRTC receiver and H.264 rendering
- M3: Android companion sender
- M4: browser/Windows sender
- M5: native Miracast Sink feasibility research
- M6: compatibility, performance, and security hardening

Open in Android Studio and sync Gradle. Build the app debug variant.
