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

## バージョン表記

本家のAndroidの公開バージョン `x.y.z` に、独自版の番号 `m.n` を付けた
`x.y.z+m.n` を使用します。これまでの独自版1.2.nは、本家1.0.0を基にした
`1.0.0+2.n` として整理します。新しいAPKはこの表記をversionNameにも反映します。

内部の更新用versionCodeは従来どおり独立した整数（1000 + CIの通し番号）。
タグ、APK名・URL、署名、アプリIDは維持するため、表示名が変わっても旧版から更新できます。
本家の配布用versionCode（BETA_BUILD_NUMBER）とは別管理です。
親のversionNameはAndroidのbuild.gradle.ktsのリテラルを使い、本家が更新した時は
同期時に確認し、独自番号の扱いは次の方針を決定するまで継続します。

過去の版の対応は[バージョン対応表](mira-version-history.md)を参照してください。
過去APKの埋め込みversionNameは当時のままです。タグやAPKを再生成しません。
