# Mac release signing

Production builds retain the bundle identifier `local.current.CableMonitor` and the self-signed certificate in `release.crt`. The designated requirement binds both. Keep the original certificate and matching private key for all updates. Renewing or replacing the certificate changes that requirement. No change to the system trust store is needed for the packaging steps.

The signing machine needs OpenSSL 3, Python 3, zip and rcodesign 0.29.0. Set `SIGN` to the rcodesign executable if necessary. Set `CUKTECH_SIGNING_DIR` to the private directory containing `encrypted.key` (encrypted PEM) and `password` (one line). It defaults to `mac-release-private` beside the checkout. Restrict access to the release owner. Keep a separate secure backup of the original private key and its passphrase. Neither belongs in Git or a release. If the identity is unavailable, restore it before releasing.

1. For native builds use `bash macos/build.sh --release`. Ordinary Xcode runs and local development builds remain locally signed. For a staged cross-build, use `bash macos/signing/package.sh /path/to/Cuktech.app /path/to/Cuktech-VERSION-macOS-arm64.zip`. Supply a fresh output path.
2. Run `python3 macos/signing/verify.py ARCHIVE VERSION` with the numeric version. The verifier checks the pinned CMS signer, designated requirement, app metadata, executable pages, entitlements and resources. On Mac also run `codesign --verify --strict --verbose=2 Cuktech.app` and `codesign -dr - Cuktech.app`.
3. Tag the source commit `vVERSION`. Push a single staging commit based on it to `mac-signed-vVERSION-upload` containing the signed ZIP, SHA256SUMS and release.md. The Mac release workflow verifies the tag, signer and archive before publishing. It downloads and compares the published file. Remove the staging branch after verification.

For an upgrade test, authorize the verified release with **Always Allow** when prompted. Replace it with a second release signed by the same identity and run **Sync now**. Confirm Keychain allows access while the login keychain is unlocked. Self-signing does not provide Apple notarization.
