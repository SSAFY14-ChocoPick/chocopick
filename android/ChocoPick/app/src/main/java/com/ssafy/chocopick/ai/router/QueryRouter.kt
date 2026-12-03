package com.ssafy.chocopick.ai.router

import com.ssafy.chocopick.ai.HardcodedContext
import com.ssafy.chocopick.ai.rag.ProductCatalog
import com.ssafy.chocopick.ai.rag.QueryConstraints
import com.ssafy.chocopick.data.model.Product

sealed interface Route {
    /** 정답이 하나인 질문: 코드가 앱 데이터로 바로 답한다 (AI 호출 없음) */
    data class Direct(val text: String) : Route

    /**
     * 추천/설명 질문: RAG 검색 + Gemma
     * @param query      임베딩할 문장 (SQL로 처리한 조건 문구는 뺀 것)
     * @param original   사용자가 쓴 원래 질문 (Gemma 프롬프트용)
     * @param generic    "추천해줘", "먹을 만한 거"처럼 특징 없는 막연한 추천 → 유사도 기준값으로 거절하지 않는다
     */
    data class Rag(
        val query: String,
        val constraints: QueryConstraints,
        val pinnedIds: List<String> = emptyList(),
        val original: String = query,
        val generic: Boolean = false,
    ) : Route
}

/**
 * Gemma를 부르기 전에 실행되는 규칙 라우터.
 *
 * 예전 ruleBasedReply()는 키워드 포함 여부만 봐서
 *  - "원하는 거 추천해줘" 의 '원' 에 걸려 가격 목록이 나왔고
 *  - "린트 얼마야?" 에도 19개 가격 전체가 나왔다.
 * 그래서 [대상(상품/매장)을 실제 목록과 대조] + [의도] 를 묶어서 판단한다.
 */
object QueryRouter {

    private val PRICE = Regex("가격|얼마|몇원|값이|값은|비싸|저렴")
    private val ADDRESS = Regex("주소|어디|위치|가는길|찾아가")
    private val STORE = Regex("매장|지점|점포")
    private val MENU = Regex("메뉴|상품목록|뭐팔|뭐있|무슨상품|무슨초콜릿|종류")
    private val RECOMMEND = Regex("추천|골라|어떤|좋은|어울|맛있|선물|뭐가|먹을|괜찮")
    private val REFERENCE = Regex("그거|그것|이거|이것|저거|걔")
    /** 이것만 남으면 '특징 없는 추천' (원하는 거 추천해줘, 먹을 만한 거 있어?) */
    private val FILLER = Regex("추천|해\\s*줘|해\\s*주세요|해\\s*줄래|원하는|아무거나|아무|좋은|괜찮은|먹을|만한|있어|있나요|있을까|있는데|뭐가|뭐|거|것|좀|하나|초콜릿|초코|요|[?!.~]")
    private val ORDINAL = listOf(
        Regex("1번|첫번째|첫째") to 0,
        Regex("2번|두번째|둘째") to 1,
        Regex("3번|세번째|셋째") to 2,
    )

    /** 할 수 있는 일 안내 (인사, 도움말, 범위 밖 질문에 공통) */
    const val CAPABILITIES =
        "초콜릿 추천, 가격, 매장 위치를 물어보세요.\n예) 선물용 초콜릿 추천해줘 · 린트 얼마야? · 강남점 주소"

    /**
     * 인사/감사/작별/도움말: 닫힌 집합이고 데이터에서 찾을 정보가 없으므로 고정 문장으로 답한다.
     * 근거 문서 없이 1B 모델에게 잡담을 맡기면 없는 행사나 상품을 지어낼 수 있다.
     * 순서가 우선순위 ("안녕히 가세요"는 인사보다 작별이 먼저).
     */
    private val SMALL_TALK = listOf(
        Regex("안녕히|잘가|잘있어|바이|bye|다음에또|또올게") to "이용해 주셔서 감사해요. 다음에 또 만나요 👋",
        Regex("고마워|고맙|감사|thank|땡큐|ㄱㅅ") to "도움이 됐다니 다행이에요 😊 더 궁금한 게 있으면 물어보세요.",
        Regex("뭐할수있|뭘할수있|무엇을할수|도움말|사용법|help|누구야|너는누구|넌누구") to "저는 ChocoPick 상품과 매장을 안내하는 챗봇이에요.\n$CAPABILITIES",
        Regex("안녕|하이|헬로|hello|hi|hey|반가워|반갑|ㅎㅇ|좋은아침") to "안녕하세요! ChocoPick 챗봇이에요 😊\n$CAPABILITIES",
    )
    /** 인사말을 지우고 이것만 남으면 '인사뿐인 메시지' */
    private val SMALL_TALK_REST = Regex("요|세요|해요|합니다|니다|님|챗봇|초코픽|chocopick|[ㅎㅋㅠㅜ^~!?.,]")

    /**
     * @param lastRecommendedIds 직전 답변에서 추천한 상품 (이어지는 질문 "그거 얼마야?" 처리용)
     */
    fun route(input: String, lastRecommendedIds: List<String> = emptyList()): Route {
        val q = input.lowercase().replace(Regex("\\s+"), "")

        // 0) 인사/감사/작별/도움말만 있는 메시지 → 고정 문장 ("안녕! 선물 추천해줘"처럼 요청이 섞이면 요청으로 간다)
        smallTalkReply(q)?.let { return Route.Direct(it) }

        val constraints = QueryConstraints.parse(input)
        val wantsRecommend = RECOMMEND.containsMatchIn(q)

        val products = matchProducts(q).ifEmpty { resolveReference(q, lastRecommendedIds) }
        val stores = HardcodedContext.findStores(q)

        // 1) 특정 매장: "강남점 주소", "둔산점 어디야"
        if (stores.isNotEmpty() && products.isEmpty() && !wantsRecommend) {
            return Route.Direct(HardcodedContext.storesText(stores))
        }
        // 2) 매장 전체: "매장 어디 있어?"
        if ((STORE.containsMatchIn(q) || ADDRESS.containsMatchIn(q)) && products.isEmpty() && !wantsRecommend) {
            return Route.Direct(HardcodedContext.allStoresText())
        }
        // 3) 특정 상품 가격: "린트 얼마야?", "그거 얼마야?"
        if (products.isNotEmpty() && PRICE.containsMatchIn(q)) {
            return Route.Direct(priceText(products))
        }
        // 4) 전체 가격: "가격 알려줘" (조건/추천이 섞이면 RAG로: "5천원 이하 추천")
        if (PRICE.containsMatchIn(q) && constraints.isEmpty && !wantsRecommend) {
            return Route.Direct(priceText(ProductCatalog.products))
        }
        // 5) 메뉴 목록: "뭐 팔아?"
        if (MENU.containsMatchIn(q) && constraints.isEmpty && !wantsRecommend && products.isEmpty()) {
            return Route.Direct(
                ProductCatalog.products.mapIndexed { i, p -> "${i + 1}. ${p.name}" }.joinToString("\n")
            )
        }
        // 6) 상품이 특정된 설명 질문: "린트 다크 어때?" → 그 상품만 근거로
        if (products.isNotEmpty() && !wantsRecommend) {
            return Route.Rag(input, constraints, pinnedIds = products.map { it.productId }, original = input)
        }
        // 7) 나머지: 추천/설명 → RAG (SQL로 처리한 조건 문구는 임베딩에서 뺀다)
        val semantic = QueryConstraints.stripHandled(input).ifBlank { input }
        return Route.Rag(semantic, constraints, original = input, generic = isGeneric(semantic))
    }

    internal fun smallTalkReply(noSpaceLower: String): String? {
        val hit = SMALL_TALK.firstOrNull { (re, _) -> re.containsMatchIn(noSpaceLower) } ?: return null
        var rest = noSpaceLower
        SMALL_TALK.forEach { (re, _) -> rest = rest.replace(re, "") }
        rest = rest.replace(SMALL_TALK_REST, "")
        return if (rest.length < 2) hit.second else null
    }

    internal fun isGeneric(semanticQuery: String): Boolean =
        semanticQuery.replace(FILLER, "").replace(Regex("\\s+"), "").length < 2

    fun priceText(products: List<Product>): String =
        products.joinToString("\n") { "${it.name} - ${"%,d".format(it.price)}원" }

    /** 상품 전체 이름 또는 별칭(프로필의 aliases)이 질문에 들어 있으면 그 상품 */
    internal fun matchProducts(noSpaceLower: String): List<Product> {
        val byFullName = ProductCatalog.products.filter {
            noSpaceLower.contains(it.name.lowercase().replace(" ", ""))
        }
        if (byFullName.isNotEmpty()) return byFullName

        // 별칭은 긴 것부터 맞춰 본다 ("린트 엑설런스"가 "린트"보다 먼저)
        val hits = ProductCatalog.profiles.values
            .flatMap { p -> p.aliases.map { it.lowercase().replace(" ", "") to p.productId } }
            .sortedByDescending { it.first.length }
            .filter { (alias, _) -> noSpaceLower.contains(alias) }
        if (hits.isEmpty()) return emptyList()
        val longest = hits.first().first.length
        return hits.filter { it.first.length == longest }
            .mapNotNull { (_, id) -> ProductCatalog.byId(id) }
            .distinctBy { it.productId }
    }

    private fun resolveReference(q: String, last: List<String>): List<Product> {
        if (last.isEmpty()) return emptyList()
        ORDINAL.firstOrNull { (re, _) -> re.containsMatchIn(q) }?.let { (_, idx) ->
            return listOfNotNull(last.getOrNull(idx)?.let(ProductCatalog::byId))
        }
        if (REFERENCE.containsMatchIn(q)) return last.mapNotNull(ProductCatalog::byId)
        return emptyList()
    }
}
