# JPEmu for Android

**English** — A free emulator launcher for Android, focused on playing. It runs your own games with libretro cores, using on-screen touch buttons or a gamepad.

- **Download:** https://jpemu-project.github.io/en/android/ (Android 8.0 or later, 64-bit ARM)
- **29 systems:** NES, Famicom Disk System, SNES, Nintendo 64, 64DD, GameCube, Wii, Game Boy, Game Boy Color, Game Boy Advance, Nintendo DS, Nintendo 3DS, Virtual Boy, Genesis / Mega Drive, 32X, Master System, Game Gear, SG-1000, Saturn, Dreamcast, TurboGrafx-16 / PC Engine, SuperGrafx, Neo Geo Pocket, Neo Geo Pocket Color, WonderSwan, WonderSwan Color, PlayStation, PlayStation 2, PSP
- **7 themes, 16 languages**
- **Not included:** ROMs, BIOS files and cores. Use your own game and BIOS files (some systems need a BIOS). Cores are downloaded from libretro (buildbot.libretro.com) the first time you play.
- **Release notes:** https://jpemu-project.github.io/en/android/releases/
- **Windows version:** https://github.com/jpemu-project/JPEmu-Renamer

---

ゲームの起動に特化した、JPEmu の Android 版です。libretro のコアでゲームを遊べます。

ダウンロード：https://jpemu-project.github.io/android/ （Android 8.0 以降・64bit）

Windows 版：https://github.com/jpemu-project/JPEmu-Renamer

- 機種を追加して、機種ごとに ROM のフォルダを選びます（フォルダの名前や場所は自由です）
- ゲームはファイルの名前のまま一覧に出ます。名前をそろえるのは Windows 版の JPEmu Renamer で行い、Android 版は遊ぶことに絞っています
- コアは、初めて遊ぶときに libretro の配布元（buildbot.libretro.com）からダウンロードします。アプリには入っていません
- 画面のタッチボタンと、Bluetooth などのゲームパッドで遊べます。2台つなぐと、先に押したほうが1人目になります。SELECT＋START の同時押しでメニューが開きます
- バッテリーバックアップは自動で保存します。クイックセーブ／クイックロードもできます
- 遊んでいる最中のメニューから、アプリの中の音量を変えられます（スマホの音量に掛け合わせます。全部のゲームで共通です）
- 遊んでいる最中のメニューから、チートコードを入れられます。コード集は入っていません。PCエンジン・ネオジオポケット・バーチャルボーイ・ドリームキャスト・PS2・3DS は、コアが対応していないため使えません。ゲームキューブと Wii には、まだ対応していません
- ディスクシステムには BIOS（disksys.rom）、セガサターンには BIOS（saturn_bios.bin）が要ります。初めて遊ぶときに、ご自身のファイルを選びます。ディスクの面は、遊んでいる最中のメニューから入れ替えます
- スキン（テーマ）は Windows 版と同じ7種類、言語は16言語です。どちらも設定で選べます

ROM・BIOS は含みません。

## 対応している機種

ファミコン、ディスクシステム、スーパーファミコン、ニンテンドウ64、64DD、ゲームキューブ、Wii、ゲームボーイ、ゲームボーイカラー、ゲームボーイアドバンス、ニンテンドーDS、ニンテンドー3DS、バーチャルボーイ、メガドライブ、スーパー32X、マスターシステム、ゲームギア、SG-1000、セガサターン、ドリームキャスト、PCエンジン、PCエンジン スーパーグラフィックス、ネオジオポケット（カラー）、ワンダースワン（カラー）、プレイステーション、プレイステーション2、PSP

## 作り方

- JDK 17 と Android SDK（NDK 27.0.12077973、CMake 3.22.1）が要ります
- `gradlew assembleRelease` で `app/build/outputs/apk/release/` に apk ができます
- 署名の鍵は `keystore.properties`（リポジトリには入れない）に書きます

```
storeFile=C:/path/to/release.jks
storePassword=...
keyAlias=jpemu
keyPassword=...
```

## 版を上げるとき

- `app/build.gradle.kts` の `appVersion` を上げます。versionCode はここから作るので、前の版に上書きインストールできます
- 署名の鍵は、いつも同じものを使います。鍵が変わると上書きできず、利用者の設定とセーブが消えます
- 公式サイトの `android/latest.json` の `version` も上げます。アプリはこれを見て、新しい版を知らせます

## ライセンス

GPL-3.0-or-later
