package com.ssafy.chocopick.ai.rag

import com.ssafy.chocopick.data.model.Product
import com.ssafy.chocopick.data.model.Review
import java.security.MessageDigest
import java.util.Locale

/**
 * 상품 1개 = 문서 1개.
 *
 * JSON 대신 문장으로 만드는 이유: 임베딩 모델은 자연어로 학습해서 {"price":6390} 같은 조각은 의미가 잘 잡히지 않는다.
 * 가격을 문장에 넣지 않는 이유: 1B 모델이 숫자를 옮겨 적다 틀리므로 가격은 코드가 DB 값으로 출력한다.
 */
object ProductDocBuilder {

    /** 기존 AI 리뷰 요약과 같은 기준: 리뷰가 3개 미만이면 리뷰 없이 상품 정보만 */
    const val MIN_REVIEWS = 3
    /** EmbeddingGemma task 파일 한도 512토큰 → 리뷰는 최신 몇 개만, 짧게 */
    private const val MAX_REVIEWS = 6
    private const val MAX_REVIEW_CHARS = 60

    data class Draft(
        val product: Product,
        val profile: ProductProfile?,
        val text: String,
        val avgRating: Float,
        val reviewCount: Int,
    )

    fun build(product: Product, profile: ProductProfile?, reviews: List<Review>): Draft {
        // 닉네임, uid 는 쓰지 않는다 (개인정보를 AI 쪽으로 넘기지 않음)
        val valid = reviews.filter { it.content.isNotBlank() }
        val avg = if (valid.isEmpty()) 0f else valid.map { it.rating }.average().toFloat()

        val text = buildString {
            append("상품: ").append(product.name)
            if (product.type.isNotBlank()) append(" | 유형: ").append(product.type)
            if (product.manufacturer.isNotBlank()) append(" | 제조사: ").append(product.manufacturer)
            if (product.origin.isNotBlank()) append(" | 원산지: ").append(product.origin)

            profile?.let { p ->
                if (p.description.isNotBlank()) append("\n특징: ").append(p.description)
                val facts = buildList {
                    p.cacaoPercent?.let { add("카카오 $it%") }
                    if (p.sugarFree) add("무설탕")
                    if (p.containsNuts) add("견과류 포함")
                    addAll(p.tags)
                }
                if (facts.isNotEmpty()) append("\n키워드: ").append(facts.distinct().joinToString(", "))
            }

            if (valid.size >= MIN_REVIEWS) {
                append("\n리뷰(평균 ")
                append(String.format(Locale.KOREA, "%.1f", avg))
                append("점, ").append(valid.size).append("개): ")
                append(
                    valid.sortedByDescending { maxOf(it.updatedAt, it.createdAt) }
                        .take(MAX_REVIEWS)
                        .joinToString(" / ") { sanitize(it.content) }
                )
            }
        }
        return Draft(product, profile, text, avg, valid.size)
    }

    /** 문장이 같으면 벡터도 같다 → 해시가 같으면 다시 임베딩하지 않는다. 모델 버전도 섞어서 모델 교체 시 전부 갱신 */
    fun hash(text: String, modelVersion: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$modelVersion\n$text".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun sanitize(s: String): String =
        s.replace(Regex("\\s+"), " ").trim().take(MAX_REVIEW_CHARS)
}
