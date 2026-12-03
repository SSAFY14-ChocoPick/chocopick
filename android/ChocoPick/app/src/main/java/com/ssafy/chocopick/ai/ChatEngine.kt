package com.ssafy.chocopick.ai

import android.content.Context
import android.util.Log
import com.ssafy.chocopick.ai.rag.Embedder
import com.ssafy.chocopick.ai.rag.ProductCatalog
import com.ssafy.chocopick.ai.rag.PromptBuilder
import com.ssafy.chocopick.ai.rag.RagIndexer
import com.ssafy.chocopick.ai.rag.Retriever
import com.ssafy.chocopick.ai.rag.ScoredDoc
import com.ssafy.chocopick.ai.router.QueryRouter
import com.ssafy.chocopick.ai.router.Route
import com.ssafy.chocopick.data.source.local.rag.ProductDocDao
import com.ssafy.chocopick.data.source.local.rag.RagDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "ChatEngine"

/**
 * 챗봇 전체 흐름.
 *
 *  질문 → ① 규칙 라우터(정답이 하나인 질문은 코드가 즉답)
 *       → ② SQL 조건 필터 → ③ EmbeddingGemma 질문 임베딩 → ④ 코사인 유사도 상위 3개
 *       → ⑤ 기준값 미달이면 생성하지 않음
 *       → ⑥ 상품 이름/가격은 코드가 출력 + Gemma 3 1B 는 추천 이유만
 *
 * 모든 suspend 함수는 IO/Default 디스패처에서 불러야 한다 (모델 로딩, 추론이 블로킹).
 */
object ChatEngine {

    data class Reply(val text: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initLock = Mutex()

    private var dao: ProductDocDao? = null
    private var embedder: Embedder? = null
    private var retriever: Retriever? = null
    /** 앱 번들 데이터로 첫 인덱스 만들기 (네트워크 안 기다림) */
    private var indexJob: Deferred<Unit>? = null
    /** 그다음 Firebase 리뷰로 바뀐 상품만 갱신 */
    private var syncJob: Deferred<RagIndexer.Report>? = null

    /** 이어지는 질문("그거 얼마야?", "2번은?")을 위해 직전에 추천한 상품 */
    @Volatile private var lastRecommendedIds: List<String> = emptyList()

    /** 준비 상태를 사람이 읽는 문장으로 반환 (임베딩 모델이 없어도 규칙 답변은 동작) */
    suspend fun initialize(context: Context): String = initLock.withLock {
        val app = context.applicationContext
        ProductCatalog.loadBundled(app)
        val db = RagDatabase.get(app).productDocDao().also { dao = it }

        val problems = mutableListOf<String>()

        if (embedder == null) {
            runCatching { Embedder.create(app) }
                .onSuccess { e ->
                    embedder = e
                    retriever = Retriever(db, e)
                    // 준비 단계 (백그라운드): ① 번들 데이터로 바로 인덱스 ② Firebase 리뷰로 바뀐 상품만 재임베딩
                    val indexer = RagIndexer(db, e)
                    val first = scope.async { indexer.ensureIndex() }
                    indexJob = first
                    syncJob = scope.async { first.await(); indexer.sync() }
                }
                .onFailure { Log.e(TAG, "embedder init fail", it); problems += "검색 모델 없음" }
        }

        runCatching { Helper.initialize(app) }
            .onFailure { Log.e(TAG, "gemma init fail", it); problems += "답변 모델 없음" }

        if (problems.isEmpty()) "✅ 모델 준비 완료" else "⚠️ 일부 기능 제한: ${problems.joinToString()}"
    }

    suspend fun answer(input: String): Reply {
        val text = input.trim()
        if (text.isEmpty()) return Reply("")

        return when (val route = QueryRouter.route(text, lastRecommendedIds)) {
            is Route.Direct -> Reply(route.text)
            is Route.Rag -> answerWithRag(route)
        }
    }

    private suspend fun answerWithRag(route: Route.Rag): Reply {
        val r = retriever ?: return Reply("추천 기능을 준비하지 못했어요. 가격, 매장, 메뉴는 물어보실 수 있어요.")
        val d = dao ?: return Reply("추천 기능을 준비하지 못했어요.")

        // 첫 실행이라 인덱스가 비어 있으면 번들 데이터 인덱싱만 기다린다 (Firebase 는 기다리지 않음)
        if (d.count(Embedder.MODEL_VERSION) == 0) {
            runCatching { indexJob?.await() }.onFailure { Log.e(TAG, "index fail", it) }
        }

        // 막연한 추천은 필터를 통과한 후보 전부를 받아 평점 순으로 다시 고른다
        val k = if (route.generic) Int.MAX_VALUE else Retriever.TOP_K
        val results = r.search(route.query, route.constraints, route.pinnedIds, k)
        if (results.isEmpty()) {
            return Reply(
                if (!route.constraints.isEmpty) "조건(${route.constraints.describe()})에 맞는 상품이 없어요."
                else "찾는 상품이 없어요. 매장에 문의해 주세요."
            )
        }

        val top = when {
            // 상품을 직접 지목한 질문은 기준값 없이 그 상품을 쓴다
            route.pinnedIds.isNotEmpty() -> results
            // "추천해줘"처럼 특징이 없으면 유사도가 낮게 나오는 게 정상 → 거절하지 않고 (필터를 통과한 것 중) 평이 좋은 순
            route.generic -> results
                .sortedWith(compareByDescending<ScoredDoc> { it.doc.reviewCount >= 3 }
                    .thenByDescending { it.doc.avgRating }
                    .thenByDescending { it.score })
                .take(Retriever.TOP_K)
            else -> results.filter { it.score >= Retriever.MIN_SCORE }
        }
        if (top.isEmpty()) {
            // 범위 밖 질문("오늘 날씨 어때", "치즈케이크 있어?")은 거절만 하지 않고 할 수 있는 일을 안내
            return Reply("찾는 상품이 없어요. 저는 초콜릿 상품과 매장 안내를 도와드려요.\n${QueryRouter.CAPABILITIES}")
        }

        lastRecommendedIds = top.map { it.doc.productId }

        val reason = if (Helper.isReady()) {
            runCatching { PromptBuilder.sanitize(Helper.generate(PromptBuilder.build(route.original, top))) }
                .onFailure { Log.e(TAG, "generate fail", it) }
                .getOrNull()
        } else null

        return Reply(format(top, reason, route.constraints.excludeNuts))
    }

    /** 상품 이름/가격/별점은 모델이 아니라 DB 값을 그대로 출력 */
    private fun format(top: List<ScoredDoc>, reason: String?, allergyAsked: Boolean): String {
        val list = buildString {
            append("추천 상품")
            top.forEachIndexed { i, s ->
                append("\n${i + 1}. ${s.doc.name} · ${"%,d".format(s.doc.price)}원")
                if (s.doc.reviewCount > 0) append(" · ★${"%.1f".format(s.doc.avgRating)}")
            }
        }
        // 이유가 비면(가격/알레르기 문장이 모두 걸러진 경우) 빈 줄이 겹치지 않도록 있는 것만 잇는다
        return listOfNotNull(
            list,
            reason?.takeIf { it.isNotBlank() },
            "※ 알레르기가 있다면 포장의 원재료 표시를 꼭 확인해 주세요.".takeIf { allergyAsked },
        ).joinToString("\n\n")
    }

    /** 화면을 떠날 때 메모리 해제 (두 모델 합계 약 800MB). 생성 중이면 끝난 뒤 닫힌다 */
    fun close() {
        scope.async {
            initLock.withLock {
                syncJob?.cancel()
                indexJob?.cancel()
                syncJob = null
                indexJob = null
                retriever = null
                embedder?.close()
                embedder = null
                Helper.close()
            }
        }
    }
}
