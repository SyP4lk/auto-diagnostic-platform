# AutoDiag 0.4.0-alpha1

Tester-first Android diagnostic platform alpha.

The app is moving from a single Bluetooth ELM proof-of-concept to a transport-independent diagnostic platform:

- Bluetooth Classic ELM
- Wi-Fi TCP ELM
- USB Serial ELM
- protocol troubleshooting
- Vehicle Packages
- future professional VCI connectors
- AI diagnostic / communication agent architecture

For testers the intended flow is intentionally simple:

**connect → record → stop → export ZIP**.

See:

- `docs/BUILD_APK.md`
- `docs/TESTER_GUIDE_0.4.md`
- `docs/RELEASE_0.4.0-alpha1.md`

This alpha performs read-oriented diagnostics only.
