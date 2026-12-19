# 真分离声纹（VoxLock）评估与接入方案

> 2026-12-20 起已弃用：boss 定「过滤旁人声音」走 CAM++ 声纹门（0.75 秒认人、按段比对），
> VoxLock 接入代码与模型条目已从 2.0.24 移除，本文只留评估记录，不再是现行方案。

日期：2026-12-19。基线：dad7f1d（2.0.24 第一批）。
结论先行：**能做，但不能在这一轮直接接进听写上线。** 路线定为「整句/分段离线缓冲后隔离再识别」，
不走 online 无样本流式。阻塞是引擎大版本升级未经编译/真机验证（本机无 JDK、任务不许推送走 CI）、
模型约 74 MiB、手机 CPU 耗时未知、开关界面需先出模板给 boss 定。本文给出证据、可执行原型和接入清单。

## 需求口径

- 像豆包：旁边人说话或电影同时响，只输入拿手机、离手机最近、声音最大的人。
- 不预录声纹；别人拿手机也能用（参考声每次现选，不存个人声纹）。
- 段落级整段丢弃不够：重叠说话时要把目标人的声音从混合音频里分离出来再识别，
  不是把整段判给某个人后丢弃/保留。

## 现行语音链路（dad7f1d 实查）

- 录音在主进程采集，PCM 经 AIDL 推给 :asr 进程的 `AsrInferenceService`；
  `OfflineAsrBackend.start()` 每次会话把整句定稿等设置同步过去。
- :asr 里 `LocalSpeechSession.acceptPcm()` 收 16 kHz 16 位单声道 PCM，
  `SpeechSegmenter` + Silero VAD 切段；流式模型（Paraformer/Zipformer）边说边出预览，
  停顿/结束时 SenseVoice（或 X-ASR）整段/整句定稿，整句定稿时保留全程原始音频结束时重识别。
- 引擎：`app/build-logic/tasks-speech.gradle.kts` 钉死官方 sherpa-onnx **1.13.8**
  static-link-onnxruntime AAR（sha256 b22c3fc1…），只为去掉 x86 的重复 libonnxruntime.so 做过重打包。
  `SherpaSpeechEngine` 用 OnlineRecognizer / OfflineRecognizer / Vad；
  字幕说话人区分用 `SpeakerEmbeddingExtractor`（3D-Speaker CAM++ 中文，模型目录
  `speaker-campplus-zh`，28,281,139 字节，按需下载，Apache-2.0）。
- 模型下载机制现成：`BuiltinModelCatalog` 登记 ModelInfo（文件 URL + sha256 + 大小 + 镜像），
  `ModelManager` 下载校验，落到 filesDir/models/<id>/；语音页已有「没下载先确认下载」先例
  （高准确模式 X-ASR 约 136 MB、智能整理 Qwen3 约 397 MB）。
- 现状没有目标说话人分离：字幕的 SpeakerTracker 是段落级归属（整段判给一个人），
  正是需求说不够的那种；听写对重叠人声没有任何处理。

## 官方证据（2026-12-19 联网核实）

### VoxLock（目标说话人提取，真分离）

- 官方页：https://k2-fsa.github.io/sherpa/onnx/speech-enhancement/voxlock.html
- Apache-2.0；两个 ONNX 模型：enroll（对 3 秒参考声跑一次）+ chunk（逐块跑、带 LSTM 状态）；
  原生 16 kHz，512 点 FFT 窗、128 点 hop、每块 100 帧；sherpa-onnx 内支持 offline 与 online 两种。
- 无参考样本时：
  - **offline**：自动选输入前 15 秒里最响的 3 秒当目标说话人，并**从第一个样本起隔离**；
    输入不足 3 秒则原样返回（别人声音还在）。
  - **online**：先**原样透传**，累积高于估计噪声底 10 dB 的 10 ms 帧满 3 秒（300 帧）后才开始隔离，
    完成注册的那一次 run 仍返回未隔离音频；帧不够则一直不隔离。
    也就是说 online 无样本首段必然泄漏，不能说成从第一字就干净。
- 有参考样本：至少 3 秒目标声，长文件取前 30 秒里最响 3 秒，从头隔离。
  C/C++ 有 `SetVoiceSample` 内存 PCM 注册；**Kotlin/Java API 没有**（2.0.4 源码
  `sherpa-onnx/kotlin-api/OfflineSpeechDenoiser.kt` 实查：只有 voiceSample 文件路径字段）。
  所以 Android 上「现选参考」只能靠 offline 无样本自动选，或自己把选出的 3 秒写成 wav 文件再传路径。
- 引入版本：sherpa-onnx **2.0.1** 起（上游 README 与 CHANGELOG #4085/#4107，含 Java/Kotlin API）；
  现行 1.13.8 没有 VoxLock，**必须升级引擎**。最新版 2.0.4（2026-12-09），
  static-link AAR 42,076,452 字节，sha256 0a8a733a…（1.13.8 同款 AAR 38,691,998 字节，约 +3.4 MB）；
  Android arm64-v8a 在官方 AAR 覆盖内。2.0.0/2.0.1 CHANGELOG 未见 Kotlin 识别 API 破坏性变更
  （2.0.0 移除 espeak-ng/piper-phonemize，与本项目无关），但这只是文本证据，不等于编译/真机已验。
- 模型大小（GitHub Release API 实查）：
  - sherpa-onnx 官方包 `sherpa-onnx-voxlock-int8.tar.bz2` 72,508,647 字节，
    sha256 bcb947f9…，含 enroll.onnx + chunk_int8.onnx + 中英测试 wav。
  - 上游单文件（arbazsiddiqui/voxlock `sherpa-onnx-models-v2`，VoxLock 1.2.0）：
    voxlock_enroll.onnx 21,024,406 字节 sha256 850ed19e…；
    voxlock_chunk_int8.onnx 56,561,266 字节 sha256 2d1716a0…；合计 77,585,672 字节（约 74 MiB）。
  - fp16 一对约 47 MB 但上游实测 CPU 更慢（163% vs int8 110%，20 ms 块单线程 Xeon）；
    int8 是 CPU 推荐档。模型只能按需下载，不能进安装包。
- 性能（上游 README，Xeon 单线程 int8）：80 ms 块 RTF 0.61、40 ms 块 0.77、20 ms 块 1.10。
  手机 arm64 未知；听写还要同时跑流式 ASR + 定稿，离线缓冲跑隔离可避开与预览抢 CPU，
  但结束等待会变长，必须真机量。

### 说话人分离（diarization）为什么不够

- 官方：https://k2-fsa.github.io/sherpa/onnx/speaker-diarization/index.html
  pyannote segmentation-3.0（MIT，归档 6,958,444 字节）+ 声纹 embedding
  （如 3D-Speaker eres2net base 39,593,762 字节，或已在目录里的 CAM++ 28,281,139 字节）
  + 聚类，输出「谁在何时说话」的段。Android arm64 有官方 APK，1.13.8 已支持。
- 它只切段归属，不分离波形：两人重叠的那一段音频仍是混合声，拿去识别照样串字；
  整段丢弃还会把目标人重叠部分一起丢掉。需求明确不要这个，故不采用。
  它最多可作参考声选取的辅助（挑最响说话人的干净段），第一版不需要。

## 方案定版：离线缓冲隔离，不走 online

听写开启「只听拿手机的人」后（可选开关，默认关）：

1. 录音全程缓冲原始 PCM（整句定稿已有 sessionAudio 机制，隔离开启时强制缓冲，
   不依赖整句定稿开关）；流式预览**压住不显示**（只显示聆听状态），
   因为预览听的是未隔离音频，旁边人的话会先上屏，事后改掉也算泄漏。
   这是与豆包式边说边出字的取舍，必须 boss 定：要么接受说完才出字，要么接受首段预览泄漏。
2. 停顿定稿/结束时，对整段（或整句）音频跑 OfflineSpeechDenoiser（VoxLock int8，无 voiceSample）：
   自动选前 15 秒最响 3 秒为目标人——即离手机最近、声音最大的人，不预录、换人拿手机自动换目标——
   从头隔离，再把隔离后音频交给现有 SenseVoice/X-ASR 定稿链路。
3. 失败回退原识别：模型没下载、隔离抛错/超时、输出为空或长度异常时，
   用原始音频走原定稿，绝不因为隔离失败丢字；日志只记走了哪条路和耗时，不记文字。
4. 短句边界：整段不足 3 秒时 offline 原样返回，隔离等于没开。
   缓解办法（第二步再做）：把本次会话已缓冲音频拼到 3 秒以上再选参考，
   或用自己选出的最响 3 秒写临时 wav 作 voiceSample 隔离短段；
   第一版必须在开关说明里写清「说满约 3 秒才生效，太短的一句可能混入旁人声音」。
5. 最响不等于拿手机的人：电影声比说话人还响时，自动参考会选错人，整段会被隔离成电影声。
   这是无预录方案的固有风险，真机验收必须包含「电影声大过人声」场景；
   若常选错，再考虑用 CAM++ embedding + 响度/近场特征辅助选参考段（写 wav 传 voiceSample）。

不采用 online 的理由：无样本首 3 秒透传泄漏（官方明示），且 Kotlin 无 SetVoiceSample，
没法在注册完成后回头重处理首段而不自己缓冲——既然都要缓冲，offline 一条路更简单且从头干净。

## 接入清单（下一轮，顺序不可乱）

1. 引擎升级单独一轮：tasks-speech 换 2.0.4 AAR + sha256，保留 x86 去重打包逻辑；
   先只升引擎、隔离开关不存在，CI 编译 + 相关单测 + boss 真机验原有听写/字幕不回退。
   升级与新功能不许同一轮，出了问题分不清是谁的。
2. 模型目录加 `voxlock-int8`（enroll + chunk_int8 两文件，URL/sha256/大小按上表，
   Category 用 SPEAKER），按需下载，不进安装包、不进完整版内置清单（74 MiB 太大，先只下载）。
3. 设置：语音页加开关（默认关），没下载时先确认下载约 74 MB（照高准确模式先例）；
   界面先出模板给 boss 点头再写代码（常驻规矩）。
4. 通路：SettingsPreferences 存开关 → OfflineAsrBackend.start() 同步 →
   AIDL 加 setSpeakerIsolation → AsrInferenceService 传 LocalSpeechSession；
   隔离器在 :asr 进程内懒加载、空闲阶梯释放，失败回退原音频。
5. LocalSpeechSession：隔离开启时强制缓冲、压预览、定稿前隔离、超时预算单列
   （隔离耗时 + 定稿耗时，finishTimeoutMs 同步放大）。
6. 单测：开关默认关、失败回退、短音频不隔离、预览压制、参考选取策略；
   编译验证走 CI（本机无 JDK）。
7. 真机验收（boss 手机）：旁边人同时说话、电影同时响、换人拿手机、短句、
   电影声大过人声、长句结束等待时长、发热/耗电。

## 本轮交付与阻塞

- 交付：本文 + `tools/voxlock_prototype.py`（电脑端可执行原型：
  sherpa-onnx Python offline 无样本隔离，量 RTF、看最响 3 秒落点；
  先用官方测试 wav 或自录混合音频验效果，再决定是否值得升引擎）。
- 没接进听写的原因：引擎 1.13.8→2.0.4 是大版本升级，本机无 JDK 无法编译验证、
  任务不许推送走 CI；开关界面需模板先行；手机 CPU 耗时与选错人概率无真机数据。
  在这三样齐之前把未验证的引擎升级 + 74 MiB 模型塞进听写链路，不安全。
- 未解决：短句（<3 秒）隔离、电影声大过人声时选错目标、预览压制与边说边出字的取舍、
  隔离后音频对 SenseVoice/X-ASR 字错率的影响（隔离可能伤目标声，需 A/B）。

## 落地状态（2026-12-19，boss 已批准做进去）

已按上面定版路线实现（未推送）：

- 引擎升 sherpa-onnx 2.0.4 static-link AAR（sha256 0a8a733a…，按官方 Release
  文件实算），保留 x86 去重打包逻辑。
- 模型目录加 `voxlock-int8`（enroll 21,024,406 字节 sha256 850ed19e… +
  chunk_int8 56,561,266 字节 sha256 2d1716a0…，合计约 74 MiB，Category=SPEAKER），
  按需下载，不进安装包、不进完整版内置清单。
- 语音设置现有样式加「只听拿手机的人」开关，默认关；没下载先确认下载约 74MB；
  说明写清停顿/说完才出字、说满约 3 秒才生效、太短可能混入旁人声音。
- 通路：SettingsPreferences → OfflineAsrBackend.start() 同步 →
  AIDL `setSpeakerIsolation` → AsrInferenceService 懒加载 VoxLock 隔离器
  （空闲随语音模型阶梯释放）→ LocalSpeechSession。
- LocalSpeechSession：隔离开启强制全程缓冲、压预览（含滚动预览）、
  停顿/结束定稿前 offline 无样本隔离、整段重识别前整段隔离再切块、
  不和未隔离预览融合/兜底、最后一句保险定稿；失败/超时/异常/输出异常
  一律回退原音频；日志只记 outcome 与耗时，不记文字。
- NOTICE 与关于页补 VoxLock Apache-2.0；单测 SpeakerIsolationTest 覆盖
  回退、短句、超时、压预览、隔离音频进定稿、关开关行为不变。

待验：本地编译/单测、真机（旁边人同时说话、电影同时响、换人拿手机、短句、
电影声大过人声、长句结束等待、发热/耗电、原有听写/字幕不回退）。
