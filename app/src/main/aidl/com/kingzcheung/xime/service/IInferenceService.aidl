package com.kingzcheung.xime.service;

interface IInferenceService {
    /** 加载模型 */
    boolean loadModel(String modelId, String modelPath, String extraPath);
    void unloadModel(String modelId);
    boolean isModelLoaded(String modelId);

    /** 智能联想预测 — 返回交替 [word, score, word, score, ...] */
    List<String> predict(String modelId, String text, int topK);

    /** 手写识别 — 传入原始笔画（points = 扁平 [x0,y0,x1,y1,...]，strokePointCounts = 每笔画点数），
        服务端完成预处理与汉字映射，返回交替 [字, score, 字, score, ...] */
    List<String> recognizeHandwriting(String modelId, in float[] points, in int[] strokePointCounts, int topK);

    /** 语音前处理（AGC 等） */
    byte[] processAudioBytes(in byte[] input, int sampleRate);

    /** 手写模型的原始输出：概率最高的 n 类，不按汉字过滤，返回交替 [字, 类序号, 概率, …]。
        英文从中取字母，日语假名把它当特征比对模板。 */
    List<String> recognizeHandwritingRaw(String modelId, in float[] points, in int[] strokePointCounts, int n);

    /** 语音整理：本地语言模型（Qwen2.5-0.5B GGUF）整理一句，阻塞 binder 线程。
        返回整理后文字；模型没下好/加载失败/校验不过返回 null，调用方回退规则版。 */
    String tidyText(String modelPath, String text, long requestId);

    /** AI 改写：同一本地模型按 instruction 改写，阻塞 binder 线程，校验在调用方。
        原文最多约 800 字、指令最多 500 字（超了截断）；原文超限不回 null，
        返回 "\u0001DustOraRewriteError\u0001" + 给用户看的原因，宿主转成错误原因
        给插件面板显示（见 RewriteLimits）。 */
    String rewriteText(String modelPath, String instruction, String text, long requestId);

    /** 放弃当前整理：native 卡住不返回时推理进程自杀自愈，键盘不受影响。 */
    oneway void tidyCancel(long requestId);
}
