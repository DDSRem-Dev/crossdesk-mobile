<div align="center">

# CrossDesk Mobile

**適応型 Liquid Glass UI・共通 C++17 操作エンジンを搭載したネイティブ iOS / Android リモートデスクトップクライアント（macOS デスクトップ版同梱）。**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS-2563EB?style=flat-square)](#対応プラットフォーム)
[![Engine](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(ライト%20%2F%20ダーク)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

[English](README.md) · [简体中文](README_ZH.md) · **日本語**

</div>

---

## 概要

**CrossDesk Mobile** は、オープンソースの [CrossDesk](https://github.com/kunkundi/crossdesk) を基盤としたモバイル特化版クライアントです。公式 MiniRTC による低遅延メディア伝送・シグナリング・エンドツーエンド暗号化・デスクトップ通信プロトコルをそのまま継承しつつ、クロスプラットフォーム共通の C++17 セッションエンジン（`libs/uu_session`）と iOS（SwiftUI + UIKit）/ Android（Java ネイティブ View）によってモバイル操作体験を全面刷新しています。

標準の CrossDesk デスクトップホスト（Windows / macOS / Linux）にそのまま接続でき、独立したアプリ ID（Android: `cn.crossdesk.mobile`、iOS: `cn.crossdesk.mobile.ios`）により公式アプリと共存インストールが可能です。

## 主な機能

- **適応型 Liquid Glass UI（システム連動 / ライト / ダーク）** — 設定画面から外観テーマを即時に切替可能。リモートセッション中の映像上 HUD は常時高コントラストなダークグラス表示を維持し、視認性を確保します。
- **高精度なタッチ・ポインター・外部デバイス操作** — タッチ直操作（カーソル追従）、相対トラックパッド操作、ネイティブマルチタッチ／ペン入力、外付けキーボード・マウスに対応。画面外 10% セーフゾーン、ピンチズーム（`0.8×–6.0×`）、回転時の自動リフィット、さらに中断時のキー押しっぱなしを防ぐグローバル `ReleaseLedger` を備えています。
- **コンパクト 5 項目ナビゲーション & コントロールセンター** — 縦横画面で最適配置される 5 項目バー（操作 / マウス / キーボード / デスクトップ / ウィンドウ）、画面端スナップ対応フローティングボール、階層型コントロールセンター（マルチディスプレイ・解像度・画質/高リフレッシュレート・音声/マイク・プライバシー画面・閲覧専用・PiP・ネットワーク統計）を搭載。
- **3 タブキーボード & 双方向クリップボード** — 変換中テキストを保護するシステム IME（書記素クラスタ単位の差分送信）、ホスト OS に応じて `Win/Alt` と `Cmd/Opt` を自動切替するショートカットグリッド、ドック／フローティング切替可能なフル PC キーボード、自動同期と 4 機能手動パネルを備えたクリップボードを搭載。
- **490 種の組み込みキーマッププリセット & ビジュアルエディタ** — 10 カテゴリ・490 種のキーボード＋マウスプリセットを内蔵し、リアルタイム検索と 16:9 レイアウトプレビューに対応。単一キー・コンビネーションキー・8 方向スティック・3D カメラ操作・マクロタイムライン・ラジアル／グリッドフォルダの作成と JSON インポート／エクスポートが可能です。
- **ファイル転送 & リモート PC ディレクトリブラウザ** — 写真・動画・ファイルの送信に加え、接続先 PC のフォルダ階層を閲覧してモバイル端末へ直接ダウンロード可能。バックグラウンド転送とファイル書き出しに対応します。
- **セキュリティ・プライバシー・接続維持** — Ed25519 信頼済みデバイスペアリング、ハードウェア保護された認証情報保存（Keychain / Android Keystore）、接続前の閲覧専用トグル、リモートプライバシー画面、システム標準のピクチャ・イン・ピクチャ（PiP）／フォアグラウンドサービス継続に対応。
- **macOS デスクトップ版コンパニオン** — 上流 macOS デスクトップ版に追従しつつ、`CoreDockSendNotification` によるネイティブ「デスクトップを表示」および TCC 権限を安定維持するローカル Apple Development 署名を保守しています。

## 対応プラットフォーム

| 対象 | 対応 OS / アーキテクチャ | アプリ ID | ビルドガイド |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0 以上（`arm64` 実機 / Apple Silicon シミュレータ） | `cn.crossdesk.mobile.ios` | [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26 以上（`arm64-v8a`） | `cn.crossdesk.mobile` | [apps/android/README.md](apps/android/README.md) |
| **macOS デスクトップ** | macOS 14.0 以上（`arm64` / `x64`） | `cn.crossdesk.app` | [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **接続先ホスト** | CrossDesk Desktop 稼働中の Windows / macOS / Linux | — | [プロトコル・機能対応表](docs/UI_AND_PROTOCOL.md) |

## クイックスタート

リポジトリ取得後、サブモジュールを初期化します：

```sh
git submodule update --init --recursive
```

### 共通 C++17 エンジンの単体テスト実行

```sh
xmake f -m debug -y
xmake b uu_session_test && xmake run uu_session_test
```

### Android ビルド（Debug APK）

```sh
cd apps/android
./gradlew :app:assembleDebug
```

出力先：`apps/android/app/build/outputs/apk/debug/app-debug.apk`

### iOS ビルド（Xcode / `xcodebuild`）

`apps/ios/CrossDeskMobile.xcodeproj` を Xcode で開き、**Signing & Capabilities** で自身の開発チームを設定して `CrossDeskMobile` スキームをビルドします。コマンドラインからは以下でビルドできます：

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

ツールチェーン要件、シミュレータビルド、リリース署名、macOS デスクトップ版パッケージングの詳細は [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) を参照してください。

## ドキュメント一覧

| ドキュメント | 内容 |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | システム構成・リポジトリ構成・上流同期ポリシー・ライセンス方針 |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | 共通 C++17 セッションエンジン（`libs/uu_session`）・座標系・ジェスチャー・`ReleaseLedger`・490 プリセット生成パイプライン |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | 適応型 Liquid Glass デザインシステム・8 層セッション UI・IME 差分制御・CrossDesk プロトコル対応表 |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | 環境構築・各プラットフォームのビルド／テスト手順・生成スクリプト・サブモジュール運用 |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS 機能詳細・Xcode / シミュレータ / Xcode Cloud ビルドと検証手順 |
| [apps/android/README.md](apps/android/README.md) | Android 機能詳細・Gradle / NDK ビルド・MediaCodec・署名と APK 検証 |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS デスクトップ版の保守範囲・ネイティブデスクトップ表示・ローカル署名パッケージング |
| [localization/README.md](localization/README.md) | 12 言語ローカライズカタログとリソース生成ガイド |
| [CHANGELOG.md](CHANGELOG.md) | 変更履歴（上流 CrossDesk 同期内容を含む） |
| [PRIVACY.md](PRIVACY.md) | アプリ同梱のオフラインプライバシーポリシー |

## ライセンスと上流クレジット

CrossDesk Mobile は [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) に基づき、**GNU General Public License v3.0 only (`GPL-3.0-only`)** の下で提供されます（詳細は [LICENSE](LICENSE) を参照）。MiniRTC（`LGPL-3.0-only`）や OpenFEC（`CeCILL-C`）などのサードパーティコンポーネントは各ライセンスに従い、アプリ内の **設定 → このアプリについて** からオフラインで確認できます。
