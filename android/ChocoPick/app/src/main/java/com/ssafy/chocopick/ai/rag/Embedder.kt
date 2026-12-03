package com.ssafy.chocopick.ai.rag

import android.content.Context
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.EmbeddingType
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextFormatContext
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder.TextRole
import com.ssafy.chocopick.util.ModelCopier

/**
 * EmbeddingGemma 300M (MediaPipe TextEmbedder, embedding_gemma.task, 최대 512토큰).
 *
 * EmbeddingGemma는 질문과 문서 앞에 서로 다른 문구를 붙여야 성능이 나온다.
 *   질문: "task: search result | query: ..."
 *   문서: "title: ... | text: ..."
 * TextFormatContext 로 역할을 넘기면 MediaPipe가 이 문구를 붙여 주므로 직접 붙이지 않는다(중복 방지).
 */
class Embedder private constructor(private val embedder: TextEmbedder) : AutoCloseable {

    /** 질문용 벡터 (L2 정규화됨) */
    fun embedQuery(query: String): FloatArray = embed(query, queryContext)

    /** 문서용 벡터 (L2 정규화됨). title 에는 상품명을 넣는다 */
    fun embedDocument(title: String, text: String): FloatArray =
        embed(
            text,
            TextFormatContext.builder()
                .setTaskType(EmbeddingType.RETRIEVAL_DOCUMENT)
                .setRole(TextRole.DOCUMENT)
                .setTitle(title)
                .build()
        )

    private fun embed(text: String, ctx: TextFormatContext): FloatArray {
        val result = synchronized(embedder) { embedder.embed(text, ctx) }
        val vector = result.embeddingResult().embeddings().first().floatEmbedding()
        return VectorMath.l2Normalize(vector)
    }

    /** 임베딩 도중 닫히지 않도록 embed 와 같은 잠금을 쓴다 */
    override fun close() = synchronized(embedder) { embedder.close() }

    companion object {
        /** 모델이 바뀌면 저장된 벡터는 다른 '의미 지도'라 비교할 수 없음 → 전부 다시 임베딩하는 기준 */
        const val MODEL_VERSION = "embeddinggemma-300m-mediapipe-v1"

        private val queryContext: TextFormatContext = TextFormatContext.builder()
            .setTaskType(EmbeddingType.RETRIEVAL_QUERY)
            .setRole(TextRole.QUERY)
            .build()

        /** 수백 MB 모델 복사 + 로딩이 있으므로 반드시 백그라운드 스레드에서 호출 */
        fun create(context: Context): Embedder {
            val file = ModelCopier.copyIfNeeded(context, ModelCopier.EMBEDDING_GEMMA)
            return Embedder(TextEmbedder.createFromFile(context, file))
        }
    }
}
