package com.ssafy.chocopick.ai

import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ssafy.chocopick.ai.rag.Embedder
import com.ssafy.chocopick.ai.rag.ProductCatalog
import com.ssafy.chocopick.ai.rag.RagIndexer
import com.ssafy.chocopick.ai.rag.Retriever
import com.ssafy.chocopick.ai.router.QueryRouter
import com.ssafy.chocopick.ai.router.Route
import com.ssafy.chocopick.data.source.local.rag.RagDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 검색 평가 (실기기 + assets/models/embedding_gemma.task 필요).
 *
 *  - Recall@3 : 정답 상품이 상위 3개 안에 들었나 (검색이 틀리면 생성은 볼 필요도 없음)
 *  - 무응답 질문의 1등 점수 vs 정답 질문의 1등 점수 분포 → Retriever.MIN_SCORE 를 그 사이로 정한다
 *
 * 실행: ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.ssafy.chocopick.ai.RagEvalTest
 * 결과: adb logcat -s RagEval
 *
 * ⚠ 리뷰 없이 상품 정보 + 프로필만으로 평가한다(오프라인 첫 실행과 같은 조건). 질문은 계속 늘릴 것.
 */
@RunWith(AndroidJUnit4::class)
class RagEvalTest {

    private data class Case(val query: String, val gold: Set<String>)

    private val answerable = listOf(
        Case("달지 않은 초콜릿 추천해줘", setOf("choc_lotte_dream_cacao_82", "choc_lindt_excellence_dark_70", "choc_lotte_zero_crunch_140")),
        Case("쌉싸름하고 진한 거", setOf("choc_lotte_dream_cacao_82", "choc_lindt_excellence_dark_70")),
        Case("다크초콜릿 있어?", setOf("choc_lotte_dream_cacao_82", "choc_lindt_excellence_dark_70")),
        Case("여자친구 선물로 뭐가 좋아?", setOf("choc_ferrero_rocher_t8_heart", "choc_lindt_swiss_thin_milk_125", "choc_goldensea_seashell_125")),
        Case("고급스러운 선물용 초콜릿", setOf("choc_ferrero_rocher_t8_heart", "choc_lindt_swiss_thin_milk_125", "choc_goldensea_seashell_125")),
        Case("헤이즐넛 들어간 거", setOf("choc_ferrero_rocher_t8_heart")),
        Case("고소한 땅콩 초콜릿", setOf("choc_snickers_minis_1020", "choc_whittakers_peanut_180")),
        Case("아몬드 들어간 초콜릿", setOf("choc_lotte_almond_ball_46")),
        Case("다이어트 중인데 먹을 만한 거", setOf("choc_lotte_zero_crunch_140", "choc_lotte_dream_cacao_82")),
        Case("설탕 안 들어간 거", setOf("choc_lotte_zero_crunch_140")),
        Case("바삭바삭한 식감", setOf("choc_maltesers_bucket_465", "choc_ritter_cornflakes_100", "choc_lotte_zero_crunch_140")),
        Case("새콤달콤한 맛", setOf("choc_milka_yogurt_100")),
        Case("아이랑 같이 만들면서 놀 수 있는 거", setOf("choc_haitai_earlcho_animal_52")),
        Case("애들 간식으로 좋은 거", setOf("choc_kinder_t4_50", "choc_haitai_earlcho_animal_52", "choc_mms_fun_milk_230")),
        Case("사무실에서 여러 명이 나눠 먹을 대용량", setOf("choc_snickers_minis_1020", "choc_lotte_abc_565", "choc_maltesers_bucket_465", "choc_mms_fun_milk_230")),
        Case("부드럽고 순한 밀크초콜릿", setOf("choc_lotte_gana_mild_175", "choc_kinder_t4_50", "choc_lindt_swiss_thin_milk_125")),
        Case("쿠키 들어간 초콜릿", setOf("choc_hershey_kisses_cookie_146")),
        Case("카라멜 들어간 거", setOf("choc_snickers_minis_1020")),
        Case("우유맛 진한 초콜릿", setOf("choc_kinder_t4_50", "choc_lotte_gana_mild_175")),
        Case("파티할 때 알록달록한 거", setOf("choc_mms_fun_milk_230")),
        // 조건(SQL 필터)이 붙은 질문: 앱과 같이 라우터를 거쳐 조건 문구를 빼고 검색
        Case("5천원 이하로 달지 않은 거 있어?", setOf("choc_lotte_zero_crunch_140", "choc_lotte_dream_cacao_82")),
        Case("만원 이하 선물용", setOf("choc_ferrero_rocher_t8_heart")),
        Case("견과류 빼고 바삭한 거", setOf("choc_maltesers_bucket_465", "choc_ritter_cornflakes_100", "choc_lotte_zero_crunch_140")),
    )

    /** 매장에 없는 것: 1등 점수가 낮게 나와야 한다 */
    private val unanswerable = listOf(
        "치즈케이크 있어?", "아메리카노 한 잔 주세요", "딸기 마카롱 추천", "환불은 어떻게 해요?",
        "오늘 날씨 어때", "민트초코 아이스크림", "생일 케이크 예약", "와인이랑 어울리는 치즈",
        "5천원 이하 치즈케이크", "만원 이하 커피 원두",
    )

    /** 앱과 같은 경로: 라우터가 조건을 뽑고 조건 문구를 뺀 문장으로 검색 */
    private suspend fun search(retriever: Retriever, q: String) =
        (QueryRouter.route(q) as Route.Rag).let { retriever.search(it.query, it.constraints) }

    @Test
    fun evaluate() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ProductCatalog.loadBundled(ctx)
        val db = Room.inMemoryDatabaseBuilder(ctx, RagDatabase::class.java).build()
        val dao = db.productDocDao()
        val embedder = Embedder.create(ctx)

        // 네트워크를 쓰지 않도록 항상 실패 → 번들 상품 정보만으로 인덱싱 (오프라인 첫 실행과 같은 경로)
        RagIndexer(dao, embedder, fetchProducts = { error("offline eval") }).sync()
        val retriever = Retriever(dao, embedder)

        var hits = 0
        val goldTop1 = mutableListOf<Float>()
        for (c in answerable) {
            val res = search(retriever, c.query)
            val hit = res.any { it.doc.productId in c.gold }
            if (hit) hits++
            goldTop1 += res.first().score
            Log.i(TAG, "${if (hit) "O" else "X"} ${c.query} → " +
                    res.joinToString { "${it.doc.name}(${"%.3f".format(it.score)})" })
        }
        val noneTop1 = unanswerable.map { q ->
            search(retriever, q).first().score.also {
                Log.i(TAG, "∅ $q → top1=${"%.3f".format(it)}")
            }
        }

        val recall = hits.toFloat() / answerable.size
        Log.i(TAG, "Recall@3 = ${"%.2f".format(recall)} ($hits/${answerable.size})")
        Log.i(TAG, "정답 질문 1등 점수: min=${"%.3f".format(goldTop1.min())} 중앙=${"%.3f".format(goldTop1.sorted()[goldTop1.size / 2])}")
        Log.i(TAG, "무응답 질문 1등 점수: max=${"%.3f".format(noneTop1.max())} 중앙=${"%.3f".format(noneTop1.sorted()[noneTop1.size / 2])}")
        for (t in listOf(0.20f, 0.22f, 0.25f, 0.28f, 0.30f, 0.33f, 0.35f)) {
            val wrongReject = goldTop1.count { it < t }
            val wrongAccept = noneTop1.count { it >= t }
            Log.i(TAG, "기준값 $t → 정답 거절 $wrongReject + 무응답 통과 $wrongAccept = ${wrongReject + wrongAccept}")
        }
        Log.i(TAG, "현재 MIN_SCORE=${Retriever.MIN_SCORE}")

        embedder.close()
        db.close()
        assertTrue("Recall@3 이 너무 낮음: $recall", recall >= 0.7f)
    }

    private companion object { const val TAG = "RagEval" }
}
