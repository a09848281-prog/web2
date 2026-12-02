# Network Mapper Android

Remote Camera Web2から分離した、独立Android Network Mapperプロジェクトです。

## v0.1.0の機能

- 現在アクティブなWi-Fiに接続している場合だけ手動探索
- ConnectivityManager / LinkPropertiesによるIPv4・サブネット・デフォルトゲートウェイ取得
- 最大512個のIPv4ホストを対象に主要TCPポートを確認
- mDNSサービス探索
- SSDP / UPnP探索と、応答元と同じLAN IPにあるHTTP機器説明の読み取り
- 取得できた機器名、メーカー、機種、OS候補、サービス、ポートを表示
- ツリー型＋トポロジー概略のネットワークマップ
- 機器一覧とタップ操作で開く詳細情報
- 自動スキャン・バックグラウンド監視なし

## ビルド

リポジトリルートから network-mapper-android に移動して、次を実行します。

    gradle --no-daemon :app:testDebugUnitTest assembleDebug

生成APK：

    network-mapper-android/app/build/outputs/apk/debug/app-debug.apk

GitHub Actionsの「Network Mapper Android Build」からもAPK Artifactを取得できます。

## 分離設計

- Gradleルート：network-mapper-android/
- Android namespace / applicationId：jp.a09848281.networkmapper
- 既存リモートカメラ：android/ / jp.a09848281.remotecamera
- 専用CI：.github/workflows/network-mapper-android.yml
- Firebase、GAS、Sheets、VPS、外部APIは使用しません。
- 既存のandroid/、Web/PWA、GAS、既存ビルドWorkflowは変更しません。

## 正確性と制限

このバージョンはAndroid一般アプリから取得可能な範囲の診断です。「Wi-Fi内の全端末を必ず検出」「全端末の正確な機種名取得」は保証できません。

- ICMP/TCPに応答しない端末、クライアント分離、ゲストWi-Fi、ファイアウォール配下は検出されないことがあります。
- 他端末のMACアドレスやARPキャッシュ全体を常に取得できるわけではありません。/proc/net/arpが読めた場合だけMACを表示します。
- メーカー・機種・OSは、UPnP説明、mDNS名、サービス応答などが公開される場合だけ推定します。ポート番号だけで正確な機種を断定しません。
- マップはルーターを基点にした論理的な概略図です。端末間の物理配線やスイッチ内部の接続ポートは取得できません。
- TCP探索は一般的なポートに限定し、全TCP/UDPポートは走査しません。mDNS/SSDPは機器発見用のマルチキャストUDPです。
- IPv6探索、モバイル通信、VPN、外部インターネット全体のスキャンは対象外です。
- SSID・Wi-Fiパスワードは読み取り・保存しません。外部サービスへ探索データを送信しません。
- UPnP機器説明はSSDP応答元と同じLAN IPのHTTP URLだけを読み取ります。

## Androidバージョン

- minSdk 26 / targetSdk 35。
- Android 17（API 37）以降をtargetSdk 37以上で対象にする場合、ローカルネットワーク通信の実行時権限ACCESS_LOCAL_NETWORKへの対応が必要です。targetSdkを引き上げる際に権限フローを追加してください。
