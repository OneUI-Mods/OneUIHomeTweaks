# 開発者向けガイド

0.17.0からapplication ID、Javaパッケージ、provider authority、ログタグ、プロセス間通信の識別名をOne UI Home Tweaksへ統一した。配布署名鍵は継続する。旧パッケージとの互換providerや別名は設けず、既存設定は[移行手順](package-migration.md)で引き継ぐ。Android 16・17のフック契約は別々に維持する。

利用者向けの機能説明・導入手順は[README](../README.md)を参照してください。

## ビルド

JDK 27とAndroid SDK 37を用意し、Android Studioでプロジェクトを開きます。チェックアウト先のフォルダ名には依存しません。

```sh
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
```

Gradle Wrapperを同梱しています。独自コードのパッケージ名とapplication IDは `net.ryuya_dev.oneuihometweaks` です。

モジュールは`io.github.libxposed:api:102.0.0`をcompile-onlyで使用します。エントリ、固定スコープ、API要件は`app/src/main/resources/META-INF/xposed/`で登録し、legacy API 82のjarや`assets/xposed_init`は使用しません。

## 配布APKの署名

配布にはdebug鍵を使わず、専用のrelease鍵を継続して使います。鍵がない通常のビルド・CIは `app/build/outputs/apk/release/app-release-unsigned.apk` を生成します。これは未署名の検証成果物で、そのままインストールする配布APKではありません。

署名してビルドする場合は、リポジトリの外に次の内容のpropertiesファイルを用意します。

```properties
storeFile=/absolute/path/to/release.jks
storePassword=YOUR_PRIVATE_STORE_PASSWORD
keyAlias=YOUR_KEY_ALIAS
keyPassword=YOUR_PRIVATE_KEY_PASSWORD
```

```sh
export ONEUI_SIGNING_PROPERTIES=/absolute/path/to/private-signing.properties
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
```

署名済みAPKは `app/build/outputs/apk/release/app-release.apk` です。`debuggable=false`、コードの難読化は無効です。外部フック・reflectionで使う名前を保持する必要があるため、releaseビルドでも無条件に難読化しません。

署名鍵とパスワードはGitに追加しないでください。鍵と設定ファイルはリポジトリ外で読み書きを本人だけに制限し、安全にバックアップしてください。GitHubへ鍵をアップロードする自動設定は行っていません。

配布鍵の証明書SHA-256：`7938e1850451b95c45c8f138a768c9da7c5d9db7fb61a883ac8dc724077ddb03`。

初期debug版とrelease版は署名が異なるため、debug版を削除してから移行する必要があります。以後は同じrelease鍵なら通常の上書き更新が可能です。

## 実装の方針

- 壁紙の標準 `WallpaperColors` と色変更通知を使用し、One UI Homeの既存の文字色決定処理へ補います。
- `WallpaperColors.getColorHints()` のグローバルな書き換えはしません。
- ライブ壁紙かどうかは `WallpaperInfo` で判定し、壁紙アプリのパッケージ名・private設定・描画実装には依存しません。
- Home UpはLauncher内に動的ロードされたクラスを扱います。壁紙アプリやHome Up本体のプロセスには適用しません。
- クラス構造・シグネチャ・実際のDEX呼び出し関係を検証し、互換性を確認できない機能は停止します。難読化された名前だけに依存する探索は避けます。
- 色、壁紙、ページ、設定のイベントを使用し、定期ポーリングは行いません。
- システムパーティション、root実装、壁紙画像は変更しません。ホーム配置の保存は利用者が専用操作で確認した場合だけ行います。アプリや移行スクリプトが端末を自動再起動することはありません。初回導入・パッケージ移行でsystem_server側の変更を読み込む場合は、利用者が最後にシステムを起動し直します。

## 調査・検証資料

- [OS更新前の実機情報・APKハッシュ・標準／Sem色情報の経路](device-baseline-2026-10-15.md)
- [対象クラス・フックの根拠・互換性方針](hooks.md)
- [実機確認記録・検証手順・切り戻し](testing.md)
- [変更履歴](../CHANGELOG.md)

実機で未確認の項目は検証資料に残し、フック登録やログ出力の確認と、画面上の動作確認を区別します。Android 17 / One UI 9はSM-S948Q / BZI9の専用処理を使用します。クイックパネルの構造・実機結果は[技術記録](quick-panel.md)を参照してください。

## ログと調査ツール

```sh
adb logcat -s OneUIHomeTweaks:I '*:S'
```

`tools/WallpaperProbe.kt` は端末の標準／Samsung壁紙APIを読み取り確認する調査用ソース、`tools/DexReferences.java` は取得済みAPK内の実際の参照を調べるデスクトップ用ソースです。

端末のAPK、逆コンパイルしたソース、壁紙画像、個人ログ、端末識別子はリポジトリやリリースへ含めません。ローカルの調査成果物は `.gitignore` の対象です。

## 依存ライブラリとライセンス

`third_party/components.tsv` と実際の依存関係に差分がある場合はビルドを停止します。依存の追加・更新時は、推移的依存も含めて一覧・ライセンス原文・通知を確認してください。ビルド時に本アプリのMIT Licenseと依存のライセンス表示をアプリ用assetsに生成します。

## 公開前の確認

単体テスト・Lint・APKビルド・CIの結果に加え、変更したフックの実機動作を確認します。APKのSHA-256、署名の扱い、確認した環境、未確認の項目をリリースノートに記載します。Samsungの非公開実装を配布物へ含めないでください。

## 場所別配色

`HomeLabelBridge`がホームラベルの実位置と現在の壁紙Surfaceを対応付け、`LocalContrast`で領域別の黒・白を選びます。詳細と制約は[フック経路](hooks.md#ホームラベルの場所別自動配色070)と[検証手順](testing.md)を参照してください。場所別配色は設定値4で、従来の0〜3の意味は維持しています。ステータスバー色の上書きは0.7.0から無効です。

## DIY Homeのグリッド整列

対象メソッド、座標の扱い、編集時の吸着と実機検証の範囲は[DIY Homeの技術記録](diy-home-grid.md)を参照してください。SamsungのAPK・逆コンパイル結果・ホームDB・壁紙画像は私用の調査資料で、公開ソースや配布APKには含めません。

- [履歴の連続アニメーション・ライブ描画の技術記録](recents-motion.md)


## 履歴のライブ描画

0.11.0で縦向き固定と独自の回転・遷移補正を削除しました。方向要求のフック、共通viewportの再描画・insets補完・spring・handoff barrierは登録しません。縦・横とも標準遷移の終了要求後にライブ描画を開始し、実測したウィンドウの寸法・回転・ネイティブplayerのbasisを検証して配置します。画面の向きを要求・変更しません。

`-PrecentsLiveTrace=true`は残したライブ描画の調査用フラグです。通常はfalseで、詳細なカード情報を出しません。旧`recentsMotionTrace`フラグと遷移の測定器は削除しました。公開APKは追加のGradleプロパティなしでビルドしてください。

残した機能の実装は[継続描画の技術記録](recents-live.md)を参照してください。過去の対象メソッド、試作、実機記録は[履歴の技術記録](recents-motion.md)に残しています。0.10系の調査は現行機能の説明ではありません。OS・Launcher・Home Up更新時は残した機能を再検証してください。

## 履歴のフォーカス通知（0.12.0検証版）

[共通バックエンドの設計と検証記録](recents-focus.md)を参照。`system`スコープを追加し、`onSystemServerStarting`で読み込む。通常のホストとは異なり起動時は無効で、手動有効化が必要。対象アプリを追加する方式は撤回した。ゲームの処理や音声の直接フックは行わない。

## ドキュメント一覧

- [署名・配布手順](releasing.md)
- [試験記録](testing.md)
- [Android 16の互換性](compatibility/android16.md)
- [Android 17の互換性](compatibility/android17.md)

## 開発者向け倍率入力（0.18.0）

Settingsの追加スコープと実装・試験範囲は[倍率入力の技術記録](developer-animation-scales.md)を参照。Android 17の専用契約として登録し、未検証のAndroid 16へ流用しない。既存のAndroid 16用フック契約は変更しない。

## Home layout stabilization

See [repair contracts and diagnostic schema](home-layout-diagnostics.md). Keep native geometry and saved user scale distinct, and never restore a guessed coordinate from logs.

- [Kotlin移行の設計と検証範囲](kotlin-migration.md)

- [探索・保存・更新時の互換性](dexkit-compatibility.md)

## DexKit プロファイルの更新

原本は `app/src/dexkit/oneui-dexkit-profiles.json` にあります。原本を変更したときは、リポジトリ直下で `python3 tools/compact_dexkit.py` を実行し、`app/src/main/resources/dexkit/` の分割ファイルを更新します。表示された原本の SHA-256 を `app/build.gradle.kts` の `verifyDexKitProfiles` に、出力の SHA-256 を `DexKitConfig.PROFILE_HASH` に反映します。

通常のビルドでは分割済みのファイルを使い、JVM 上で原本と出力のハッシュを検証します。出力はリソースの相対パス順に、UTF-8 のパス、ゼロバイト一つ、ファイル本体を連結して計算します。`DexKitProfilesTest` は原本と復元後の照合データを定義順に比較します。定義を追加・削除した場合は件数と対応する SDK・パッケージも確認してください。

## CPU・メモリ効率

[変更内容と検証範囲](efficiency.md)を参照してください。

## かこって検索の履歴除外

`CircleSearchRecents`はホームプロセス内の履歴取得結果だけを絞り込みます。Googleのパッケージと、タスクの起点となるcontextual-search専用Activityまたは起動actionが一致したものだけが対象です。最前面のActivity名・表示ラベル・Googleのパッケージ名だけでは判定しません。検索専用タスクを終了・削除せず、通常のGoogleやレンズを除外しません。複数アプリを含むグループもそのまま返します。

Android 16の従来のTaskリストと、SamsungのShellグループ取得を独立に扱います。後者の実装名は固定せず、既存のモジュール内部DexKitキャッシュを使い、Binderのdescriptorと履歴取得ログの両方が一意に一致した実装だけを使います。探索は初回・対象またはモジュールの更新後だけで、コールバック内では探索しません。見つからない経路は未対応として記録し、他機能は続行します。

初回反映はOne UIホームのプロセス再読み込みのみ。対象Googleアプリ、SystemUI、system_serverへの追加フックやスコープ変更はありません。ON/OFFは既存の設定通知で追従します。

[Build environment / ビルド環境](build-environment.md)

## 解除アニメーションの実装差し替え

対応するGalaxyで、One UIホームとSystemUIが読み込む解除アニメーションの実装は `app/src/main/java/net/ryuya_dev/oneuihometweaks/unlocklogic/SignedUnlockLogic.kt` にあります。補助クラスを追加するときも同じ `unlocklogic` 名前空間に入れてください。

1. One UIホームとSystemUIが、Vector の libxposed API 102 に対応した版を一度読み込んでいることを確認します。
2. 実装を編集し、`versionCode` を上げ、既存の配布鍵で署名した release APK を上書きします。Vector が `onHotReloading` で旧世代を終了し、`onHotReloaded` で実行中のプロセスへ再接続します。
3. `adb logcat -s OneUIHomeTweaks:I` で対象ごとに `ONEUI_MODS_HOT_RELOAD` の版番号と PID を確認します。更新前と同じ PID で新しい版が読み込まれたら、次回の解除で動作を確認します。

アニメーションやホーム操作の途中で更新が見送られた場合は、操作が終わってから再試行します。初めて対応版を入れた場合は、対象プロセスを再起動してから確認してください。

### SystemUI の実行中コードを更新

0.21.81以降、SystemUI向けのフック更新はVectorのlibxposed API 102を使います。最初に対応版をSystemUIが読み込んだあと、同じ署名でversionCodeを上げたAPKを上書きすると、Vectorが動作中のSystemUIへ新しいコードを読み込みます。設定画面の「SystemUIのフックをホット更新」からも更新を再試行できます。

`onHotReloading` は実行中のコールバックが退く段階で、監視・タイマー・描画資源を片付けます。先に参照していたSystemUIのオブジェクトは弱参照で、検証済みのDexKit証拠はシリアライズした形で引き継ぎます。対応版が見送った更新は、処理が落ち着いてから再要求できます。

`onHotReloaded` では起動用イベントを再実行せず、実行中のSystemUIへ `SignedSystemUiHooks` から再接続します。実際にフックを再登録したときに `ONEUI_MODS_HOT_RELOAD` とパッケージ・versionCode・PIDが記録されます。0.21.80の実行中に旧ローダーが出す `SYSTEMUI_CODE_RELOADED` は、API 102の動作確認には使いません。

One UIホーム、SystemUI、壁紙のプレビュー、履歴フォーカスを管理するsystem_serverに対応しています。0.21.279以降、設定アプリのフックはGalaxy Settings Toolsに移りました。各プロセスが対応版を一度読み込んだあとにホット更新できます。ホーム操作中や履歴のフォーカスを処理している間は、処理が完了するまで更新を見送ります。
