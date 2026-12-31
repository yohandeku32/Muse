# Muse offline signing

Starting with 0.4.0 use the original private PKCS12 keystore, alias muse. Store the password separately. Never generate a new certificate for an update. Never commit the keystore or password. Android release certificate SHA-256 is d100f65a6945893131a917cabb64d6c8b65ee5e0abdc629d37d19b249b0e5acb.

Build with gradle :app:assembleRelease and validate the embedded profile and player gestures using the performance workflow. Retrieve unsigned.apk from the tested run and compare its SHA-256 with the build log. Sign locally with the Android SDK, entering the password interactively.

    apksigner sign --ks /private/path/Muse-release.p12 --ks-key-alias muse --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --out signed.apk unsigned.apk
    apksigner verify --verbose --print-certs signed.apk

Publish the original signed APK and checksum. For v0.4.0 the CI workflow restores these exact bytes from the unsigned artifact and public binary differences, verifies both hashes, package metadata and the pinned certificate, then verifies the downloaded release. The workflow requires the original CI artifact until published. After artifact expiry use the signed APK on GitHub Releases.

Run :perf:connectedDebugAndroidTest against an installed release with media permission and local music on a physical Android device for timing. The benchmark harness runs separately from the non-debuggable app.
