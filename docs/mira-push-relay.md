# mycroblog Append for Mira push relay
The Android fork uses the FCM-only deployment at https://mira-timeline-push.mirachan010.workers.dev, not upstream's relay.
- Keep upstream wrangler.jsonc, deploy scripts, and APNs settings untouched.
- The separate wrangler.mira.jsonc binds a dedicated D1 database and registration-rate limiter, uses the upstream VAPID verification, and prunes stale device registrations.
- Worker runs on the Workers Free plan; Firebase Spark Cloud Messaging is free. Never upgrade billing automatically.
- The FCM_SERVICE_ACCOUNT secret belongs only to the Worker. It is limited to the Mira Timeline project's Firebase Cloud Messaging API. Never put it in Git, GitHub Actions, an APK, or logs.
- GitHub Actions receives only the Firebase Android client configuration via MIRA_FIREBASE_LOCAL_XML; these public client identifiers are bundled in the APK. The ready signing job remains isolated.
- Run the upstream relay unit tests and deploy dry-run before any relay updates. If upstream changes relay code, review and update this deployment explicitly. Never deploy the upstream production worker.

## 通知データの取り扱い
mycroblog Append for Mira Android版（旧Mira Timeline）は、公式mycroblogとは別に通知中継を運用します。SNSのパスワードやアクセストークンを通知中継へ送る設計ではありません。通知を許可すると、Google Firebase Cloud MessagingとCloudflareの中継を利用します。通知の本文はWeb Pushで暗号化され、スマホで復号します。
中継のデータベースには配信先のFCM登録トークン、不透明な登録ID、管理用秘密情報のハッシュ、配信元サーバーのVAPID公開鍵、登録時刻・配信時刻・終了時刻、最後の送信元識別情報を保存します。通知本文はデータベースに保存しません。通知を無効にするかログアウトすると、接続可能な時点で購読を解除します。無効な配信先は終了後30日、配信元の鍵が未登録のものは1日で削除する定期処理を備えています。
GoogleによるFirebaseインストール識別子等の処理については [Firebaseのプライバシー情報](https://firebase.google.com/support/privacy?hl=ja) を確認してください。[Cloudflareのプライバシー情報](https://www.cloudflare.com/privacypolicy/) も適用されます。Google Analyticsは設定していません。
