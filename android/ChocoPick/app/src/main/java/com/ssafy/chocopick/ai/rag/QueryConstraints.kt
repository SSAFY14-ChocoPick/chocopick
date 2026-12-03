package com.ssafy.chocopick.ai.rag

/**
 * 질문 속 숫자/조건. 임베딩은 "4,990원"과 "5,990원"을 거의 같은 위치로 보내므로
 * 이런 조건은 정규식으로 뽑아 SQL 필터로 처리한다.
 */
data class QueryConstraints(
    val maxPrice: Int? = null,
    val minPrice: Int? = null,
    val minCacao: Int? = null,
    val sugarFreeOnly: Boolean = false,
    val excludeNuts: Boolean = false,
) {
    val isEmpty: Boolean
        get() = maxPrice == null && minPrice == null && minCacao == null && !sugarFreeOnly && !excludeNuts

    /** "조건에 맞는 상품이 없어요" 안내에 쓰는 사람이 읽는 설명 */
    fun describe(): String = buildList {
        maxPrice?.let { add("${"%,d".format(it)}원 이하") }
        minPrice?.let { add("${"%,d".format(it)}원 이상") }
        minCacao?.let { add("카카오 $it% 이상") }
        if (sugarFreeOnly) add("무설탕")
        if (excludeNuts) add("견과류 없음")
    }.joinToString(", ")

    companion object {
        // 금액: "5천원", "5000원", "1만원", "1만 5천원", "만원", "15,000원"
        private val AMOUNT = Regex("""((?:\d[\d,]*\s*만)?\s*(?:\d[\d,]*\s*천)?|\d[\d,]*|만)\s*원\s*(이하|미만|아래|안쪽|안으로|밑|까지|이상|넘는|초과|부터|보다\s*비싼|보다\s*싼)""")
        private val CACAO = Regex("""(?:카카오|cacao)\s*(\d{2})\s*%?\s*(이상|넘는|초과)?""", RegexOption.IGNORE_CASE)
        private val SUGAR_FREE = Regex("""무설탕|제로|설탕\s*(없|안\s*들|빼)|당\s*없|슈거\s*프리|sugar\s*free""", RegexOption.IGNORE_CASE)
        private val NO_NUTS = Regex("""(견과|땅콩|아몬드|헤이즐넛|넛)\S*\s*(없|빼|제외|안\s*들|말고)|(견과|땅콩)\s*알레르기|알레르기""")

        fun parse(input: String): QueryConstraints {
            var c = QueryConstraints()

            AMOUNT.findAll(input).forEach { m ->
                val amount = parseWon(m.groupValues[1]) ?: return@forEach
                val op = m.groupValues[2].replace(" ", "")
                c = when {
                    op in setOf("이상", "넘는", "초과", "부터", "보다비싼") -> c.copy(minPrice = amount)
                    op == "미만" -> c.copy(maxPrice = amount - 1)
                    else -> c.copy(maxPrice = amount)
                }
            }

            CACAO.find(input)?.let { m ->
                m.groupValues[1].toIntOrNull()?.let { c = c.copy(minCacao = it) }
            }
            if (SUGAR_FREE.containsMatchIn(input)) c = c.copy(sugarFreeOnly = true)
            if (NO_NUTS.containsMatchIn(input)) c = c.copy(excludeNuts = true)
            return c
        }

        /**
         * SQL 필터로 처리한 조건 문구(금액, 견과류 제외)를 임베딩할 문장에서 뺀다.
         * "5천원 이하로 달지 않은 거" 를 그대로 임베딩하면 '5천원 이하로' 때문에 의미가 흐려져
         * 정답(제로, 드림카카오)이 기준값 아래로 떨어졌다. 무설탕/카카오는 의미 검색에도 도움이 되어 남긴다.
         */
        fun stripHandled(input: String): String =
            input.replace(AMOUNT, " ")
                .replace(NO_NUTS, " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                // 조건 문구를 빼고 남은 조사: "5천원 이하로 달지 않은" → "로 달지 않은" → "달지 않은"
                .replace(Regex("^(으로|로|에서|에|짜리|정도)\\s+"), "")

        /** "1만 5천" → 15000, "5천" → 5000, "만" → 10000, "4,990" → 4990 */
        internal fun parseWon(raw: String): Int? {
            val s = raw.replace(",", "").replace(" ", "")
            if (s.isEmpty()) return null
            if (s == "만") return 10_000
            val man = Regex("""(\d+)만""").find(s)?.groupValues?.get(1)?.toInt() ?: 0
            val cheon = Regex("""(\d+)천""").find(s)?.groupValues?.get(1)?.toInt() ?: 0
            if (man > 0 || cheon > 0) return man * 10_000 + cheon * 1_000
            return s.toIntOrNull()
        }
    }
}
