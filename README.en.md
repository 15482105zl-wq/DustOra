<h1 align="center">DustOra</h1>

<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-TW.md">繁體中文</a>
</p>

**DustOra** is an Android input method based on Cyletix's [CyIME](https://github.com/Cyletix/CyIME). It runs on the [Rime](https://rime.im/) engine. Chinese Pinyin, Shuangpin, Wubi, stroke, Cangjie and Zhuyin, plus Japanese, English and Spanish, handwriting, voice and photo text recognition all run on the device. It also has live captions for people who are hard of hearing.

## Highlights

- **Everything works offline**: dictionaries, handwriting, speech recognition, photo text recognition and live captions all run on the phone. There is a single ARM64 package; voice, handwriting, prediction and translation models are not bundled — download the ones you need in "Extensions › Models", then they work offline.
- **Sentence models**: 9-key, 14-key, 26-key and Shuangpin all have sentence models, so you can type a whole sentence and pick words key by key.
- **One keyboard, many ways to type**: 26-key Pinyin, 9-key, 14-key; six built-in Shuangpin layouts plus your own; Wubi, stroke, Cangjie, Zhuyin; Japanese, English and Spanish.
- **Write several characters at once**: Chinese, English and Japanese handwriting in one go, math formulas recognized as LaTeX, S Pen support.
- **Live captions for people who are hard of hearing**: turns speech around you into captions, tells speakers apart, works during calls, and vibrates when someone says your name.
- **Put it where you want**: fixed, floating or split; the floating keyboard can be moved, resized and rotated; color themes, glass effect, your own picture as background.

## Download and install

Requires Android 9.0 (API 28) or later. Packages are ARM64 only.

1. Download from [Releases](https://github.com/15482105zl-wq/DustOra/releases). There is a single ARM64 package, `DustOra-<version>-arm64-v8a.apk`, without voice, handwriting or prediction models; download the models you need in "Extensions › Models" and they then work offline.
2. Enable **DustOra** in the system settings and make it the current keyboard.
3. Later updates: "Settings › About › Check for updates" downloads the package in chunks inside the app — it works on networks in mainland China too — and hands it to the system installer.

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
- Voice: offline on the device, models downloaded as needed. For Chinese, X-ASR is the recommended default (whole-sentence results with punctuation); download Paraformer to see text while you speak. SenseVoice covers multiple languages and is used for Cantonese and Japanese; Zipformer and other models are also available.
- Hold the space bar to talk: while speaking, swipe left to undo the last sentence, swipe right to send or start a new line, swipe up to cancel.
- Voice tidy-up: smart cleanup of spoken text (drops filler words, smooths sentences); words you correct by hand are remembered and applied next time; a space is added between Chinese and English automatically, and sentences are split after a full stop.
- Filter other voices (experimental, off by default): tries to recognize only your own voice and keep other people talking nearby out of the result.
- Photo text recognition: take a photo or pick an image from the clipboard panel and get the text, offline.

**Captions**

- Turns speech around you into live captions in Chinese, English or Japanese, split by speaker; speakers can be named.
- Floating captions over other apps, call captions, caption history (search, share, kept 3 days by default), vibration when someone says your name. Captions have their own launcher icon.

**Keyboard and look**

- Docked, floating or split. The floating keyboard can be moved, resized and rotated; on tablets, pull the handle on top of the docked keyboard to make it float.
- Letter layouts: QWERTY, Colemak, QWJRTK, DustOra10, a Typewise-style hexagon layout, or your own.
- Six built-in skins: Default black-and-white, iOS, Night Mech （夜光机械）, Liquid Glass （液态玻璃）, Aurora Gradient （极光渐变） and Ink Wash （水墨国风）; plus a glass effect, your own picture as background, and rounded / square / sharp key shapes.
- Rearrange the toolbar and menu by dragging; key sounds, vibration and swipe gestures are adjustable.
- Hardware keyboards: floating candidate bar, shortcut to switch languages.

**Clipboard and sync**

- Clipboard history, pinning, search, custom groups, export to TXT / Markdown / JSON; SMS codes show up in the candidate bar.
- Use a phone ZIP for Android migration or a [cross-device JSON file](docs/portable-backup.schema.json) to merge typing preferences, appearance and personal data separately. Enable “Include dictionaries and learning history” to export pinyin dictionaries, phrases, predictions and Rime selections.
- You can also upload and merge JSON backups manually via WebDAV. Files are unencrypted and exclude accounts, clipboard contents and local layouts. Apply imported pinyin dictionaries in Dictionary Management.

**Settings**

- Settings search (synonyms, typos, Traditional characters), device-based recommended setup, performance levels.
- Extensions: download schemes and models. Translation, live captions and contacts plugins ship preinstalled, and Lua plugins (`.xipk`) can be imported from files.
- The AI rewrite plugin installs from the plugin market: a local Qwen3-0.6B model runs offline with six actions — polish, fix typos, more formal, more casual, shorten, translate.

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

The offline build `assembleOffline` adds `app/src/offline/AndroidManifest.xml` on top of release to remove the `INTERNET` permission, so the OS forbids all network access: model/dictionary downloads, the extension store, update checks and clipboard sync are unavailable. Prepare the models you need beforehand; suited to high-sensitivity environments.

Tech stack: Kotlin · Jetpack Compose · Material 3 · librime (JNI / C++) · ONNX Runtime · sherpa-onnx · OpenCV

The source namespace `com.kingzcheung.xime`, plugin IDs, `xime.yaml` / `xime.custom.yaml` and the extension store protocol keep their early names; the install ID is `com.dustan.dustora`. See [docs/cyime-identity.md](docs/cyime-identity.md) (Chinese).

## More

- [User guide](docs/usage.md) (Chinese): where each feature is set and how to use it.
- [Contributing](CONTRIBUTING.md) (Chinese): open an issue first, then a minimal pull request.

## Credits

DustOra builds on the projects, data and models below. Thanks to all their authors. Full license texts and copyright notices ship in `app/src/main/assets/NOTICE.txt`, `app/src/main/assets/licenses/` and the NOTICE files next to each scheme. In the app, see "Settings › About › Open source licenses".

### Input engine

| Project | Author | Used for | License |
| --- | --- | --- | --- |
| [librime](https://github.com/rime/librime) (via [ximeiorg/librime](https://github.com/ximeiorg/librime)) | lotem (佛振) and the Rime community | Input engine | BSD-3-Clause |
| [librime-lua](https://github.com/hchunhui/librime-lua) | hchunhui | Lua scripts in schemes | BSD-3-Clause |
| [librime-octagram](https://github.com/lotem/librime-octagram) | lotem | 9-key grammar model | GPL-3.0 |
| [librime-predict](https://github.com/rime/librime-predict) | Rime | Prediction | BSD-3-Clause |
| [OpenCC](https://github.com/BYVoid/OpenCC) | BYVoid (Carbo Kuo) | Simplified/Traditional conversion | Apache-2.0 |
| [Boost](https://www.boost.org), [glog](https://github.com/google/glog), [yaml-cpp](https://github.com/jbeder/yaml-cpp), [LevelDB](https://github.com/google/leveldb), [marisa-trie](https://github.com/s-yata/marisa-trie), [Snappy](https://github.com/google/snappy) | Their authors | librime dependencies | BSL-1.0, BSD-3-Clause, MIT, BSD-3-Clause, BSD-2-Clause or LGPL-2.1, BSD-3-Clause |

### Dictionaries and tables

| Project | Author | Used for | License |
| --- | --- | --- | --- |
| [rime-wubi](https://github.com/kingzcheung/rime-wubi) (fork of [KyleBing/rime-wubi86-jidian](https://github.com/KyleBing/rime-wubi86-jidian)) | kingzcheung; KyleBing | Bundled Wubi 86 scheme and Wubi lookup in handwriting | Apache-2.0 |
| [rime-ice (雾凇拼音)](https://github.com/iDvel/rime-ice) | iDvel (Dvel) | Dictionary and schemes for full Pinyin, Xiaohe Shuangpin, 9 keys, 14 keys | GPL-3.0 |
| [RIME-LMDG (万象)](https://github.com/amzxyz/RIME-LMDG) | amzxyz | 9-key grammar model (download) | CC BY 4.0 |
| [rime-stroke](https://github.com/rime/rime-stroke) | 四季的風, 雪齋, Kunki Chou, 宋天 | Stroke scheme | LGPL-3.0 |
| [Cangjie5](https://github.com/Jackchows/Cangjie5) | Jackchows; 倉頡之友·馬來西亞 | Cangjie 5 table | MIT |
| [rime-cangjie](https://github.com/rime/rime-cangjie), [rime-bopomofo](https://github.com/rime/rime-bopomofo) | Rime | Reference for the Cangjie and Zhuyin schemes | LGPL-3.0 |
| [McBopomofo (小麦注音)](https://github.com/openvanilla/McBopomofo) | OpenVanilla | Taiwan words, readings and frequencies (Zhuyin, Traditional output, Cangjie ranking) | MIT |
| [rime-jaroomaji](https://github.com/lazyfoxchan/rime-jaroomaji) | lazy fox chan | Japanese schemes and dictionaries | Apache-2.0; dictionaries keep their own licenses: Mozc (BSD-style), JMdict / KANJIDIC2 (EDRDG, CC BY-SA 4.0) |
| [Sogou cell dictionaries](https://pinyin.sogou.com/dict/) | Sogou and dictionary authors | Topic dictionaries downloaded in the app straight from Sogou | Copyright of their authors |
| [rime-wubi98](https://github.com/cz-archive/rime-wubi98) | cz-archive | Wubi 98 (download) | GPL-3.0 |
| [ECDICT](https://github.com/skywind3000/ECDICT) | skywind3000 (Linwei) | Candidate gloss, English → Chinese | MIT |
| [CC-CEDICT](https://www.mdbg.net/chinese/dictionary?page=cc-cedict) | MDBG | Candidate gloss, Chinese → English | CC BY-SA 4.0 |
| [opus-mt-zh-en](https://huggingface.co/Helsinki-NLP/opus-mt-zh-en) | Helsinki-NLP | Reference translations of common phrases in the gloss (generated offline on a PC) | CC BY 4.0 |
| [FrequencyWords](https://github.com/hermitdave/FrequencyWords) | Hermit Dave | Spanish word list | Code MIT; lists CC BY-SA 4.0 |
| [ChaiPUA font](https://github.com/tansongchen/input) | Tan Songchen (tansongchen) | Shows Wubi radicals and other extension characters | Not stated in the font |
| [Plangothic](https://github.com/Fitzgerald-Porthmouth-Koenigsegg/Plangothic-Project) | Plangothic Project | Fallback glyphs (renamed CyIME Han Ext) so extension characters the phone font lacks (𰻝 biang…) show in candidates | SIL OFL 1.1 |

### Corpora (for CyIME's own models)

| Corpus | Author | Used for | License |
| --- | --- | --- | --- |
| [LCCC](https://github.com/thu-coai/CDial-GPT) (Large-scale Cleaned Chinese Conversation) | Tsinghua University CoAI group | 9-key phrase model, base prediction table, 26-key word frequencies | HF dataset card says MIT; the authors' README states research use only (the two disagree) |
| [OpenSubtitles](https://opus.nlpl.eu/OpenSubtitles/corpus/version/OpenSubtitles) (OPUS) | opensubtitles.org; OPUS | Spoken part of the 9-key phrase model | Not stated |
| [Tatoeba](https://tatoeba.org/) | Tatoeba contributors | English glide and next-word frequencies and word pairs (counts only) | CC BY 2.0 FR |
| [Taskmaster-1](https://github.com/google-research-datasets/Taskmaster) | Google | Spoken word pairs for English glide and next word (counts only) | CC BY 4.0 |
| [MathWriting](https://github.com/google-research/google-research/tree/master/mathwriting) | Google | Training the formula handwriting model | CC BY-NC-SA 4.0 |

### Speech, recognition and inference

| Project | Author | Used for | License |
| --- | --- | --- | --- |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | k2-fsa (Next-gen Kaldi) | Speech recognition, VAD and speaker runtime; ONNX exports of the voice models | Apache-2.0 |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | Microsoft | Inference for handwriting, prediction, text recognition | MIT |
| [Silero VAD](https://github.com/snakers4/silero-vad) | Silero | Voice activity detection | MIT |
| [SenseVoice](https://github.com/FunAudioLLM/SenseVoice) | Alibaba FunAudioLLM | Speech recognition (multilingual, whole sentences) | FunASR model license (attribution, keep the model name) |
| [Paraformer](https://github.com/modelscope/FunASR) | Alibaba DAMO Academy FunASR | Streaming Chinese-English recognition | Apache-2.0 |
| [Zipformer Chinese](https://github.com/k2-fsa/sherpa-onnx) | k2-fsa | Streaming Chinese recognition | Apache-2.0 |
| [X-ASR zh-en](https://huggingface.co/GilgameshWind/X-ASR-zh-en) | GilgameshWind | Chinese whole-sentence results (download) | Apache-2.0 |
| [ReazonSpeech k2 v2](https://huggingface.co/reazon-research/reazonspeech-k2-v2) | Reazon Research | Japanese recognition | Apache-2.0 |
| [3D-Speaker CAM++](https://github.com/modelscope/3D-Speaker) | Alibaba 3D-Speaker | Telling speakers apart in captions | Apache-2.0 |
| [PaddleOCR PP-OCRv5](https://github.com/PaddlePaddle/PaddleOCR), [RapidOCR](https://github.com/RapidAI/RapidOCR) | PaddlePaddle; RapidAI | Text recognition models and their ONNX versions | Apache-2.0 |
| [slimt](https://github.com/jerinphilip/slimt) | Jerin Philip; David Ventura | Offline translation engine | GPL-2.0 |
| [Firefox Translations models](https://github.com/mozilla/translations) | Mozilla | Offline Chinese-English translation (downloadable) | MPL-2.0 |
| [OpenCV](https://github.com/opencv/opencv) | OpenCV | Image processing for text recognition | Apache-2.0 |
| [KaTeX](https://github.com/KaTeX/KaTeX) | KaTeX authors | Rendering handwritten formulas | MIT |
| [UER-py](https://github.com/dbiir/UER-py) Chinese RoBERTa | UER team | 9-key sentence scoring (retired; the vocabulary still ships) | Apache-2.0 |
| [ochwpro](https://www.modelscope.cn/models/bikeand/ochwpro), [predictive-text-small](https://www.modelscope.cn/models/bikeand/predictive-text-small), [predictive-text-base](https://www.modelscope.cn/models/bikeand/predictive-text-base) | bikeand (ModelScope) | Chinese handwriting; prediction | ochwpro MIT; small Apache-2.0; base CC BY-NC-SA 4.0 |

### Android libraries

[Kotlin](https://kotlinlang.org), [Jetpack Compose and AndroidX](https://developer.android.com/jetpack/androidx) (including CameraX and Room), [Material Components](https://github.com/material-components/material-components-android), [OkHttp](https://github.com/square/okhttp), [Coil](https://github.com/coil-kt/coil), [kaml](https://github.com/charleskorn/kaml), [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization), [ZXing](https://github.com/zxing/zxing) (pairing QR codes), [exp4j](https://github.com/fasseg/exp4j) (calculator) and [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) are Apache-2.0; [LuaJ](https://github.com/luaj/luaj) (plugin runtime) is MIT; [sora-editor](https://github.com/Rosemoe/sora-editor) (scheme file editor) is LGPL-2.1.

### Design references

CyIME's interaction, look and key layouts drew on these products and schemes:

- [Samsung Keyboard](https://www.samsung.com/): overall keyboard interaction and look.
- [Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin): keyboard interaction and look, such as the large-screen toolbar.
- [Typewise](https://www.typewise.app/): hexagon layout.
- [Colemak](https://colemak.com/) (Shai Coleman): the Colemak letter layout.
- [Shoudao Shuangpin (首道双拼)](https://sspai.com/post/108949): the Shoudao key map.
- Xiaohe ([flypy.cc](https://flypy.cc/)), Ziranma, Zhineng ABC, Pinyin Jiajia and Microsoft Shuangpin: the built-in Shuangpin key maps.
- [Trime](https://github.com/osfans/trime) and [fcitx5-android](https://github.com/fcitx5-android/fcitx5-android): how other Rime-based Android input methods do things, used for comparison.

## License

[GPLv3](LICENSE). DustOra has been modified from [CyIME](https://github.com/Cyletix/CyIME) since 2026-12-11; CyIME has been developed independently on the basis of [Xime](https://github.com/ximeiorg/Xime) (GPL-3.0) since 2026-09-21, and the original copyright notices in the source files are kept. Third-party components, data and models are distributed under their own licenses, listed in the credits above and in `app/src/main/assets/NOTICE.txt`. Note that the formula handwriting model's training data (MathWriting, CC BY-NC-SA 4.0) may not be used commercially.
