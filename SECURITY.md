# Security policy

## Reporting a vulnerability

Please do not open a public issue for security vulnerabilities. Report them privately to
**headunit@andrerinas.com** (the same contact as in `PRIVACY.md`).

Include, as far as you can:

- the app version (Settings shows the build's git SHA) and Android version,
- the head unit model (vendor ROMs differ a lot),
- steps to reproduce and the impact you observed.

Reports are handled on a best-effort basis by the maintainer. Please give a reasonable window
for a fix before disclosing details publicly.

## Notes for reporters

- Settings backups shared through the share sheet are redacted (no Wi-Fi passphrases or
  paired-device identifiers), but raw log captures can still contain MAC addresses, SSIDs and
  IP addresses — review a capture before posting it anywhere public.
- Android Auto / CarPlay sessions require the shared protocol credentials the Android Auto
  protocol itself uses; impersonation resistance there is a protocol property, not something a
  head unit app can fix on its own (see the `PackagedPrivateKey` note in `app/build.gradle.kts`).
