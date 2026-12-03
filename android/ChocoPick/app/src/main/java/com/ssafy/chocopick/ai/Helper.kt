// app/src/main/java/com/ssafy/chocopick/ai/Helper.kt
package com.ssafy.chocopick.ai

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.ssafy.chocopick.util.ModelCopier

// MediaPipe의 maxTokens 는 입력 + 출력 합계. 근거 문서 3개가 들어가므로 256 → 1024
private const val MAX_TOKENS = 1024
private const val TOP_K = 40
private const val TOP_P = 0.9f
// 근거를 충실히 옮겨야 하는 RAG 답변이라 창의성보다 일관성: 0.7 → 0.3
private const val TEMP = 0.3f

/**
 * Gemma 3 1B (int4) 생성 엔진. 무엇을 물을지(라우팅, 검색, 프롬프트)는 ChatEngine 이 정한다.
 * 모든 함수는 블로킹이므로 백그라운드 스레드에서 호출해야 한다.
 */
object Helper {

    @Volatile private var engine: LlmInference? = null

    fun isReady(): Boolean = engine != null

    @Synchronized
    fun initialize(context: Context) {
        if (engine != null) return
        val modelFile = ModelCopier.copyIfNeeded(context, ModelCopier.GEMMA_LLM)
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelFile.absolutePath)
            .setPreferredBackend(LlmInference.Backend.CPU)
            .setMaxTokens(MAX_TOKENS)
            .build()
        engine = LlmInference.createFromOptions(context.applicationContext, options)
    }

    /** 질문마다 새 세션 (대화 기록을 쌓지 않아 작은 모델의 문맥을 아낀다) */
    @Synchronized
    fun generate(prompt: String): String {
        val e = engine ?: error("모델이 아직 준비되지 않았어요.")
        val session = LlmInferenceSession.createFromOptions(
            e,
            LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTopK(TOP_K)
                .setTopP(TOP_P)
                .setTemperature(TEMP)
                .build()
        )
        return try {
            session.addQueryChunk(prompt)
            session.generateResponse().trim()
        } finally {
            runCatching { session.close() }
        }
    }

    @Synchronized
    fun close() {
        runCatching { engine?.close() }
        engine = null
    }
}
