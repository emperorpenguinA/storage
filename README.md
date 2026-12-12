# MementoStorage

Memento Database のような、自分でスキーマを設計できるデータベース管理アプリ。
Kotlin Multiplatform + Compose Multiplatform で **Android アプリと Web アプリを同じ UI コードで**提供し、
**Google Drive** を介してスマホと Web のデータを自動で同期できます。

## 目次

- [できること](#できること)
- [技術構成](#技術構成)
- [データモデル](#データモデル)
- [画面構成](#画面構成)
- [Google Drive 同期の仕組み](#google-drive-同期の仕組み)
- [セットアップして動かす](#セットアップして動かす)
- [Google Drive 連携のセットアップ](#google-drive-連携のセットアップ)
- [この環境で検証できたこと・できなかったこと](#この環境で検証できたことできなかったこと)
- [既知の制約](#既知の制約)
- [今後の拡張候補](#今後の拡張候補)

## できること

- 「ライブラリ」（= テーブル）を自由に作成し、テキスト・長文・数値・日付・チェックボックス・選択肢・リンク・写真・金額の
  9種類のフィールドでスキーマを設計（金額フィールドは選択肢と同様に単位（円・ドルなど）をカンマ区切りで設定可能）。
  項目は上下ボタンで並べ替え可能
- ライブラリごとにレコード（行）を追加・編集・削除・検索（現状は全フィールドを対象にした部分一致検索）
- ライブラリ一覧・レコード一覧は並び替え可能。名前順・更新日時順・作成日時順に加えて、
  レコード一覧ではライブラリの各項目の値でも並び替え可能（数値・金額は数値として、選択肢は
  設定した選択肢の並び順で比較）。並び替えボタン横の矢印アイコンで昇順・降順をいつでも
  切り替えられる
- レコード一覧で写真サムネイルを長押しすると、その場で写真を拡大表示（タップは従来通り
  レコードの編集画面を開く）
- 項目・レコード・ライブラリの削除はいずれも確認ダイアログを経由（誤操作防止）
- Android ではスマホ本体の戻るボタン／戻るジェスチャーでも前の画面に戻れる（各画面の左上の
  矢印と同じ動作で、編集画面では保存してから戻る。一覧のトップ画面ではアプリを閉じる）
- Google アカウントでログインすると、Drive 上の `ストレージ` フォルダを介してスマホと Web の
  データを自動で同期（起動時・編集画面を閉じたとき・5分ごと。設定画面の「今すぐ同期」でも可）。
  レコード単位で新しい方の変更を採用するため、別々のレコードを両方で編集しても両方残り、
  削除も相手側に反映される
- 写真は元画像に加えて小さなサムネイル（最長辺480px の JPEG）も Drive に保存し、一覧では
  サムネイルだけを読み込む（元画像は拡大表示したときだけ読み込む）
- Android・Web のどちらでも同一の Compose UI コードで動作（画面の見た目・操作感は共通）

## 技術構成

```
storage/
├── build.gradle.kts, settings.gradle.kts, gradle/libs.versions.toml
│                    … ルートのビルド設定・バージョンカタログ
├── shared/          … ドメインモデル・DB・Google Drive 連携などの共通ロジック（UI非依存）
│   └── src/
│       ├── commonMain  … Library/Entry/Field などのモデル、リポジトリ interface、
│       │                 DriveApiClient、SyncService、AppDataSnapshot（バックアップ用JSON形式）
│       ├── androidMain … SQLDelight (SQLite) によるリポジトリ実装。.sq スキーマファイルもここ
│       └── wasmJsMain  … localStorage 上の JSON ドキュメントによるリポジトリ実装
│                         （下記「Web側の設計について」参照）
└── composeApp/      … Compose Multiplatform の UI（画面はすべて commonMain で共有）
    └── src/
        ├── commonMain  … 画面（screens/）・DynamicFieldInput・AppContainer（DI）・
        │                 GoogleAuthClient interface・単純なバックスタック方式のナビゲーション
        ├── androidMain … MainActivity、AndroidManifest.xml、
        │                 Google Authorization API を使った GoogleAuthClient 実装
        └── wasmJsMain  … main()/index.html、kotlinx-browser を使ったブラウザ版
                          Google Identity Services を使ったログイン実装、ファイル選択(FileReader)実装
```

主なライブラリ・バージョン:

| 項目 | バージョン / 選定理由 |
|---|---|
| Kotlin | 2.1.0 |
| Compose Multiplatform | 1.7.3（Android と Web を同じ UI コードで書くための中核） |
| Android Gradle Plugin | 8.7.3 |
| SQLDelight | 2.0.2（Android のローカル DB。SQLite dialect は 3.38 を明示指定） |
| Ktor Client | 3.0.3（`ktor-client-js` が wasmJs をサポートするのが 3.x 系のため。2.3.x は js ターゲットのみ） |
| kotlinx.serialization / coroutines / datetime | JSON・非同期処理・時刻取得 |
| kotlinx-browser | wasmJs から `localStorage` / `window.location` などの DOM API を叩くための公式ライブラリ |
| play-services-auth | Android での Google Drive アクセス権取得（Authorization API） |

設計上の主な判断:

- ローカル DB: Android は **SQLDelight**（SQLite）。Web は **localStorage への JSON 保存**（後述）
- Google Drive: `drive.file` スコープの REST API を **Ktor** で直接呼び出し（`shared/.../drive/DriveApiClient.kt`）。
  Google 公式の Drive SDK（`google-api-services-drive` など）は依存関係が重く、必要な操作
  （フォルダ作成・アップロード・ダウンロード・検索・削除）だけなら REST を直叩きする方がシンプルなため採用
- 画面遷移は `navigation-compose` を使わず、`composeApp/.../ui/App.kt` の
  `List<Screen>` を使った単純なバックスタックで実装（画面数が少ないため）
- DI（依存性注入）はライブラリを使わず、`AppContainer`（`composeApp/.../di/AppContainer.kt`）という
  1つのクラスに必要なオブジェクトをまとめ、`@Composable expect fun rememberAppContainer()` で
  プラットフォームごとに組み立てる方式

### Web 側の設計について

Web (`wasmJs`) では SQLDelight を使わず、データベース全体を1つの JSON ドキュメントとして
`localStorage` に保存しています（`shared/.../data/local/WasmJsLocalStore.kt`）。
SQLDelight のブラウザ用ドライバ（sql.js / Web Worker 版 SQLite）はまだ変化が速く、
Kotlin/Wasm との組み合わせでの検証が難しかったため、個人用データベースアプリの規模なら十分な
シンプルで壊れにくい方式を選んでいます。

具体的には `AppDataSnapshot`（`shared/.../data/snapshot/AppDataSnapshot.kt`）という
シリアライズ可能な1つのデータクラスに全ライブラリ・全レコードを保持し、`WasmJsLocalStore` が
`MutableStateFlow<AppDataSnapshot>` として持ちながら変更のたびに `localStorage` へ書き戻します。
この同じ `AppDataSnapshot` 型は Google Drive へのバックアップ（`backup.json`）にもそのまま使われています。

Web で選択・ダウンロードした写真のバイト列は `WasmJsAttachmentFileStore` が IndexedDB
（base64 文字列として1レコード1キーで格納）に保存しており、ページを再読み込みしても失われません。
以前は名前の通りメモリ上の `Map` にのみ保持していたため、Drive から復元した写真は再読み込みのたびに
毎回 Drive から再ダウンロードし直しになっていました（下記の既知バグ一覧を参照）。

## データモデル

`shared/src/commonMain/kotlin/com/mementostorage/app/domain/model/` にあるドメインモデルです。

- **`Library`**: 1つのライブラリ（テーブル）。`id`・`name`・`description`・`iconKey` と、
  スキーマを表す `fields: List<LibraryField>` を持つ
- **`LibraryField`**: ライブラリの1カラム。`type: FieldType`（`TEXT` / `LONG_TEXT` / `NUMBER` /
  `DATE` / `BOOLEAN` / `CHOICE` / `LINK` / `PHOTO` / `CURRENCY`）、並び順を表す `position`、
  `isRequired`、`CHOICE`/`CURRENCY` 用のリスト `options`（`CURRENCY` の場合は選べる単位の一覧）を持つ。
  `CURRENCY` の値は `Entry.values` の1文字列に `"金額|単位"` の形式で両方をまとめて保持する
- **`Entry`**: 1件のレコード。`values: Map<String, String>`（キーは `LibraryField.id`）に
  実際の入力値を保持する。値の形式はフィールド種別によって異なり、`BOOLEAN` は `"true"/"false"`、
  `PHOTO` は後述の `EntryAttachment.id` を文字列として格納する
- **`EntryAttachment`**: `PHOTO` フィールドに添付された1ファイル。ローカルの参照キー
  （Android は実ファイルパス、Web は IndexedDB のキー）である `localPath`、Drive アップロード後の
  `driveFileId`、同期状態を表す `syncState`（`PENDING` / `SYNCED` / `FAILED`）、サムネイル画像の
  `thumbnailDriveFileId` を持つ
- **`Tombstone`**: 削除したライブラリ／レコードの記録（種類・ID・削除日時）。同期時に相手側の
  コピーから削除済みのデータが復活しないようにするために使う
- **`DriveAccountSettings`**: 接続中の Google アカウントのメールアドレス、Drive 上のアプリ用
  フォルダ ID、最終同期日時を保持する設定値

レコードの値をスキーマレスな `Map<String, String>` として持つ設計により、ライブラリのフィールド構成
（追加・削除・並び替え）を後から自由に変更でき、SQLDelight 側では `Entry.valuesJson` という
1つの TEXT カラムに JSON としてシリアライズして保存しています（正規化した列にはしていません）。

## 画面構成

`composeApp/src/commonMain/kotlin/com/mementostorage/app/ui/` 配下。画面遷移は
`App.kt` が `Screen`（`sealed interface`）のバックスタックを保持することで実現しています。

| 画面 | ファイル | 内容 |
|---|---|---|
| ライブラリ一覧 | `screens/LibraryListScreen.kt` | 全ライブラリを一覧表示。＋ボタンで新規作成、歯車アイコンでスキーマ編集、設定画面への導線 |
| ライブラリ編集 | `screens/LibraryEditorScreen.kt` | ライブラリ名・説明と、フィールドの追加/削除/種別選択/必須設定/選択肢編集。保存・削除ボタンあり |
| レコード一覧 | `screens/EntryListScreen.kt` | ライブラリ内のレコードを一覧表示。検索ボックス、先頭〜3フィールドをカードにプレビュー表示 |
| レコード編集 | `screens/EntryEditorScreen.kt` | `DynamicFieldInput` を使ってスキーマ通りの入力フォームを動的生成。新規レコードは画面を開いた時点で空のレコードを保存し、写真添付に必要な `entryId` を先に確保する設計 |
| 設定 | `screens/SettingsScreen.kt` | Google サインイン/サインアウト、自動同期の状態、「今すぐ同期」ボタン、最終同期日時の表示 |

`ui/components/DynamicFieldInput.kt` がフィールド種別ごとの入力 UI（テキスト欄・数値欄・日付欄・
チェックボックス・ドロップダウン・写真選択ボタン）を切り替えて描画する共通コンポーネントです。
`ui/components/ImagePicker.kt` は写真選択のプラットフォーム差分を吸収する `expect`/`actual` で、
Android はシステムの写真ピッカー（`ActivityResultContracts.GetContent`）、Web は
`<input type="file">` + `FileReader` を使っています。

## Google Drive 同期の仕組み

`shared/src/commonMain/kotlin/com/mementostorage/app/drive/` にある2つのクラスが中心です。

- **`DriveApiClient`**: Google Drive REST API v3 (`https://www.googleapis.com/drive/v3/...`) を
  Ktor で直接呼び出す薄いラッパー。`drive.file` スコープ（このアプリが作成したファイルにのみ
  アクセスできる、最も権限の狭いスコープ）のアクセストークンを前提に、
  - `ensureAppFolder()`: `ストレージ`（アプリの表示名）という名前のフォルダを検索し、無ければ
    作成。旧名 `MementoStorageApp` のフォルダが見つかった場合はそれを新しい名前に
    リネームして使い続ける（アプリ名変更前からの既存バックアップを見失わないため）
  - `uploadText` / `uploadBytes`: multipart/related 形式でファイルをアップロード（新規作成・上書き両対応）
  - `downloadBytes` / `downloadText`: ファイル内容を取得
  - `findFileByName` / `deleteFile` / `renameFile`: 検索・削除・リネーム

  を提供します。アクセストークンの取得方法自体は関知せず、`DriveAuthTokenProvider`
  という interface 経由でプラットフォーム側（`composeApp` の `GoogleAuthClient`）から受け取ります。

- **`SyncService`**: 同期の本体。`syncNow()` は次の順に処理します。
  1. 未アップロードの写真をアップロードし、Drive 上のファイル ID を記録する
  2. サムネイルがまだ無い写真について、この端末にある元画像から小さな JPEG を作ってアップロード
     する（Web で一度に大量に作ると画面が固まるため、1回の同期で最大20件）
  3. Drive 上の `backup.json` を読み込み、この端末のデータと **`SyncMerge`** でマージする
  4. マージ結果のうち変わった分だけをこの端末に書き込み、Drive 側と差があれば `backup.json` を
     書き戻す（何も変わっていなければアップロードしない）

  写真の表示用に、一覧向けの `ensurePreviewBytes()`（端末内のサムネイル → 端末内の元画像から
  作成 → Drive のサムネイル → 最後の手段として元画像、の順に探す）と、拡大表示向けの
  `ensureAttachmentBytes()`（元画像）も提供します。

- **`SyncMerge`**: マージの規則。ライブラリ（項目定義を含む）とレコードはそれぞれ
  `updatedAt` が新しい方を採用し、同じなら端末側を優先します。削除は `Tombstone` として
  記録・同期し、削除より後に編集されていなければ相手側からも消えます（ライブラリが消えれば
  そのレコードと写真も一緒に消える）。写真の `localPath` と `syncState` は端末ごとの情報なので、
  常に端末側の値を使います。

- **`SyncCoordinator`**: 同期のタイミングを管理します。サインイン中は起動時に1回、その後は
  5分ごとと、編集画面を閉じた3秒後（連続した要求は1回にまとめる）に同期し、同期が同時に2つ
  走らないようにしています。

同期は Drive 上の1つの `backup.json` を各端末が読み書きする方式です。2台がまったく同時に
同期して片方の書き込みが上書きされても、その端末の手元のデータは残っているため、次の同期で
再びマージされて反映されます。

## セットアップして動かす

### 前提

- JDK 17 以上
- Android アプリのビルドには Android Studio（または Android SDK + `ANDROID_HOME`）が必要です
- 初回ビルド時は Gradle・Kotlin・Compose のツールチェーンや npm パッケージのダウンロードが走るため、
  時間がかかります

### Android

```bash
./gradlew :composeApp:installDebug
```

またはこのプロジェクトを Android Studio で開いて実行してください（`local.properties` に
`sdk.dir` を自動生成してくれます）。

### Web

```bash
./gradlew :composeApp:wasmJsBrowserDevelopmentRun
```

開発用サーバーが起動し、ブラウザが自動で開きます。本番向けの静的ファイル一式を生成する場合は

```bash
./gradlew :composeApp:wasmJsBrowserDistribution
```

を実行すると `composeApp/build/dist/wasmJs/productionExecutable/` 以下に出力されます
（任意の静的ホスティングに配置できます）。

## Google Drive 連携のセットアップ

写真・バックアップの保存先として Drive を使うには、[Google Cloud Console](https://console.cloud.google.com/)
でプロジェクトを作成し、以下を行ってください。

1. **Google Drive API を有効化する**
   - 「APIとサービス」→「ライブラリ」から `Google Drive API` を検索して有効化
2. **OAuth 同意画面を設定する**
   - ユーザータイプは「外部」で問題ありません（アプリを一般公開しない場合は「テストユーザー」に
     自分の Google アカウントを追加すれば、審査なしで動作確認できます）
   - スコープの追加は必須ではありません（アプリ側から実行時に `drive.file` スコープを要求します）
3. **Android 用 OAuth クライアント ID を作成する**
   - アプリケーションの種類: 「Android」
   - パッケージ名: `com.mementostorage.app`（`composeApp/build.gradle.kts` の `applicationId`）
   - SHA-1 証明書フィンガープリント: プロジェクトルートで `./gradlew signingReport` を実行すると
     デバッグ用の SHA-1 が表示されるので、それを登録
   - Android 側は `com.google.android.gms:play-services-auth` の Authorization API
     （`composeApp/.../auth/GoogleAuthClient.android.kt` の `AndroidGoogleAuthClient`）が
     パッケージ名と署名から自動的にこの設定を参照するため、**コード側に貼り付けるクライアント ID はありません**
4. **Web アプリケーション用 OAuth クライアント ID を作成する**
   - アプリケーションの種類: 「ウェブ アプリケーション」
   - 「承認済みの JavaScript 生成元」に、Web アプリを開く URL のオリジンを追加
     （開発中は `http://localhost:8080`、GitHub Pages で公開する場合は
     `https://emperorpenguina.github.io`）。「承認済みのリダイレクト URI」は不要です
   - 発行された「クライアント ID」（`xxxxx.apps.googleusercontent.com` の形式）を、
     プロジェクトルートの `local.properties`（Git 管理対象外）に追記する
     ```properties
     google.web.client.id=xxxxx.apps.googleusercontent.com
     ```
     ビルド時に `:composeApp:generateGoogleOAuthConfig` タスクがこの値（または環境変数
     `GOOGLE_WEB_CLIENT_ID`）から `GoogleOAuthConfig.kt` を自動生成します。
     **クライアント シークレットは使いません。** 以前の版で `local.properties` に書いた
     `google.web.client.secret` は不要になったので消して構いません
   - **注意**: このリポジトリでは以前、クライアント シークレットが誤って Git の履歴に
     コミットされました。現在は使っていませんが、念のため Google Cloud Console の
     「認証情報」画面からシークレットをリセット（再発行）しておいてください

Web 版のログインは Google 公式の **Google Identity Services**（`index.html` で読み込む
`accounts.google.com/gsi/client`）のトークン方式です（`composeApp/.../auth/GoogleAuthClient.wasmJs.kt`）。
ポップアップでログインし、クライアント ID だけで動くため、公開するページにシークレットが
含まれません。ブラウザだけで動くアプリには更新用のトークンが発行されないため、ログインは
約1時間で切れます。切れると画面上部に「再接続」ボタンが出て、同期はそれまで一時停止します
（押すとポップアップが一瞬開いてすぐ閉じ、元に戻ります）。

### Web 版を GitHub Pages で公開する

`main` に push するたびに `.github/workflows/deploy-web.yml` が Web 版をビルドして
`https://emperorpenguina.github.io/storage/` に公開します。初回だけ次の設定が必要です。

1. GitHub のリポジトリの **Settings → Pages → Build and deployment → Source** を
   「GitHub Actions」にする
2. **Settings → Secrets and variables → Actions → Variables** タブで、
   `GOOGLE_WEB_CLIENT_ID` という名前の変数にクライアント ID を登録する
   （クライアント ID は秘密情報ではないので Variables で問題ありません）
3. 上の手順4の「承認済みの JavaScript 生成元」に `https://emperorpenguina.github.io` を追加する
4. OAuth 同意画面が「テスト中」の場合は、使ってもらう人の Google アカウントを
   「テストユーザー」に追加する（最大100人）

設定後、**Actions** タブの「Deploy Web to GitHub Pages」から「Run workflow」で手動実行も
できます。各ユーザーのデータは本人の Google Drive とブラウザ内にだけ保存されます。

## この環境で検証できたこと・できなかったこと

このプロジェクトはネットワークが Google の Maven リポジトリ (`dl.google.com`) をブロックする
サンドボックス環境で開発したため、開発時点では Android Gradle Plugin 自体を取得できず、
`./gradlew build` をサンドボックス内で最後まで通すことはできませんでした。代わりに、範囲を絞った
一時プロジェクトを作って次の点は実際にコンパイルが通ることを確認していました。

- ✅ `shared` の共通ロジック（ドメインモデル・リポジトリ interface・`DriveApiClient`・`SyncService`・
  JSON マッピング）を Kotlin/JVM + Ktor + kotlinx.serialization でコンパイル
- ✅ `composeApp` の全画面（ライブラリ一覧・編集、レコード一覧・編集、設定画面、`DynamicFieldInput`）を
  Compose Multiplatform (JVM ターゲット) でコンパイル
- ✅ SQLDelight のスキーマ（`Library/Field/Entry/Attachment/DriveSettings.sq`）と、それを使う
  Android 版リポジトリ実装を、実際に SQLDelight のコード生成にかけてコンパイル
  （この過程で ON CONFLICT 構文に必要な SQLite dialect 指定漏れ、`INTEGER AS Boolean` 列の扱いといった
  実際の不具合を発見し修正済みです）
- ✅ `shared` と `composeApp` の **wasmJs ターゲット一式**（`kotlinx-browser` を使った Google OAuth の
  PKCE フロー、`FileReader`/Base64 を使った画像選択、`ComposeViewport` のエントリポイントを含む）を、
  Android ターゲットを一時的に外した状態で実際にコンパイル
  （この過程で Ktor の wasmJs 対応バージョン、`composeApp` に不足していた依存関係、
  型付き配列(`Int8Array`)まわりの実装ミスなども発見し修正済みです）
- ⚠️ Compose Multiplatform を 1.7.3 → 1.9.3 に更新した変更（日本語 IME 対応。後述）は、
  1.9.0 以降 wasmJs ターゲットの `androidx.compose.runtime` / `androidx.lifecycle` 系依存が
  `dl.google.com` からしか取得できなくなっており、この環境ではその時点で解決不能になったため、
  **Compose Multiplatform 本体の更新そのものはサンドボックス内でコンパイルを確認できていません**。
  Android 版と同じ制約です。実機（Android Studio）での `./gradlew build` /
  `wasmJsBrowserDevelopmentRun` での確認をお願いします
  - ただし、この更新に合わせて必要になった **Kotlin 本体 2.1.0 → 2.2.20 への更新**は、
    Compose を含まない形（`shared`/`composeApp` の全ソースを Compose Multiplatform 1.7.3 のまま
    Kotlin 2.2.20 でコンパイル）で実際に検証済みです。この過程で、Kotlin 2.2 系で
    `KotlinWasmJsTargetDsl.moduleName`（`var moduleName: String?`）がエラー扱いになり
    `outputModuleName`（Provider API）への置き換えが必要になった点を発見し、
    両方の `build.gradle.kts`（`shared` / `composeApp`）で修正済みです

その後、実際に Android Studio でこのプロジェクトを開いてビルドを通す過程で、以下の問題も見つかり
修正済みです。

- ルートの `build.gradle.kts` に `com.android.library` プラグインの宣言が抜けており、
  「plugin is already on the classpath with an unknown version」でビルドできない問題
- `app.cash.sqldelight:runtime` が 2.0.x では wasmJs 向けを配布しておらず、
  `:shared:wasmJsMain` の依存関係解決に失敗する問題（2.1.0 以降へ更新して解消）
- サンドボックス環境の都合で `settings.gradle.kts` が `google()` の代わりに
  `maven("https://maven.google.com")` を使っていた点（標準の `google()` に戻し済み）
- Web 版の Google ログインで、認可コードをアクセストークンに交換する際に
  `kotlinx.serialization.json.Json` の**デフォルト（厳格）設定**で応答をデコードしていたため、
  Google の実際のトークン応答に含まれる `scope`／`token_type` など未宣言のフィールドで
  デコードが必ず失敗し、ログイン処理自体は完了しているのに認証状態が一切更新されない問題
  （`ignoreUnknownKeys = true` の `Json` インスタンスに変更して解消。あわせて、Google が
  「ウェブ アプリケーション」タイプのクライアントに対してはトークン交換時にクライアント
  シークレットを要求する点への対応漏れも修正し、失敗時にエラーメッセージを設定画面に表示する
  ようにしました）
- Web 版はログインがフルページリダイレクトを伴うため、ログイン後にページが再読み込みされて
  画面遷移の状態（設定画面を開いていたこと）が失われ、ライブラリ一覧画面に戻ってしまう問題
  （リダイレクトから復帰したことを検知して、起動時に設定画面へ自動遷移するよう修正）
- `GoogleOAuthConfig.kt` にクライアント ID・シークレットを直接書き込む方式だったため、
  実際に動作確認する過程でクライアント シークレットが誤って Git にコミットされてしまった問題
  （`local.properties`（Git 管理対象外）から値を読み取って `GoogleOAuthConfig.kt` を自動生成する
  Gradle タスクに変更し、コードに実際の値を書かずに済むようにしました。過去に漏えいした
  シークレットは上記セットアップ手順の注意書きの通りリセットが必要です）
- `DriveApiClient` も同じ厳格な `Json` デコードのままだったため、Drive API の実際の応答
  （`kind` フィールドなど）でバックアップ・一覧取得・フォルダ作成が毎回失敗する問題
  （同様に `ignoreUnknownKeys = true` へ変更し、エラー応答時は Drive からの実際のエラー内容を
  表示するようにしました）
- アプリ用フォルダの作成リクエストで `mimeType` が送信されておらず（`kotlinx.serialization` は
  デフォルト値と同じプロパティを既定でエンコードしないため）、Drive が「フォルダ」ではなく
  「ただのファイル」を作成してしまい、以降のアップロードが `parentNotAFolder` エラーで失敗する問題
  （`encodeDefaults = true` を設定して解消）
- 「最終同期」がエポックミリ秒の生数値のまま表示されていた問題（日時形式に整形するよう修正）
- Drive からの復元後、写真の実データがローカルに存在しないままで、サムネイル側に
  「ローカルになければ Drive からダウンロードする」フォールバックが未実装だったため、
  復元した写真が表示されない問題（`SyncService.ensureAttachmentBytes` を追加し、
  初回表示時に自動ダウンロード＋ローカルへのキャッシュを行うよう修正）
- Web 版で項目名などのテキスト入力時に日本語（かな漢字）入力の IME が無効になり、
  ローマ字などしか入力できない問題。Compose Multiplatform 1.7.3 時点の wasmJs ターゲットは
  IME の変換確定（コンポジション）まわりの実装が未熟で、これは既知の制限でした
  （Compose Multiplatform 1.9.0 でこの変換確定処理が修正されているため、1.9.3 へ更新。
  上記の通りこの更新自体は本環境ではコンパイル未確認です）
- Compose Multiplatform を 1.9.3 に上げた後、Web 版でページ全体がブラウザのネイティブスクロールで
  はみ出すようになり、戻る矢印やボタンをクリックしても反応しない／別の場所を押した扱いになる問題。
  `index.html` の `html, body` に `overflow: hidden` が設定されておらず、canvas がわずかでも
  ビューポートより大きく測定されるとブラウザ側でページスクロールが発生してしまい、それが
  Skiko（Compose Web のレンダリング基盤）のクリック座標計算とズレる、という Compose
  Multiplatform for Web 側の既知の癖です。公式ドキュメントが提示する標準の `styles.css` にも
  `overflow: hidden` が含まれており、これを追加して解消しました
- Android で写真フィールドに画像を追加すると、一部の写真が意図せず横向き（または上下逆）で
  表示される問題。多くのカメラ・ギャラリーアプリは写真をそのままの向きのピクセル列ではなく、
  「実データは横向きのまま、EXIF の Orientation タグで表示時の回転を指示する」形式で保存します。
  `BitmapFactory.decodeByteArray` はこのタグを見ずにピクセルをそのままデコードするため、
  タグを見ていないアプリ側では横向きのまま表示されていました
  （`androidx.exifinterface` で Orientation タグを読み取り、`Matrix` で回転・反転をかけてから
  表示するように修正）
- Kotlin を 2.2.20 に更新した後も、Web 版でボタン（戻る矢印を含む）を押すと実行時に
  `IrLinkageError: Can not get instance of singleton 'Companion': No class found for symbol
  'kotlinx.datetime/Instant.Companion'` が発生し、押した瞬間の見た目の反応（リップル）以降
  画面全体が反応しなくなる問題。コンパイル自体は成功するため今まで気づけませんでした。
  `kotlinx-datetime` 0.6.1 の事前ビルド済みライブラリ（klib）が、更新後の Kotlin
  標準ライブラリの `kotlin.time.Instant` と実行時にリンクできていなかったのが原因です。
  `kotlinx-datetime` を `0.8.0-0.6.x-compat`（0.7.0 以降の破壊的 API 変更を避けつつ、
  新しい Kotlin と互換性のあるビルドを使う互換パッケージ）に更新して解消しました。
  この修正は、実際に `./gradlew wasmJsBrowserDevelopmentExecutableDistribution` でビルドした
  Web 版一式をヘッドレス Chromium で実際に起動し、ライブラリ名を入力して左上の矢印で保存・
  一覧に戻る操作までスクリーンショット付きで確認済みです
- Android で Google アカウントへのログインがアプリを再起動するたびに必要になる問題。
  `AndroidGoogleAuthClient` はアプリ起動時に一切サインイン状態を確認しておらず、常に
  「未サインイン」から始まっていました（Web 版が `localStorage` から復元するのとは非対称でした）。
  Google Play Services の `AuthorizationClient` は一度許可した `drive.file` スコープを
  端末側で覚えているため、アプリ起動時に一度だけ「画面を一切出さずに」再認可を試みるよう
  追加し、すでに許可済みであれば自動的にサインイン状態を復元するようにしました
  （未許可の場合は何も起きず、これまで通り「Google でログイン」ボタンから手動でサインインします）
- 一覧画面（ライブラリ一覧・レコード一覧）で写真の読み込みが遅く、スクロールも重い問題。
  原因は3つ重なっていました。(1) `PhotoThumbnail` の画像デコード処理が `LaunchedEffect` の
  既定ディスパッチャ（メインスレッド）でそのまま実行されており、特に直前に追加した EXIF 回転
  処理（ビットマップ全体を作り直す）が加わってメインスレッドを長く塞いでいた、(2) カメラ写真は
  数千 px 四方あるのが普通なのに、48dp 程度の小さなサムネイル表示のためだけに毎回フル解像度で
  デコードしていた、(3) LazyColumn は画面外に大きくスクロールした行を破棄するため、スクロールで
  再び表示されるたびにデコードをやり直していた。それぞれ、デコードを `Dispatchers.Default` に
  逃がす、表示サイズに応じて `BitmapFactory.Options.inSampleSize`（Android）／Skia の
  `Surface` 経由の縮小描画（Web）で必要な解像度までしかデコードしない、`AppContainer` に
  セッション内で使い回すデコード結果のキャッシュ（`ImageBitmapCache`）を持たせる、という形で
  対応しました
- 一覧の写真サムネイルが、ページ再読み込みだけでなく同じセッション内で画面を出入りしても
  一部だけずっと読み込めないまま（プレースホルダーのまま）になる問題。原因は
  `DriveApiClient.downloadBytes` が Drive のエラー応答（レート制限の 429 など、一覧の写真を
  一斉にダウンロードすると起きやすい）のステータスを確認せず、エラー本文（JSON）をそのまま
  「写真のバイト列」として扱ってしまっていたこと。壊れたバイト列がそのままローカル
  キャッシュ（Android のファイル／Web の IndexedDB）に保存され、画像として絶対にデコードできない
  ため、以後はキャッシュヒットするだけで再ダウンロードが起きず、恒久的に表示されなくなって
  いました。`downloadBytes` に他の Drive API 呼び出しと同様のステータスチェックを追加し、
  一覧表示時に写真を同時ダウンロードしすぎないよう Semaphore で同時実行数を絞り、一時的な
  失敗はリトライするようにしました。また `PhotoThumbnail` 側にも、キャッシュ済みバイト列の
  デコードに失敗した場合は一度だけ Drive から強制的に再ダウンロードする自己修復ロジックを
  追加し、この修正より前に壊れたバイト列を掴んでしまった既存のキャッシュも自然に直るように
  しています
- Web 版で、Drive から復元した写真の読み込みが遅い（特にページを再読み込みした直後）問題。
  `WasmJsAttachmentFileStore` が写真バイト列をプレーンな `Map`（メモリ上のみ）に保持していたため、
  ページを再読み込みするたびに中身が消え、表示のたびに毎回 Drive から全データを再ダウンロード
  し直す羽目になっていました（Android 版は `context.filesDir` に保存するため発生しません）。
  IndexedDB を使った永続化に置き換え、書き込んだバイト列（base64 文字列として1レコード1キーで
  格納）がページ再読み込み後も残るようにして解消しました。この修正は、実際に IndexedDB 部分
  だけを切り出したスタンドアロンの wasmJs 実行ファイルをビルドし、ヘッドレス Chromium で
  「バイト列を書き込む→ページを再読み込みする→同じキーで読み出す」という実際のブラウザ
  再起動シナリオそのものを再現し、書き込んだバイト列が１バイトも欠けずに読み出せることを
  確認して検証済みです
- Android で写真を追加して「今すぐバックアップ」を実行しても、その写真を Web 側で（別デバイス
  として）復元すると一覧のサムネイルがまったく表示されない問題。開発者ツールの Network タブで
  確認したところ、そもそも Drive への写真ダウンロードのリクエスト自体が発生していませんでした。
  原因は `SyncService.backupNow()` の処理順序で、`backup.json`（各添付ファイルがどの Drive
  ファイル ID に対応するかを含む）を先にアップロードしてから、その後で未同期の写真バイト列を
  アップロードして `driveFileId` を記録していたことです。つまり、その回のバックアップで新しく
  同期された写真は、写真自体は確かに Drive に上がるものの、`backup.json` にはまだ
  `driveFileId: null` の状態がそのまま書き込まれてしまい、これを読む側（Web など）には
  「どのファイルをダウンロードすればいいか」という情報が永久に欠けたままになっていました。
  写真バイト列のアップロードを `backup.json` の組み立て・アップロードより先に行うよう順序を
  入れ替えて解消しました。この修正は、実際の `DriveApiClient`／`SyncService` を差し替えなしで、
  `ktor-client-mock` で Drive API 応答だけを模擬したスタンドアロンのテストハーネスで検証して
  います。修正前のコードでは実際に `backup.json` の中身が `"driveFileId":null` になることを
  再現でき、修正後は正しく `"driveFileId":"（アップロード先のID）"` になることを確認しました。
  なお、この不具合の影響で既に Drive 上に保存されてしまっている古い `backup.json` は、
  この修正を適用しただけでは直らないため、**一度「今すぐバックアップ」をもう一度実行して
  `backup.json` を新しい内容で上書きする必要があります**
- Drive 上のバックアップ用フォルダ名が、アプリの表示名を「ストレージ」に変更した後も
  古い名前 `MementoStorageApp` のままだった問題。`DriveApiClient.ensureAppFolder()` の
  既定フォルダ名がハードコードされたままだったのが原因です。既定値を `ストレージ` に
  更新しましたが、単純に名前を変えるだけだと、この不具合を過去に踏んだユーザー（今回の
  ユーザーを含む）が次にバックアップ／復元したときに `MementoStorageApp` フォルダが
  見つからず、中身が空の新しい `ストレージ` フォルダを新規作成してしまい、既存のバックアップを
  見失う（人には「消えた」ように見える）事故になります。そのため `ensureAppFolder()` に
  「新しい名前のフォルダが無く、かつ旧名 (`MementoStorageApp`) のフォルダが見つかった場合は、
  新規作成せずそのフォルダ自体を新しい名前にリネームして使い続ける」という移行ロジックを
  追加しました。`DriveApiClient` に新設した `renameFile()`（`PATCH` でファイル名のみ更新）を
  使っています。この修正は `ktor-client-mock` で Drive API を模擬したテストハーネスで、
  (1) 旧名フォルダが存在する場合はリネームのみが呼ばれ新規作成は呼ばれないこと、
  (2) 旧名フォルダも新名フォルダも無い（新規インストール）場合は新規作成が呼ばれることの
  両方を確認済みです
- レコード一覧の並び替えに、ライブラリの各項目の値での並び替えと、昇順・降順の自由な切り替えを
  追加（`SortMenuButton`/`SortCriterion`/`SortSpec` を拡張）。数値・金額フィールドは文字列と
  してではなく数値として比較し（例: "9" が "10" より後ろに来てしまう問題を回避）、選択肢
  フィールドはその項目に設定した選択肢の並び順で比較するようにしています（アルファベット順
  ではなく、例えば「小・中・大」の意味のある順序を尊重）。また、レコード一覧で写真サムネイルを
  長押しすると拡大表示できるようにしました（タップは従来通りレコードの編集画面を開くままにし、
  タップと長押しで操作が競合しないよう `combinedClickable` で両立）。この環境には Android SDK
  も Google 公式の Compose Multiplatform 1.9.3 の依存関係も無いため実アプリでの動作確認は
  できていませんが、(1) Compose Multiplatform 1.7.3（Google Maven を必要としない構成）に
  一時的に差し替えた上でこのコンポーネント一式を実際にコンパイルして型エラーが無いことを確認、
  (2) 並び替えロジック（数値・金額・選択肢それぞれの比較、昇順・降順の切り替え、PHOTO 項目が
  並び替え候補から除外されること）は Compose に依存しない部分だけを切り出し、実際のコードを
  そのまま使ったテストで期待通りの並び順になることを確認、の2段階で検証しています

- スマホと Web の自動同期（レコード単位のマージ＋削除の記録）と、一覧用サムネイルを追加。
  Android の DB はスキーマのバージョンを1から2に上げ、`1.sqm` のマイグレーションで既存データを
  保ったまま `Attachment.thumbnailDriveFileId` 列と `Tombstone` テーブルを追加しています。
  検証は次のとおりです。(1) マージ規則の単体テスト（`shared/src/commonTest/.../SyncMergeTest.kt`、
  11件）。(2) 実際の Android 用リポジトリ（JVM 上の SQLite で実行）と Web 用リポジトリ、実際の
  `SyncService`／`DriveApiClient` を、Drive を模したモックに対して動かすテスト。旧スキーマ（v1）
  のデータベースからのマイグレーション、スマホ→Web への写真・サムネイルの受け渡し（一覧では
  サムネイルだけがダウンロードされること）、両端末での編集・削除・項目追加の反映、変更が無ければ
  `backup.json` を書き直さないこと、ライブラリ削除の反映、Drive 上の `backup.json` が壊れていても
  端末のデータに触れず失敗することを確認しました（tombstone の判定を無効化すると4件のテストが
  失敗することも確認）。(3) Web のサムネイル作成（Skia の JPEG エンコード）と IndexedDB への
  サムネイル保存を、ヘッドレス Chromium で実際に動かして確認。(4) 共通 UI コード全体の
  コンパイル。Android 専用部分（`Bitmap` での JPEG 作成、端末内のサムネイル保存）は Android SDK
  が無いためコンパイル未確認です

- Web 版を GitHub Pages で公開できるようにした。公開するページにクライアント シークレットが
  含まれないよう、Web 版のログインを自前のリダイレクト方式（シークレット必須）から Google
  Identity Services のポップアップ方式に置き換え、`main` への push でビルド・公開する GitHub
  Actions のワークフローを追加。ログイン部分は、実際の `WasmJsGoogleAuthClient` を wasm に
  ビルドし、Google のライブラリの代わりに同じ形の模擬オブジェクトを置いたヘッドレス Chromium で、
  初回ログイン・再読み込み後のログイン維持・有効期限切れ・期限切れ後の再読み込み・再接続
  （前回のアカウントが自動で指定されること）・ポップアップを閉じた場合・ライブラリが読み込めな
  かった場合を確認しました。実際の Google アカウントでのログインと、GitHub Actions 上での
  ビルド・公開はこの環境では確認できていません

これらを経て、**Android Studio 上での実機ビルド（`./gradlew build` 相当）が成功することを確認済み**です。
一方で、次の点はビルド成功の確認どまりで、実際の動作までは未確認です。

- `com.google.android.gms:play-services-auth` の Authorization API を使った、
  端末上での実際の Google サインイン〜Drive バックアップ／復元の一連の動作
  （`composeApp/.../auth/GoogleAuthClient.android.kt`）

## 既知の制約

- **同期の競合解決**: 同じレコードを複数端末で編集した場合は、後から編集した方のレコード全体が
  採用されます（フィールド単位のマージは行いません）。端末の時計が大きくずれていると、
  どちらが新しいかの判定もずれます
- **自動同期の導入前に削除したデータ**: 削除の記録（`Tombstone`）はこの機能から記録を始めた
  ため、それ以前に片方の端末だけで削除し、もう片方や Drive にはまだ残っていたデータは、
  最初の同期で一度だけ復活することがあります（もう一度削除すれば以後は消えたままです）
- **Web 版のログイン有効期限**: ブラウザだけで動く構成のため、Web 版のログインは約1時間で
  切れます。切れたら画面上部の「再接続」を押す必要があります
- **検索**: レコード一覧の検索は全フィールドの値に対する部分一致のみで、絞り込み条件の
  組み合わせ（AND/OR）や日付範囲検索などはありません

## 今後の拡張候補

- レコード一覧・編集画面へのソート/フィルタ強化、カテゴリ・タグ機能
- レコードのフィールド間参照（Memento の「ルックアップ」フィールドに相当する機能）
- iOS ターゲットの追加（Kotlin Multiplatform の構成上、比較的小さい追加コストで対応可能）
