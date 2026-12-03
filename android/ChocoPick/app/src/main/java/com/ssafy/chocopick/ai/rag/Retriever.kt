package com.ssafy.chocopick.ai.rag

import android.util.Log
import com.ssafy.chocopick.data.source.local.rag.ProductDocDao
import com.ssafy.chocopick.data.source.local.rag.ProductDocEntity

private const val TAG = "Retriever"

data class ScoredDoc(val doc: ProductDocEntity, val score: Float)

/**
 * 질문 단계(검색): SQL 필터 → 질문 임베딩 → 전수 비교(코사인 유사도) → 상위 k개.
 * 문서가 19개라 근사 검색 인덱스(HNSW 등) 없이 전부 비교해도 계산 19번이면 끝난다.
 */
class Retriever(
    private val dao: ProductDocDao,
    private val embedder: Embedder,
) {
    suspend fun search(
        query: String,
        constraints: QueryConstraints,
        pinnedIds: List<String> = emptyList(),
        k: Int = TOP_K,
    ): List<ScoredDoc> {
        val candidates = if (pinnedIds.isNotEmpty()) {
            // "린트 어때?"처럼 상품이 특정되면 그 상품만 근거로 쓴다
            dao.findByIds(Embedder.MODEL_VERSION, pinnedIds)
        } else {
            dao.findCandidates(
                modelVersion = Embedder.MODEL_VERSION,
                maxPrice = constraints.maxPrice,
                minPrice = constraints.minPrice,
                minCacao = constraints.minCacao,
                sugarFreeOnly = constraints.sugarFreeOnly,
                excludeNuts = constraints.excludeNuts,
            )
        }
        if (candidates.isEmpty()) return emptyList()

        val q = embedder.embedQuery(query)
        val ranked = candidates
            .map { ScoredDoc(it, VectorMath.cosineOfNormalized(q, VectorMath.fromBytes(it.embedding))) }
            .sortedByDescending { it.score }

        // 기준값 조정(평가셋)을 위해 점수를 남긴다
        Log.d(TAG, "q=\"$query\" filter=[${constraints.describe()}] " +
                ranked.take(5).joinToString { "${it.doc.name}=${"%.3f".format(it.score)}" })

        return ranked.take(k)
    }

    companion object {
        /** 1B 모델은 문맥이 길면 품질이 떨어져 근거는 3개만 */
        const val TOP_K = 3

        /**
         * 1등 점수가 이보다 낮으면 '근거 없음'으로 보고 Gemma를 부르지 않는다.
         *
         * RagEvalTest (2026-12-03, Pixel 8 API 35 에뮬레이터, 리뷰 없이 상품 정보 + 프로필만):
         *  - 정답 질문 20개 1등 점수: min 0.270 / 중앙 0.473, Recall@3 = 0.95
         *  - 무응답 질문 8개 1등 점수: max 0.445 / 중앙 0.257
         *  - 0.28 → 오답 3 (무응답 3개 통과), 0.30 → 오답 2 (정답 1개 거절 + 무응답 1개 통과), 0.35 → 오답 7
         * 분포가 겹쳐 완벽한 값은 없고 오답이 가장 적은 0.30 을 쓴다. 리뷰가 쌓이면 다시 잰다.
         */
        const val MIN_SCORE = 0.30f
    }
}
