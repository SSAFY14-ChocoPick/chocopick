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
         * RagEvalTest (2026-12-03, Pixel 8 API 35 에뮬레이터, 리뷰 없이 상품 정보 + 프로필만, 라우터 경유):
         *  - 정답 질문 23개(조건 질문 3개 포함) 1등 점수: min 0.245 / 중앙 0.397, Recall@3 = 0.96
         *  - 무응답 질문 10개 1등 점수: max 0.445 / 중앙 0.284
         *  - 기준값별 오답(정답 거절 + 무응답 통과): 0.25 → 7, 0.28 → 7, 0.30 → 4, 0.33 → 5, 0.35 → 9
         * 분포가 겹쳐 완벽한 값은 없고 오답이 가장 적은 0.30 을 쓴다. 리뷰가 쌓이면 다시 잰다.
         * 알려진 한계: 짧은 속성 질문("5천원 이하로 달지 않은 거")은 1등이 맞아도 점수가 낮아 거절된다.
         * "추천해줘"처럼 특징 없는 질문은 Route.Rag.generic 으로 이 기준값을 적용하지 않는다.
         */
        const val MIN_SCORE = 0.30f
    }
}
