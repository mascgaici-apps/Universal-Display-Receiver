# Security Baseline

- Receiver starts only after explicit user action.
- Pairing uses a short-lived random code.
- Receiver-side approval must be implemented before accepting media sessions.
- Bind signaling to the local network; do not expose it to the public internet by default.
- Encrypt media using WebRTC DTLS-SRTP.
- Stop sockets and release codecs on disconnect.
- Accessibility permission is not needed to receive video.
- Sender screen capture must use Android MediaProjection system consent.
