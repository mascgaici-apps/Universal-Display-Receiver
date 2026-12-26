# Security Baseline

- Receiver starts only after explicit user action.
- Pairing code is generated with SecureRandom, expires after five minutes, and is accepted only once.
- Failed pairing attempts are limited to five per remote IP per rolling one-minute window.
- A used or expired code requires restarting the receiver to generate a new one.
- A valid pairing code creates a pending request; the receiver user must explicitly approve it.
- Pending approval expires after two minutes.
- Approval issues a random 256-bit session credential with a ten-minute lifetime. The sender retrieves it by polling with its request ID from the same source IP.
- The current prototype uses plain HTTP on the local network. It is not production-secure against an attacker able to observe or manipulate LAN traffic. Use only on a trusted private network until TLS signaling is added.
- The session credential is not yet accepted by a media endpoint; this milestone does not establish a video session.
- Encrypt media using WebRTC DTLS-SRTP.
- Stop sockets and release codecs on disconnect.
- Accessibility permission is not needed to receive video.
- Sender screen capture must use Android MediaProjection system consent.
