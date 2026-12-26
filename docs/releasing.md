# リリース

JDK 27以降とAndroid SDK 37.2を用意し、`./gradlew :app:testDebugUnitTest :app:assembleRelease :app:lintRelease :app:spotlessCheck`を実行します。

`preBuild` は毎回 `verifyScopeSafety` を実行します。既知の非互換パッケージ、`../.workspace` と `-PscopeApkDir=<ディレクトリ>` 内の APK、接続済み実機の現ユーザーにインストールされたベース・分割 APK を確認します。実機では利用可能な場合に `su -c` を使い、ZIP の目録を読み取ります。Pairip または LSPatch が見つかった対象は Vector のスコープから除外してください。Vector の注入時点で停止するアプリは、モジュールの実行時判定まで到達しない場合があります。

実機検査を必須にするには `./gradlew :app:verifyScopeSafety -PrequireDeviceScopeCheck=true` を実行します。通常は実機に接続できなくても警告のみで続行します。`-PskipDeviceScopeCheck=true` で実機検査だけを省略できます。

配布用PKCS12鍵は非公開の`.signing/release.keystore`、パスワードは`.signing/password`、aliasは`appbatterytools-release`です。同じ鍵を継続し、新しく作り直しません。アプリ別バックアップはDocumentsとWindows Bドライブの指定された非公開署名鍵フォルダに保存します。

変更をコミットした後に`python3 tools/package_release.py --source-ref HEAD`を実行します。署名済みrelease APK、同一コミットのソースZIP、署名検証結果、release-metadata.json、SHA256SUMSをGitHubの安定版Releaseへ添付します。タグは移動しません。debug APK・署名なしAPK・第三者APK・秘密情報は配布しません。

パッケージ・SDK・署名・16KB整列・API 102のBinder provider・ライセンス一覧・検証用Activityの不在を検証します。このアプリ自身のサービスやForeground Service権限が追加された場合も配布を止めます。CI artifactへAPKをアップロードしません。
