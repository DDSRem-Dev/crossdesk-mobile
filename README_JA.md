<div align="center">

# CrossDesk Mobile

**5 プラットフォーム対応の CrossDesk 拡張スイート：Glacier Mist Liquid Glass 搭載ネイティブ iOS / Android リモートデスクトップ、共通 C++17 デュアルモードリモートターミナル（SSH 不要 P2P + SSHv2）、公式デザイン準拠の macOS / Windows / Linux デスクトップ版を統合。**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS%20%7C%20Windows%20%7C%20Linux-2563EB?style=flat-square)](#対応プラットフォーム)
[![Core](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC%20%2B%20libssh2%2Flibvterm-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(モバイル)%20%7C%20Slint%20(デスクトップ)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

[English](README.md) · [简体中文](README_ZH.md) · **日本語**

</div>

---

## 概要

**CrossDesk Mobile** は、オープンソースの [CrossDesk](https://github.com/kunkundi/crossdesk) を基盤とした 5 プラットフォーム拡張版です。上流の MiniRTC 映像・音声伝送、シグナリング、エンドツーエンド暗号化、デスクトッププロトコルを継続同期しつつ、以下の独自機能を備えています：

- **モバイル向け Glacier Mist Liquid Glass UI**：共通 C++17 セッションエンジン（`libs/uu_session`）とネイティブ iOS（SwiftUI / UIKit）・Android（Java / ネイティブ View）による快適なモバイル遠隔操作体験。
- **5 プラットフォーム共通デュアルモードリモートターミナル（`libs/ssh_terminal` + `libs/host_pty`）**：**SSH 不要の永続 P2P PTY** と本格的な **SSHv2** を iOS / Android / macOS / Windows / Linux 全端末で統合。
- **デスクトップ完全対応（macOS / Windows / Linux）**：公式 Slint デスクトップデザインを維持しながら、自ホスト Ed25519 署名付き自動更新、macOS ネイティブ「デスクトップを表示」、永続リリース署名を整備。

モバイルアプリは独立したアプリ ID（Android: `cn.crossdesk.mobile`、iOS: `cn.crossdesk.mobile.ios`）を採用しており、公式アプリと共存インストール可能です。

## 主な機能

### 1. 5 プラットフォーム対応デュアルモードリモートターミナル（SSH 不要 P2P + SSHv2）
- **1 タップ直結ホストターミナル（`>_`）& スマート経路選択** — iOS・Android・デスクトップの各 CrossDesk ホストカード／行に `>_` ボタンを配置し、映像ストリームなしの**ヘッドレス P2P 暗号化トンネル**で直接ホストシェルを開けます。既定は SSH 不要 P2P（デスクトップ接続中なら 0 ms 再利用）、ホスト別の**「SSH を優先」**切替、P2P 不到達時の SSH 自動フォールバック、モバイルからのフルデスクトップ昇格に対応します。
- **SSH 不要の永続 P2P リモート PTY（`libs/host_pty`）** — MiniRTC 暗号化ストリーム上で動作（`'XT'` v1 バイナリフレーム、256 KiB クレジットウィンドウ制御、0 ms 帯域外 `SIGINT`/`SIGTERM`/`SIGHUP`）。ホスト側 PTY マルチプレクサ（macOS/Linux `forkpty`、Windows ConPTY）は切断後もバックグラウンド維持され、256 KiB 差分リング＋サーバー側 VT ANSI スナップショットで文字化けなく復元可能。全端末から永続セッション一覧・再接続・個別終了削除・未接続バックグラウンドセッション一括削除に対応し、ホスト設定「SSH 不要のリモートターミナルを許可」で制御（閲覧専用モードでは強制無効）されます。
- **標準 SSHv2 フルエンジン（`libssh2 1.11.1` + `libvterm 0.3.3`）** — 5 プラットフォームすべてに静的組み込み。TrueColor・CJK 全角幅・10,000 行スクロールバック・OSC 52 クリップボード同期、パスワード / PEM 秘密鍵（パスフレーズ対応） / 2FA キーボードインタラクティブ認証、厳格な **TOFU SHA-256** フィンガープリント固定＆変更警告、単体接続テスト、多段 **ProxyJump**、ライブ `-L` ローカルポートフォワーディング、**SFTP** ファイル管理（閲覧／アップロード／ダウンロード／フォルダ作成／名前変更／削除）、コマンドスニペット、OS 暗号化資格情報ストア（iOS/macOS Keychain・AndroidKeyStore AES-256-GCM・Windows CredMan+DPAPI・Linux libsecret）を完備。
- **各 OS ネイティブなターミナル操作性** — モバイルには Glacier Mist **拡張キーバー（Extra-Key Bar）**（`Esc`、`Tab`、ラッチ／ロック対応 `Ctrl`/`Alt`、方向キー、記号、`Shift+Enter`、ブラケットペースト、`^C`/`^D`、スニペット）とピンチ拡大縮小を搭載。デスクトップには公式 `WorkbenchStyle` 明暗テーマ・ネイティブタイトルバー・中央モーダル SSH エディタ・暗／明キャンバス切替を備えた独立ウィンドウ `CrossDesk Terminal` を提供します。

### 2. モバイル特化 Glacier Mist UI & リモート操作（iOS / Android）
- **重複を排した 3 タブ構成 & 16:9 ライブプレビュー** — 下部 Liquid Glass 3 タブドック（`デバイス`・`接続`・`マイページ`、タブレット `>= 820pt/dp` では左サイドバーへ自動変形）、ワンタップ `システム / ライト / ダーク` 外観切替、`Plus Jakarta Sans` + `JetBrains Mono` の明確なタイポグラフィ階層を採用。`76×44` 16:9 サムネイル付きコンパクト一覧と 2 列 16:9 プレビューカードを切替でき、検索・`すべて / デスクトップ / ターミナル / オンライン / ★ お気に入り / グループ` フィルタに対応します。
- **高精度タッチ・ポインター & 横画面ペリフェラルレール** — カーソル追従タッチ、相対トラックパッド、ネイティブマルチタッチ／ペン、外付けキーボード・マウス、画面外 10% セーフゾーン、ピンチズーム（`0.8×–6.0×`）＋回転時自動リフィット、`ReleaseLedger` によるキー押しっぱなし防止、横画面左ツールバー＋右ペリフェラルレール（`オフ / スクロールのみ / ペリフェラルバー`＋収納ハンドル）を搭載。
- **映像優先度・マイク記憶 & コントロールセンター** — 5 項目ナビゲーションバー、画面端スナップ対応フローティングボール、**映像優先度**（`滑らかさ / 画質 / バランス`）、デバイスごとのマイク共有記憶、プライバシー画面、閲覧専用、PiP／フォアグラウンド継続、リアルタイムネットワーク統計を統合。
- **3 タブキーボード・双方向クリップボード & 490 種キーマッププリセット** — 変換中テキストを保護するシステム IME（書記素クラスタ差分）、ホスト OS 連動ショートカットグリッド、ドック／フローティング切替可能なフル PC キーボード、**10 カテゴリ・490 種の組み込みプリセット**（16:9 プレビュー付き）とビジュアルエディタ（単一／コンボキー・8 方向スティック・3D カメラ・マクロ・フォルダ、JSON 入出力対応）、リモート PC ディレクトリブラウザ＆ファイル転送を完備。

### 3. デスクトップ互換強化・5 プラットフォーム配布・自ホスト自動更新
- **公式デスクトップ品質 & プラットフォーム拡張** — macOS（`arm64/x64`、13.0+）、Windows（AMD AMF 対応 `x64` & `x86`、NSIS `.exe`＋ポータブル `.zip`）、Linux（`amd64/arm64`、標準 `.deb`＋Xfce 仮想デスクトップ `.deb`）を公式 Slint UI で統一提供し、macOS ネイティブ「デスクトップを表示」（`CoreDockSendNotification`）を保持しています。
- **自ホスト Ed25519 署名付き自動更新** — 5 プラットフォームすべてのアプリ内更新を `DDSRem-Dev/crossdesk-mobile` GitHub Releases へ統合。リリースごとに更新履歴入り `version.json` と全 8 デスクトップ更新対象（Linux Xfce `.deb` 含む）の Ed25519 署名エンベロープを自動生成し、分割レジュームダウンロードに対応します。
- **永続リリース署名** — Android は固定リリースキーストアで署名済み APK を出力（上書き更新可能）、macOS も永続署名 `.pkg` により更新時の TCC 権限再許可を防ぎます。

## 対応プラットフォーム

| 対象 | 対応 OS / アーキテクチャ | 配布形式 | アプリ ID / ガイド |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0 以上（`arm64` / Apple Silicon シミュレータ） | `.ipa` / `.zip` | `cn.crossdesk.mobile.ios` · [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26 以上（`arm64-v8a`） | 署名済み `.apk` | `cn.crossdesk.mobile` · [apps/android/README.md](apps/android/README.md) |
| **macOS デスクトップ** | macOS 13.0 以上（`arm64` / `x64`） | `.pkg` | `cn.crossdesk.app` · [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **Windows デスクトップ** | Windows 10/11（`x64` AMF 対応 & `x86`） | NSIS `.exe` + ポータブル `.zip` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |
| **Linux デスクトップ** | Ubuntu 20.04+ / Debian（`amd64` / `arm64`） | 標準 `.deb` + Xfce `.deb` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |

## クイックスタート

クローン後にサブモジュールを初期化します：

```sh
git submodule update --init --recursive
```

### 共通 C++17 コア単体テストの実行（セッション・プロトコル・SSH / Host PTY）

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=false --CROSSDESK_BUILD_CLI=false -y
xmake b crossdesk_wire_test uu_session_test ssh_terminal_test
xmake run crossdesk_wire_test && xmake run uu_session_test && xmake run ssh_terminal_test
```

### デスクトップ版ビルド（macOS / Windows / Linux）

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true -y
xmake b crossdesk
```

### Android ビルド（Debug APK）

```sh
cd apps/android
./gradlew :app:assembleDebug
```

出力先：`apps/android/app/build/outputs/apk/debug/app-debug.apk`

### iOS ビルド（Xcode / `xcodebuild`）

`apps/ios/CrossDeskMobile.xcodeproj` を Xcode で開き、**Signing & Capabilities** で開発チームを選択して `CrossDeskMobile` をビルドするか、以下を実行します：

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Release \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

詳細な環境構築、Windows / Linux パッケージング、署名手順は [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) を参照してください。

## ドキュメント一覧

| ドキュメント | 内容 |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | システム構成・リポジトリ構成・上流同期ポリシー・ライセンス方針 |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | 共通 C++17 セッションエンジン（`libs/uu_session`）・座標系・ジェスチャー・`ReleaseLedger`・490 プリセット生成 |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | 適応型 Liquid Glass デザインシステム・8 層セッション UI・IME 差分制御・CrossDesk プロトコル対応表 |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | 開発環境構築・5 プラットフォームビルド／テスト手順・生成スクリプト・サブモジュール運用 |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS 機能詳細・Xcode / シミュレータ / Xcode Cloud ビルドと検証手順 |
| [apps/android/README.md](apps/android/README.md) | Android 機能詳細・Gradle / NDK ビルド・MediaCodec・署名と APK 検証 |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS デスクトップ版の保守範囲・ネイティブデスクトップ表示・永続署名パッケージング |
| [localization/README.md](localization/README.md) | 12 言語ローカライズカタログとリソース生成ガイド |
| [CHANGELOG.md](CHANGELOG.md) | リリース履歴（上流 CrossDesk 同期内容を含む） |
| [PRIVACY.md](PRIVACY.md) | アプリ同梱のオフラインプライバシーポリシー |

## ライセンスと上流クレジット

CrossDesk Mobile は [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) に基づき、**GNU General Public License v3.0 only (`GPL-3.0-only`)** の下で提供されます（詳細は [LICENSE](LICENSE) を参照）。MiniRTC（`LGPL-3.0-only`）、OpenFEC（`CeCILL-C`）、`libvterm`（`MIT`）、`libssh2`（`BSD-3-Clause`）などのサードパーティコンポーネントは各ライセンスに従い、アプリ内の **設定 → このアプリについて** からオフラインで確認できます。
