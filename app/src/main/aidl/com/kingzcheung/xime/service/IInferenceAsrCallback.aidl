package com.kingzcheung.xime.service;

oneway interface IInferenceAsrCallback {
    void onPartialResult(String text);
    void onFinalResult(String text);
    void onError(String message);
    /** 过滤旁人声音连续两段没认出本人：说话面板提示点按关闭本次过滤。 */
    void onSpeakerFilterRejected();
}
