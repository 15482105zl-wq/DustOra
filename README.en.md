<h1 align="center">DustOra</h1>

<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-TW.md">繁體中文</a>
</p>

**DustOra** is an Android input method based on Cyletix's [CyIME](https://github.com/Cyletix/CyIME). It runs on the [Rime](https://rime.im/) engine. Chinese Pinyin, Shuangpin, Wubi, stroke, Cangjie and Zhuyin, plus Japanese, English and Spanish, handwriting, voice and photo text recognition all run on the device. It also has live captions for people who are hard of hearing.

## Highlights

- **Everything works offline**: dictionaries, handwriting, speech recognition, photo text recognition and live captions all run on the phone. The full package works offline right after install.
- **Sentence models**: 9-key, 14-key, 26-key and Shuangpin all have sentence models, so you can type a whole sentence and pick words key by key.
- **One keyboard, many ways to type**: 26-key Pinyin, 9-key, 14-key; six built-in Shuangpin layouts plus your own; Wubi, stroke, Cangjie, Zhuyin; Japanese, English and Spanish.
- **Write several characters at once**: Chinese, English and Japanese handwriting in one go, math formulas recognized as LaTeX, S Pen support.
- **Live captions for people who are hard of hearing**: turns speech around you into captions, tells speakers apart, works during calls, and vibrates when someone says your name.
- **Put it where you want**: fixed, floating or split; the floating keyboard can be moved, resized and rotated; color themes, glass effect, your own picture as background.

## Download and install

Requires Android 9.0 (API 28) or later. Packages are ARM64 only.

1. Download from [Releases](https://github.com/15482105zl-wq/DustOra/releases). Both packages are built from the same source and differ only in the bundled offline models:
   - **Lite** `DustOra-<version>-arm64-v8a.apk`: no voice, handwriting or prediction models; download them in "Extensions › Models" when needed.
   - **Full** `DustOra-<version>-full-arm64-v8a.apk`: bundles the SenseVoice voice model, handwriting, speaker, prediction and 9-key phrase models, so it works offline right away. The streaming Paraformer model is not bundled; download it in the app if you want text while you speak.
2. Enable **DustOra** in the system settings and make it the current keyboard.
3. Later updates: "Settings › About › Check for updates" downloads the same edition (lite or full) from this repo's Releases and hands it to the system installer.

**Official packages**: DustOra is only released from this repo's [Releases](https://github.com/15482105zl-wq/DustOra/releases), package name `com.dustan.dustora`.
Official signing certificate SHA-256: `C9:5A:56:36:C8:09:2F:C4:E5:11:30:E6:D6:CF:9E:90:7E:08:E8:55:90:02:6C:ED:3E:5F:5A:AC:69:1B:B5:63`.

> On phones with Google services (Samsung, global models), apps from developers not registered with Google need a one-time "advanced flow" to install from 2027. Phones sold in mainland China and adb installs are not affected. See [Google developer verification](docs/android-developer-verification.md) (Chinese).

> Moving from an older install: DustOra's install ID is `com.dustan.dustora`, so Android treats DustOra as a new app. It can sit side by side with the old `com.kingzcheung.xime` and CyIME `com.cyletix.cyime`, and old data is not carried over.

## Features

Features marked "off by default" have to be turned on in the settings.

**Chinese**

- Full Pinyin on 26 keys, 9 keys and 14 keys, with the rime-ice dictionary. The 9-key keyboard can download a phrase model and a grammar model and picks words key by key in long sentences.
- Shuangpin: built-in Xiaohe, Shoudao, Ziranma, Zhineng ABC, Pinyin Jiajia and Microsoft layouts. Copy and edit them or build your own. Every Shuangpin scheme has a 14-key version; Xiaohe, Shoudao and your own schemes also have a 9-key version (off by default).
- Stroke, Cangjie 5, Quick (Sucheng) and Zhuyin (Dachen keyboard) are bundled; Wubi 86 and Wubi 98 download from "Extensions › Schemes" (about 2 MB). Turn them on in "Languages and schemes".
- Traditional Chinese output (Taiwan forms), fuzzy Pinyin, rare characters, mixed Chinese-English input and Chinese glide typing, all off by default.
- Candidates can show Pinyin or a Chinese/English gloss. The 26-key keyboard corrects extra or missing letters without putting the correction first.
- Dictionary page: your own phrases, import TXT / Sogou / QQ / Rime dictionaries, removed candidates, word lookup. Topic dictionaries for anime, games, programming, math and more (off by default).
- Word choice is checked against fixed test sets drawn mainly from public SMS and chat corpora. They are only used for scoring, never for training or tuning.
- Every change to the dictionary, decoder or ranking is compared with the previous version on both top-1 accuracy and time per key; if either falls outside the allowed range, it is not merged.

**Other languages**

- English: word completion and glide typing.
- Japanese: romaji on 26 keys and a kana keyboard, with the rime-jaroomaji dictionaries.
- Spanish: ñ key, accented letters on long press, word completion (off by default).

**Handwriting, voice, text recognition**

- Handwriting: Chinese, English, Japanese (kana and kanji) and math formulas (recognized as LaTeX). Chinese, English and Japanese accept several characters at once. S Pen is supported.
- Voice: offline on the device. New installs use SenseVoice (punctuation, whole-sentence results). Download Paraformer to see text while you speak; Zipformer, X-ASR and Japanese models are also available. Hold the space bar to talk.
- Photo text recognition: take a photo or pick an image from the clipboard panel and get the text, offline.

**Captions**

- Turns speech around you into live captions in Chinese, English or Japanese, split by speaker; speakers can be named.
- Floating captions over other apps, call captions, caption history (search, share, kept 3 days by default), vibration when someone says your name. Captions have their own launcher icon.

**Keyboard and look**

- Docked, floating or split. The floating keyboard can be moved, resized and rotated; on tablets, pull the handle on top of the docked keyboard to make it float.
- Letter layouts: QWERTY, Colemak, QWJRTK, DustOra10, a Typewise-style hexagon layout, or your own.
- Color themes, glass effect, your own picture as background, rounded / square / sharp key shapes.
- Rearrange the toolbar and menu by dragging; key sounds, vibration and swipe gestures are adjustable.
- Hardware keyboards: floating candidate bar, shortcut to switch languages.

**Clipboard and sync**

- Clipboard history, pinning, search, custom groups, export to TXT / Markdown / JSON; SMS codes show up in the candidate bar.
- Use a phone ZIP for Android migration or a [cross-device JSON file](docs/portable-backup.schema.json) to merge typing preferences, appearance and personal data separately. Enable “Include dictionaries and learning history” to export pinyin dictionaries, phrases, predictions and Rime selections.
- You can also upload and merge JSON backups manually via WebDAV. Files are unencrypted and exclude accounts, clipboard contents and local layouts. Apply imported pinyin dictionaries in Dictionary Management.

**Settings**

- Settings search (synonyms, typos, Traditional characters), device-based recommended setup, performance levels.
- Extensions: download schemes and models. Translation, live captions and contacts plugins ship preinstalled; AI rewrite and more can be installed from the plugin market, or import Lua plugins (`.xipk`).

## Build

```bash
# Clone with submodules
git clone --recursive https://github.com/15482105zl-wq/DustOra.git

# Or, in an existing clone
git submodule update --init --recursive

# Debug / release
./gradlew assembleDebug
./gradlew assembleRelease

# Offline build (high-sensitivity environments): same as release, but without the INTERNET permission
./gradlew assembleOffline
```

Needs JDK 17 and NDK `29.0.14206865`. The build downloads rime-ice, the Japanese dictionaries, the stroke and Cangjie tables and the sherpa-onnx runtime, checks them against recorded SHA-256 digests and packs them into the APK. Version rules in [docs/packaging.md](docs/packaging.md) (Chinese).

The offline build `assembleOffline` adds `app/src/offline/AndroidManifest.xml` on top of release to remove the `INTERNET` permission, so the OS forbids all network access: model/dictionary downloads, the extension store, update checks and clipboard sync are unavailable. Pair it with the full offline-model package; suited to high-sensitivity environments.

Tech stack: Kotlin · Jetpack Compose · Material 3 · librime (JNI / C++) · ONNX Runtime · sherpa-onnx · OpenCV

The source namespace `com.kingzcheung.xime`, plugin IDs, `xime.yaml` / `xime.custom.yaml` and the extension store protocol keep their early names; the install ID is `com.dustan.dustora`. See [docs/cyime-identity.md](docs/cyime-identity.md) (Chinese).

## More

- [User guide](docs/usage.md) (Chinese): where each feature is set and how to use it.
- [Contributing](CONTRIBUTING.md) (Chinese): open an issue first, then a minimal pull request.

