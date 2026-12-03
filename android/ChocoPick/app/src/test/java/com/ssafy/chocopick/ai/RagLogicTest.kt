package com.ssafy.chocopick.ai

import com.ssafy.chocopick.ai.rag.ProductCatalog
import com.ssafy.chocopick.ai.rag.ProductDocBuilder
import com.ssafy.chocopick.ai.rag.PromptBuilder
import com.ssafy.chocopick.ai.rag.QueryConstraints
import com.ssafy.chocopick.ai.router.QueryRouter
import com.ssafy.chocopick.ai.router.Route
import com.ssafy.chocopick.data.model.Review
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** 기기/모델 없이 돌아가는 부분(라우터, 조건 파서, 문서 빌더, 출력 정리) 검증 */
class RagLogicTest {

    companion object {
        @JvmStatic @BeforeClass
        fun loadCatalog() {
            ProductCatalog.loadFromJson(
                File("src/main/assets/rag/products_fallback.json").readText(),
                File("src/main/assets/rag/product_profiles.json").readText(),
            )
        }
    }

    // ---------- 조건 파서 ----------

    @Test fun `금액 조건`() {
        assertEquals(5000, QueryConstraints.parse("5천원 이하 추천해줘").maxPrice)
        assertEquals(5000, QueryConstraints.parse("5000원 이하").maxPrice)
        assertEquals(9999, QueryConstraints.parse("만원 미만으로").maxPrice)
        assertEquals(15000, QueryConstraints.parse("1만 5천원 까지").maxPrice)
        assertEquals(10000, QueryConstraints.parse("1만원 이상 선물").minPrice)
    }

    @Test fun `가격 아닌 '원'은 조건이 아님`() {
        assertTrue(QueryConstraints.parse("원하는 거 추천해줘").isEmpty)
    }

    @Test fun `카카오 무설탕 견과류`() {
        assertEquals(70, QueryConstraints.parse("카카오 70% 이상").minCacao)
        assertTrue(QueryConstraints.parse("설탕 없는 초콜릿").sugarFreeOnly)
        assertTrue(QueryConstraints.parse("제로 초콜릿 있어?").sugarFreeOnly)
        assertTrue(QueryConstraints.parse("땅콩 없는 거").excludeNuts)
        assertTrue(QueryConstraints.parse("견과류 알레르기 있어요").excludeNuts)
        assertFalse(QueryConstraints.parse("견과류 들어간 거").excludeNuts)
    }

    // ---------- 라우터 ----------

    @Test fun `원하는 거 추천은 가격 목록이 아니라 RAG`() {
        assertTrue(QueryRouter.route("원하는 거 추천해줘") is Route.Rag)
    }

    @Test fun `특정 상품 가격은 그 상품만`() {
        val r = QueryRouter.route("드림카카오 얼마야?") as Route.Direct
        assertEquals("롯데 드림카카오 82% GABA 86G - 3,990원", r.text)
    }

    @Test fun `브랜드만 말하면 그 브랜드 상품 전부`() {
        val r = QueryRouter.route("린트 가격") as Route.Direct
        assertEquals(2, r.text.lines().size)
        assertTrue(r.text.lines().all { it.startsWith("린트") })
    }

    @Test fun `별칭은 긴 것 우선`() {
        val r = QueryRouter.route("린트 엑설런스 얼마") as Route.Direct
        assertEquals(1, r.text.lines().size)
    }

    @Test fun `전체 가격`() {
        val r = QueryRouter.route("가격 알려줘") as Route.Direct
        assertEquals(ProductCatalog.products.size, r.text.lines().size)
    }

    @Test fun `매장 주소`() {
        val r = QueryRouter.route("강남점 주소 알려줘") as Route.Direct
        assertEquals("초코픽 강남점 - 서울특별시 강남구 테헤란로", r.text)
        val r2 = QueryRouter.route("둔산점 어디야") as Route.Direct
        assertTrue(r2.text.contains("둔산"))
        val r3 = QueryRouter.route("부산 매장 어디있어") as Route.Direct
        assertEquals(2, r3.text.lines().size)
    }

    @Test fun `매장 전체`() {
        val r = QueryRouter.route("매장 어디 있어?") as Route.Direct
        assertEquals(20, r.text.lines().size)
    }

    @Test fun `조건이 있으면 가격 질문이어도 RAG + 필터`() {
        val r = QueryRouter.route("5천원 이하로 뭐 있어?") as Route.Rag
        assertEquals(5000, r.constraints.maxPrice)
    }

    @Test fun `이어지는 질문 그거 얼마`() {
        val last = listOf("choc_lindt_excellence_dark_70", "choc_lotte_dream_cacao_82")
        val r = QueryRouter.route("2번 얼마야?", last) as Route.Direct
        assertTrue(r.text.startsWith("롯데 드림카카오"))
        val r2 = QueryRouter.route("그거 가격은?", last) as Route.Direct
        assertEquals(2, r2.text.lines().size)
    }

    @Test fun `SQL로 처리한 조건 문구는 임베딩 문장에서 뺀다`() {
        val r = QueryRouter.route("5천원 이하로 달지 않은 거 있어?") as Route.Rag
        assertEquals(5000, r.constraints.maxPrice)
        assertFalse(r.query.contains("5천원"))
        assertTrue(r.query.contains("달지 않은"))
        assertEquals("5천원 이하로 달지 않은 거 있어?", r.original)
        assertFalse(r.generic)
    }

    @Test fun `특징 없는 추천은 generic`() {
        assertTrue((QueryRouter.route("원하는 거 추천해줘") as Route.Rag).generic)
        val allergy = QueryRouter.route("땅콩 알레르기 있는데 먹을 만한 거 추천해줘") as Route.Rag
        assertTrue(allergy.constraints.excludeNuts)
        assertTrue(allergy.generic)
        assertFalse((QueryRouter.route("여자친구 선물로 초콜릿 추천해줘") as Route.Rag).generic)
        assertFalse((QueryRouter.route("치즈케이크 있어?") as Route.Rag).generic)
    }

    @Test fun `인사 감사 작별 도움말은 고정 문장`() {
        fun direct(q: String) = (QueryRouter.route(q) as Route.Direct).text
        assertTrue(direct("hello").startsWith("안녕하세요"))
        assertTrue(direct("안녕하세요~").startsWith("안녕하세요"))
        assertTrue(direct("Hi!").startsWith("안녕하세요"))
        assertTrue(direct("감사합니다").startsWith("도움이 됐다니"))
        assertTrue(direct("고마워요 ㅎㅎ").startsWith("도움이 됐다니"))
        assertTrue(direct("안녕히 계세요").startsWith("이용해 주셔서"))
        assertTrue(direct("뭐 할 수 있어?").startsWith("저는 ChocoPick"))
    }

    @Test fun `인사에 요청이 섞이면 요청으로 간다`() {
        assertTrue(QueryRouter.route("안녕! 선물용 초콜릿 추천해줘") is Route.Rag)
        val r = QueryRouter.route("고마워 그럼 2번 얼마야?", listOf("choc_kinder_t4_50", "choc_lotte_dream_cacao_82")) as Route.Direct
        assertTrue(r.text.startsWith("롯데 드림카카오"))
        assertTrue(QueryRouter.route("오늘 날씨 어때") is Route.Rag) // 범위 밖은 검색 기준값에서 걸러 안내
    }

    @Test fun `상품을 지목한 설명 질문은 그 상품으로 고정`() {
        val r = QueryRouter.route("페레로로쉐 맛 어때?") as Route.Rag
        assertEquals(listOf("choc_ferrero_rocher_t8_heart"), r.pinnedIds)
    }

    // ---------- 문서 빌더 ----------

    private fun review(content: String, rating: Float = 5f) =
        Review(reviewId = content, productId = "p", uid = "secret-uid", nickname = "홍길동",
            rating = rating, content = content, createdAt = 1, updatedAt = 1)

    @Test fun `리뷰 3개 미만이면 상품 정보만, 가격과 개인정보는 넣지 않음`() {
        val p = ProductCatalog.byId("choc_lindt_excellence_dark_70")!!
        val profile = ProductCatalog.profiles[p.productId]
        val few = ProductDocBuilder.build(p, profile, listOf(review("맛있음"), review("진함")))
        assertFalse(few.text.contains("리뷰"))
        assertTrue(few.text.contains("카카오 70%"))
        assertFalse(few.text.contains("6,390") || few.text.contains("6390"))

        val many = ProductDocBuilder.build(p, profile, listOf(review("쌉싸름"), review("선물용"), review("진함", 4f)))
        assertTrue(many.text.contains("리뷰(평균 4.7점, 3개)"))
        assertFalse(many.text.contains("홍길동") || many.text.contains("secret-uid"))
    }

    @Test fun `문장이 같으면 해시가 같고 모델 버전이 바뀌면 달라짐`() {
        assertEquals(ProductDocBuilder.hash("a", "v1"), ProductDocBuilder.hash("a", "v1"))
        assertFalse(ProductDocBuilder.hash("a", "v1") == ProductDocBuilder.hash("a", "v2"))
    }

    // ---------- 출력 정리 ----------

    @Test fun `Gemma가 가격을 말한 문장은 버림`() {
        val out = PromptBuilder.sanitize("1번은 쌉싸름해요. 가격은 6,390원이에요. 2번은 선물용으로 좋아요.")
        assertEquals("1번은 쌉싸름해요. 2번은 선물용으로 좋아요.", out)
    }

    @Test fun `세 문장까지만`() {
        assertEquals("a. b. c.", PromptBuilder.sanitize("a. b. c. d."))
    }
}
