package com.kingzcheung.xime.model

/** Optional scoring resources; ordinary Chinese dictionaries do not depend on these downloads. */
object CandidateModelCatalog {
    const val GRAMMAR = "t9-grammar"
    const val SENTENCE = "t9-sentence"
    const val NGRAM = "t9-ngram"
    const val NGRAM_SMALL = "t9-ngram-small"
    const val NGRAM_LITE = "t9-ngram-lite"
    // 2.0.64 新整句引擎（v11）四档用独立 ID，和现行三档分开存、分开更新，开关默认关；
    // 不复用旧 ID，免得网上目录把 v11 版塞进旧档、Wi-Fi 下静默换代（见 RemoteModelVersions 代际过滤）。
    const val NGRAM_V11_LITE = "t9-ngram-v11-lite"
    const val NGRAM_V11_SMALL = "t9-ngram-v11-small"
    const val NGRAM_V11_ENHANCED = "t9-ngram-v11-enhanced"
    const val NGRAM_V11_FLAGSHIP = "t9-ngram-v11-flagship"
    /** 长句第二意见：独立可选组件，只在新整句引擎和第二意见开关都打开时装进 rime/t9_second.onnx。 */
    const val SECOND_OPINION = "t9-second"
    /** 现行整句模型的几档，写同一套 rime/t9_ngram.lm + t9_rerank.onnx + t9_rerank.vocab，只用一档。 */
    val NGRAM_TIERS = listOf(NGRAM, NGRAM_SMALL, NGRAM_LITE)
    /** 新整句引擎的四档，写同一套 rime 文件，只用一档；顺序由小到大。 */
    val NGRAM_TIERS_V11 = listOf(NGRAM_V11_LITE, NGRAM_V11_SMALL, NGRAM_V11_ENHANCED, NGRAM_V11_FLAGSHIP)
    /** 两代整句档位全集（不含第二意见，它不是一档整句模型）。 */
    val ALL_SENTENCE_TIERS = NGRAM_TIERS + NGRAM_TIERS_V11
    private const val RELEASE = "https://github.com/Cyletix/CyIME/releases/download/models/"
    private const val SOURCE = "https://raw.githubusercontent.com/Cyletix/CyIME/6cc85b1c08a90a68eca0bd8d018fdb33e7e3d791/app/src/main/assets/rime_chinese/"
    private fun rerankVocab() = ModelFile(
        "t9_rerank.vocab",
        RELEASE + "t9_rerank-v1.vocab",
        "19dcc77a208c458ef8a17593e642fb2ab560e6f2bbbef6f3190acbcb7826da43",
        32005L,
        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-v1.vocab"),
    )

    val models = listOf(
        // 2026-12-10 整句大升级：词组 N-gram（v10d / 音节冲突加权 Stolcke V3 v10e）+ 树注意力前缀复用 INT8 神经重排（t9_rerank.onnx）。
        // 引擎按方案的 t9/ngram_model 在 rime 用户目录找 t9_ngram.lm，停顿重排同目录热加载 t9_rerank.vocab + t9_rerank.onnx；
        // 各档首个文件保持为唯一的 t9_ngram.lm（供 activeVariant 区分当前生效档位），完整发布包默认内置 v10d-dr5pro。
        ModelInfo(NGRAM, "整句模型(完整，214 MB)", "九键、14 键、26 键、双拼通用：完整词组模型配最新 8 层树注意力重排（默认推荐这一版），长句首选显著提升；详情页另有 6 层旧版变体可选。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v10d-r6pro", size = "213.6 MB", changelog = "最新 8 层 · 推荐（默认打勾）：完整 v10d 词组模型配 8 层树注意力神经重排，长句最准。只下载打勾的这一版，不会连带下载下面的 6 层旧版。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-model-v10d-p1e-08.c3.lm",
                    "1e213c5513247a14eac69d4c18e1d14838caba7700840ffbf8ada6635e8ce751", 190158296L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-model-v10d-p1e-08.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-r6-pro.onnx",
                    "0ee576ef717815dea1e823c826df9e6fdfa3b34741c23f2174036ed7678ae6b1", 33757851L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-r6-pro.onnx")),
            )),
            ModelVersion(version = "v10d-dr5pro", variantOf = "v10d-r6pro", size = "197.6 MB", changelog = "6 层旧版（变体）：同一完整 v10d 词组模型配 6 层树注意力神经重排，已被上面的 8 层最新版取代，不推荐；只有设备吃力、想省一点体积才选它。只下载打勾的这一版。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-model-v10d-p1e-08.c3.lm",
                    "1e213c5513247a14eac69d4c18e1d14838caba7700840ffbf8ada6635e8ce751", 190158296L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-model-v10d-p1e-08.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-dr5-pro.onnx",
                    "2755e269e578482e6c826a7d9e2316e50782d966ed150d234e69df1418110a06", 17021836L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-dr5-pro.onnx")),
            )),
            // 停用整句四版（v3 两版、v4、v10d-s1）：上游魔搭已删镜像、只留 Release，这里不挂魔搭镜像，只认文件可删。
            ModelVersion(version = "v3-ls-tri-jue1105-c3", retired = true, size = "202.9 MB", changelog = "旧版词组模型，已被 v10d-dr5pro 取代。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v3-ls-tri-jue1105-c3.lm",
                    "8b2bc59bfeb961afb7f4e2338c64a1d19972f9be3bc8bf43afb3c164765b91bc", 212705538L),
            )),
            ModelVersion(version = "v3-ls-tri-c3", retired = true, changelog = "被 v3-ls-tri-jue1105-c3 取代（只修了「觉的」）。", size = "202.9 MB", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v3-ls-tri-c3.lm",
                    "11cee2cbd87f42cb18ddcd2b38ac2c2ef9e4a778c64da68f8c6f615e4050c867", 212706156L),
            )),
            // 旧版 370 MB 格式：只用来认出老版本留下的文件，让它在模型管理里可见、可删、可被新版替换；不作为下载版本。
            ModelVersion(version = "v3-ls-tri", retired = true, changelog = "旧格式，可删除后改装新版。", size = "350.6 MB", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v3-ls-tri.lm",
                    "766c21385a6d3e5ad22a0367373531d0c7bed4bc31074a5265da8ad1a3d46f12", 367598664L),
            )))),
        ModelInfo(NGRAM_SMALL, "整句模型(精简，49 MB)", "不到旧精简版一半体积，配 6 层树注意力重排，准确率反超旧完整版。几档选一。DustOra 自行训练。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v10e-34m-dr5pro", size = "48.5 MB", changelog = "音节冲突加权剪枝词组模型配 6 层树注意力重排，体积减半、长句更准。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v10e-34m-v3.c3.lm",
                    "2c458d0d52ce87bdbbd02e062bf7d58b23b6c5c806d0366f51e3a7667c363397", 33753368L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-v10e-34m-v3.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-dr5-pro.onnx",
                    "2755e269e578482e6c826a7d9e2316e50782d966ed150d234e69df1418110a06", 17021836L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-dr5-pro.onnx")),
            )),
            ModelVersion(version = "v4-ls-p5e-8-c3", retired = true, size = "104.6 MB", changelog = "旧精简版，已被体积更小更准的 v10e-34m-dr5pro 取代。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v4-ls-p5e-8-c3.lm",
                    "7d346a1fa2b332bdd764d1b91bc8002526cb7d563fea091f6b861279be025c4e", 109685894L),
            )))),
        // 2026-12-10 小模型升级（v10e-17m-v3 + 4 层树注意力重排 rs1_dr5，合共 24.0 MiB）：
        // 在未见全布局评测（九键 / 14 键 / 26 键 / 双拼）上越级超越旧 200 MB 完整版，逐键零额外耗时。
        ModelInfo(NGRAM_LITE, "整句模型(小，24 MB)", "强烈推荐：仅 24 MB，含词组模型与 4 层树注意力重排，逐键一样快，长句比旧 200 MB 版更准。几档选一。DustOra 自行训练。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v10e-17m-rs1", size = "24.0 MB", changelog = "升级音节冲突加权词组模型与 4 层树注意力重排，全布局整句首选大幅提升。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v10e-17m-v3.c3.lm",
                    "3c83b5f4956e601a4f7f412dfe2525d0bd4753b86a98938c1b23a0f3fa51b293", 17756968L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-v10e-17m-v3.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-rs1-dr5.onnx",
                    "7cd96bf53a456873062e729cfd3f914928b93bf06d3e6b896a3031b46a759bb8", 7390421L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-rs1-dr5.onnx")),
            )),
            ModelVersion(version = "v10d-s1", retired = true, size = "16.9 MB", changelog = "旧小模型，已被带树注意力重排的 v10e-17m-rs1 取代。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v10d-s1.lm",
                    "921a684bb6569c343ae897bde7a6e729af3e05756214aa0c4c0a35029417d87b", 17756968L),
            )))),
        // 2.0.64 新整句引擎四档 + 第二意见：版本、大小、哈希、线路照上游目录抄，ID 独立（见上方常量说明）。
        // 开关默认关，四档都上架供选；验收口径：轻量档与现行小档大致持平，增强档不配第二意见时不单独推荐，
        // 推荐均衡档，或增强档配合长句第二意见。下载只存 models/<id>/，生效组才装进 rime/（CandidateModelAssets）。
        ModelInfo(NGRAM_V11_LITE, "整句模型·新引擎(轻量，15 MB)", "新整句引擎可选档，开关默认关。与现行小档大致持平，体积更小；推荐均衡档，或增强档配合长句第二意见。效果数字是电脑上测的，不是真机。几档选一，模型按需下载。许可照实：魔搭页标 Apache-2.0、权重未单独标明，语料 LCCC 两处说法不一致（HF 数据卡标 MIT、原作者 README 声明仅限科研）。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v11b-9m-rs2pro", size = "15.4 MB", changelog = "新整句引擎轻量档：9m 词组模型配 4 层树注意力重排（rs2_pro），与现行小档大致持平。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram_ios-v11b-9m.c3.lm",
                    "573ebb9bdfd06a78bbb702605d9e99faa0d39cd05bf3fb5585a2f41ab4d7e1e1", 8747320L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram_ios-v11b-9m.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-rs2-pro.onnx",
                    "5803924f19300e4b95a3e6f1f636e628bc013025394646974e13c6568e1f0a79", 7390421L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-rs2-pro.onnx")),
            )))),
        ModelInfo(NGRAM_V11_SMALL, "整句模型·新引擎(均衡·推荐，48 MB)", "新整句引擎推荐档，开关默认关：34 MB 词组模型配 6 层树注意力重排，九键、14 键、26 键、双拼通用。效果数字是电脑上测的，不是真机。几档选一，模型按需下载。许可照实：魔搭页标 Apache-2.0、权重未单独标明，语料 LCCC 两处说法不一致（HF 数据卡标 MIT、原作者 README 声明仅限科研）。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v11b-34m-dr6pro", size = "48.5 MB", changelog = "新整句引擎均衡档：v11b-34m 多领域蒸馏词组模型配 dr6_pro 6 层重排，书面与口语均衡提升。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v11b-34m-v3.c3.lm",
                    "d5e3cbb07a6ccf7cf0ee722c1fff75fb87b59f240d04477bfa12dd501fb09855", 33753352L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-v11b-34m-v3.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-dr6-pro.onnx",
                    "533ae680064dad6572674f9d360a89f1acebb738872b80f1f0d43535a0aaf473", 17021836L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-dr6-pro.onnx")),
            )))),
        ModelInfo(NGRAM_V11_ENHANCED, "整句模型·新引擎(增强，96 MB)", "新整句引擎增强档，开关默认关：建议配合长句第二意见一起用；不配第二意见时推荐均衡档。停顿整理会超过 280ms 上限、被截断。效果数字是电脑上测的，不是真机。几档选一，模型按需下载。许可照实：魔搭页标 Apache-2.0、权重未单独标明，语料 LCCC 两处说法不一致（HF 数据卡标 MIT、原作者 README 声明仅限科研）。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v11b-67m-r7pro", size = "95.8 MB", changelog = "新整句引擎增强档：多领域联合词组模型（v11b-67m）配 8 层树注意力重排（r7_pro），建议配合长句第二意见。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v11b-67m-v3.c3.lm",
                    "aa5cad923d3486de6f4b630d70efe3037aac37a8eec5f6d15ed3677ab105fc71", 66694056L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-v11b-67m-v3.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-r7-pro.onnx",
                    "a6d042e0c99086bf1bd489dbb7bf49d02b1c9d3f83364e0c3e333a6aa54c9727", 33757851L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-r7-pro.onnx")),
            )))),
        ModelInfo(NGRAM_V11_FLAGSHIP, "整句模型·新引擎(旗舰，213 MB)", "新整句引擎旗舰档，开关默认关：190 MB 完整词组模型配 8 层树注意力重排，体积和内存占用最大。旗舰档未验收，尚未真机验收。效果数字是电脑上测的，不是真机。几档选一，模型按需下载。许可照实：魔搭页标 Apache-2.0、权重未单独标明，语料 LCCC 两处说法不一致（HF 数据卡标 MIT、原作者 README 声明仅限科研）。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v11b-190m-r7pro", size = "213.1 MB", changelog = "新整句引擎旗舰档：v11b 完整多领域词组模型配 r7_pro 8 层树注意力重排。", files = listOf(
                ModelFile("t9_ngram.lm", RELEASE + "t9_ngram-v11b-190m-v3.c3.lm",
                    "4c2215a1c43bc802a64bc8efdae27251903572d08fed3a21fee158548bcb789f", 189613128L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_ngram-v11b-190m-v3.c3.lm")),
                rerankVocab(),
                ModelFile("t9_rerank.onnx", RELEASE + "t9_rerank-r7-pro.onnx",
                    "a6d042e0c99086bf1bd489dbb7bf49d02b1c9d3f83364e0c3e333a6aa54c9727", 33757851L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_rerank-r7-pro.onnx")),
            )))),
        // 独立可选第二意见模型（默认不加载）：新整句引擎和第二意见开关都打开、且已下载时，才装进 rime/。
        ModelInfo(SECOND_OPINION, "长句第二意见模型(可选，53 MB)", "独立可选增强组件，开关默认关：打开新整句引擎和长句第二意见后，停顿长句候选分差接近时用它二次判断。模型按需下载。许可照实：魔搭页标 Apache-2.0、权重未单独标明，更细的构成查不到。", ModelCategory.CANDIDATE,
            versions = listOf(
            ModelVersion(version = "v2-orth35", size = "52.7 MB", changelog = "异源语料 10 层树注意力模型，仅在高歧义停顿候选间按门控触发。", files = listOf(
                ModelFile("t9_second.onnx", RELEASE + "t9_second-v2-orth35.onnx",
                    "6dbb4edcc67457f62ed8fcfeb49be6bec6618185d2316cf88211b0f58cf29b5f", 55188387L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "models/sentence/t9_second-v2-orth35.onnx")),
            )))),
        // 九键词组模型在全部回放测试集上都比它准（t9-ngram-handover-20261010.md），体积不到它的三分之一：不再提供下载。
        // 条目保留：认出已下载的文件；没装词组模型的人它仍在起作用，装了词组模型后由 dropSupersededGrammar 删掉。
        ModelInfo(GRAMMAR, "九键语法增强(已停用)", "已停用，请改装整句模型。来源：RIME-LMDG，CC-BY-4.0。", ModelCategory.CANDIDATE,
            versions = listOf(ModelVersion(version = "lts-e34500ab", retired = true, size = "398.7 MB", files = listOf(
                // 上游 2026-10-30 前又替换了 LTS 资产（仍是 Rime::Grammar/1.0 格式，418,078,764 字节），资产 650124920 那份已下不到。
                // 先走上游固定文件名，上游再换文件时哈希对不上，就改用 CyIME Release 里转存的这一份。
                ModelFile("wanxiang-lts-zh-hans.gram", "https://github.com/amzxyz/RIME-LMDG/releases/download/LTS/wanxiang-lts-zh-hans.gram",
                    "e34500ab44626dc039a0641792ecba98ab63307646eb3d29186be56608ffe094", 418078764L,
                    mirrors = listOf(RELEASE + "wanxiang-lts-zh-hans-e34500ab.gram")),
            )),
            ModelVersion(version = "lts-650124920", retired = true, size = "380.0 MB", files = listOf(
                // 上游 2026-10-17 替换了 LTS 资产（同为 Rime::Grammar/1.0 格式），旧资产 602588267 已 404。
                ModelFile("wanxiang-lts-zh-hans.gram", "https://api.github.com/repos/amzxyz/RIME-LMDG/releases/assets/650124920",
                    "1849e5e4acbdbfaf41fceeb86b739d5d0c85d574bd8a688562cba1e6beb78488", 398505004L),
            )),
            // 旧版：上游已下架，只用来认出设备上已有的文件并允许删除。
            ModelVersion(version = "lts-602588267", retired = true, size = "390.4 MB", files = listOf(
                ModelFile("wanxiang-lts-zh-hans.gram", "https://api.github.com/repos/amzxyz/RIME-LMDG/releases/assets/602588267",
                    "873cbbb359fcf4df8b200183683ddc8be7b321eac4c864f8d2c7fc3136d4279f", 409412652L),
            )))),
        // 九键方案已不再加载这个模型；条目保留，让已下载的用户能在模型管理里删除它。
        ModelInfo(SENTENCE, "九键长句增强(已停用)", "已停用，可删除。来源：UER-py，Apache-2.0。", ModelCategory.CANDIDATE,
            versions = listOf(ModelVersion(version = "uer-int8-v1", retired = true, size = "33.8 MB", files = listOf(
                ModelFile("t9_sentence.vocab", SOURCE + "t9_sentence.vocab",
                    "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c", 109540L),
                ModelFile("t9_sentence.onnx", SOURCE + "t9_sentence.onnx",
                    "159576a96e282f929f5726d53bae5322dc41235d3deef40e806297d9e69ca4fc", 35300003L),
            )))),
    )
}
