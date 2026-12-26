# Universal Display Receiver (UDR)

Independent Android wireless-display receiver project.

- Minimum Android: 11 (API 30)
- Ordinary APK; no root, bootloader unlock, or firmware modification
- Current milestone: 0.2.2 receiver-side approval and short-lived pairing credential

## Compatibility boundary

A normal third-party APK cannot universally register itself as a system Miracast/Wi-Fi Display Sink on stock Android devices. Accessibility permission does not grant this capability.

UDR uses two paths:
1. Native/system discovery where OEM firmware exposes a supported receiver path.
2. Companion sender path using local-network discovery, pairing, and WebRTC media transport.

The companion path is the dependable product path. Samsung Smart View, Huawei Wireless Projection, and Windows Win+K compatibility must be tested per device and cannot be promised universally.

## 0.2.2 pairing flow

1. Receiver advertises _udr._tcp. over NSD/mDNS.
2. Sender submits the six-digit code (five-minute lifetime, one use).
3. Receiver displays the sender device name and source IP.
4. User explicitly approves or rejects the request within two minutes.
5. Approved sender can poll for a random 256-bit credential, valid for ten minutes.

The credential is not yet connected to a media endpoint. No video reception or sender application is included yet. The prototype signaling endpoint uses plain HTTP and should only be used on a trusted private LAN.

## Milestones

- M0: Android project skeleton and receiver lifecycle
- M1: NSD/mDNS advertisement and local device-info endpoint
- M1.1: one-time expiring code and attempt limiting
- M2: receiver approval and short-lived session credential (current)
- M2.1: authenticated signaling over TLS and WebRTC receiver/H.264 rendering
- M3: Android companion sender
- M4: browser/Windows sender
- M5: native Miracast Sink feasibility research
- M6: compatibility, performance, and security hardening

Open in Android Studio and sync Gradle. Build the app debug variant.
