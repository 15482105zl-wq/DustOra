package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.model.ModelInfo

/**
 * 模型管理里每个模型名字下面的一句介绍：干什么用的、谁需要下载。
 * 目录自带描述有的太简（「本地手写识别模型」），这里按 id 给人话版；
 * 不认识的模型（远程目录新加的）用它自己的描述兜底，不空着。
 */
internal fun modelIntro(model: ModelInfo): String = MODEL_INTROS[model.id]
    ?: model.description.ifBlank { "下载后在本机运行，不用联网" }

private val MODEL_INTROS: Map<String, String> = mapOf(
    // 语音
    "paraformer-zh-en-int8" to "边说边出字（中英）。想说话时文字立刻出来的人下载，下载约 237 MB、占用约 237 MB",
    "sensevoice-multilingual-int8" to "停顿后整句出字带标点，中英日粤韩都能认。用日语、粤语、韩语语音的人下载，下载约 240 MB、占用约 240 MB",
    "xasr-zh-en-punct-int8" to "说完整句再认一遍带标点（中英），没 SenseVoice 也能整句定稿。中文语音想更准、或录音转文字的人下载，下载约 136 MB、占用约 175 MB",
    "qwen3-asr-0.6b-int8" to "录音转文字和字幕精修：再听一遍改错字。常转录音、会议的人下载，下载约 838 MB、占用约 987 MB，平时语音输入不用",
    "zipformer-zh-int8" to "旧版中文边说边出字。已经有 Paraformer 的不用下载",
    "zipformer-ja-reazonspeech-int8" to "日语语音识别轻量版，边说边预览。用日语语音的人下载，约 153 MB",
    "zipformer-ja-reazonspeech-fp32" to "日语语音识别原版，更准但大。用日语语音又在乎准确率的人下载，约 586 MB",
    "speaker-campplus-zh" to "认声音：字幕区分谁在说话、过滤旁人声音认离手机最近的人。用字幕或过滤旁人声音的人下载，约 27 MB",
    "tidy-qwen3-0.6b" to "智能整理：删口水词、补标点，在本机改。用智能整理的人下载，约 397 MB",
    // 打字
    "t9-ngram" to "整句选词完整版：九键、14 键、26 键、双拼长句更准。打长句多的人下载，约 198 MB",
    "t9-ngram-small" to "整句选词精简版：长句选词更准，占地方小。多数人下这一档就够，约 49 MB",
    "t9-ngram-lite" to "整句选词小版：长句选词更准，只占 24 MB。推荐多数人下载这一档",
    "t9-ngram-v11-lite" to "新整句引擎轻量档，开关默认关。效果数字是电脑测的，不是真机；几档选一即可",
    "t9-ngram-v11-small" to "新整句引擎均衡·推荐档，开关默认关。效果数字是电脑测的，不是真机；几档选一即可",
    "t9-ngram-v11-enhanced" to "新整句引擎增强档：停顿整理会超过 280ms 上限、被截断。效果数字是电脑测的，不是真机",
    "t9-ngram-v11-flagship" to "新整句引擎旗舰档：尚未真机验收。效果数字是电脑测的，不是真机；体积和内存占用最大",
    "t9-second" to "长句第二意见，单独开关默认关；建议配合新整句引擎增强档",
    "t9-grammar" to "已停用，请改下整句模型；这个可以删除",
    "t9-sentence" to "已停用，请改下整句模型；这个可以删除",
    "ochwpro" to "手写认字。用手写输入的人下载",
    "handwriting-rare" to "手写认生僻字。用手写又常写生僻字的人下载",
    "handwriting-formula" to "手写数学公式转 LaTeX。用手写公式的人下载",
    "candidate-gloss" to "候选旁显示中英释义。想看单词意思的人下载",
    // 拍照与翻译
    "ocr-ppocr-v5" to "拍照识字：拍下文字变可复制的文本。用拍照识别的人下载，完整版已内置",
    "ocr-engine" to "拍照识字的图片处理引擎，和拍照识别模型一起用。完整版已内置",
    "translate-zh-en" to "离线翻译模型·中译英：给「翻译」插件断网时用，插件是入口、模型是数据包，两个方向分开下",
    "translate-en-zh" to "离线翻译模型·英译中：给「翻译」插件断网时用，插件是入口、模型是数据包，两个方向分开下",
    "translate-en-ja" to "离线翻译模型·英译日：给「翻译」插件断网时用；中译日要它和中译英两个包接力",
    "translate-ja-en" to "离线翻译模型·日译英：给「翻译」插件断网时用；日译中要它和英译中两个包接力",
    // 语言
    "japanese-handwriting" to "日语手写认假名和汉字。用日语手写的人下载",
    "japanese-dictionary" to "日语假名转汉字的词库。用日语输入的人下载",
    "japanese-engine" to "日语假名转汉字引擎。用日语输入的人下载",
    "words-es" to "西班牙语单词补全。打西班牙语的人下载",
    "words-de" to "德语单词补全。打德语的人下载",
    "words-fr" to "法语单词补全。打法语的人下载",
    "words-it" to "意大利语单词补全。打意大利语的人下载",
    "words-ru" to "俄语单词补全。打俄语的人下载",
    "words-ko" to "韩语单词补全。打韩语的人下载",
    "words-vi" to "越南语补全。打越南语的人下载",
    "words-ms" to "马来语单词补全。打马来语的人下载",
)
