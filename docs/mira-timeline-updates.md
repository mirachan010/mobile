# mycroblog Append for Mira Android releases

mycroblog Append for Mira (formerly Mira Timeline) is an unofficial Android client fork of [mycroblog/mobile](https://github.com/mycroblog/mobile).
The original project is Apache-2.0 licensed; see the original README and LICENSE for artwork attribution.
The modified launcher mark and app identity distinguish this client from the official app.

The `mira-timeline` branch triggers the Mira Timeline Android release workflow. It runs tests, builds an unsigned
APK and signs it in a fresh job on a standard GitHub-hosted Ubuntu runner. No pull request workflows run the
signer. It checks the package ID, numeric version and the expected public signing certificate before publishing
a unique GitHub release. The signed APK is public, but the signing key and its password are never committed,
published, or stored in build artifacts. They are GitHub Actions encrypted environment secrets in `mira-release`,
with deployment restricted to `mira-timeline`.

The application's update checker does not send account data to GitHub. It checks the fixed release metadata URL
on startup (at most twice daily) or in Settings > About, compares the numeric version, and prompts before any
download. It verifies the download's SHA-256, exact app ID, newer version, and same signing certificate and
hands only that verified APK to Android's installer. Android requires the user to confirm installation.

A first manually installed update-capable version is required. No Play Store or paid runner is required.
