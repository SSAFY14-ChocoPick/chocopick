package com.ssafy.chocopick.data.source.local.rag

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * RAG 검색 단위: 상품 1개 = 문서 1개.
 *
 * - text      : 임베딩한 문장이자 Gemma에게 넘기는 근거 (가격은 넣지 않음 → 가격은 코드가 DB 값으로 출력)
 * - textHash  : 문장 + 임베딩 모델 버전의 해시. 동기화 때 바뀐 상품만 다시 임베딩하는 기준
 * - embedding : L2 정규화된 FloatArray를 바이트로 저장 (정규화돼 있어 코사인 유사도 = 내적)
 * - 나머지 컬럼 : 검색 전에 SQL로 범위를 좁히는 메타데이터 필터
 */
@Entity(tableName = "product_doc")
class ProductDocEntity(
    @PrimaryKey val productId: String,
    val name: String,
    val text: String,
    val textHash: String,
    val embedding: ByteArray,
    val modelVersion: String,
    val price: Int,
    val type: String,
    val cacaoPercent: Int?,
    val sugarFree: Boolean,
    val containsNuts: Boolean,
    val avgRating: Float,
    val reviewCount: Int,
    val updatedAt: Long,
)
