# Security Baseline

- Receiver starts only after explicit user action.
- Pairing code is generated with SecureRandom, expires after five minutes, and is accepted only once.
- Failed pairing attempts are limited to five per remote IP per rolling one-minute window.
- A used or expired code requires restarting the receiver to generate a new one.
- The current M1.1 HTTP endpoint is an early LAN-only prototype. It does not yet provide TLS, receiver-side user approval, a persistent authenticated session, or media transport. Do not expose its port outside a trusted local network.
- Receiver-side approval must be implemented before accepting media sessions.
- Encrypt media using WebRTC DTLS-SRTP.
- Stop sockets and release codecs on disconnect.
- Accessibility permission is not needed to receive video.
- Sender screen capture must use Android MediaProjection system consent.
