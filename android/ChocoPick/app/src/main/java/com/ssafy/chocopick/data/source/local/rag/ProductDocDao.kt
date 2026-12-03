package com.ssafy.chocopick.data.source.local.rag

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface ProductDocDao {

    @Query("SELECT * FROM product_doc")
    suspend fun getAll(): List<ProductDocEntity>

    @Query("SELECT COUNT(*) FROM product_doc WHERE modelVersion = :modelVersion")
    suspend fun count(modelVersion: String): Int

    @Query("SELECT productId, textHash FROM product_doc")
    suspend fun getHashes(): List<DocHash>

    /**
     * 숫자 조건은 임베딩이 구분하지 못하므로 벡터 비교 전에 SQL로 먼저 거른다.
     * null / false 인 조건은 적용하지 않는다.
     */
    @Query(
        """
        SELECT * FROM product_doc
        WHERE modelVersion = :modelVersion
          AND (:maxPrice IS NULL OR price <= :maxPrice)
          AND (:minPrice IS NULL OR price >= :minPrice)
          AND (:minCacao IS NULL OR cacaoPercent >= :minCacao)
          AND (:sugarFreeOnly = 0 OR sugarFree = 1)
          AND (:excludeNuts = 0 OR containsNuts = 0)
        """
    )
    suspend fun findCandidates(
        modelVersion: String,
        maxPrice: Int?,
        minPrice: Int?,
        minCacao: Int?,
        sugarFreeOnly: Boolean,
        excludeNuts: Boolean,
    ): List<ProductDocEntity>

    @Query("SELECT * FROM product_doc WHERE modelVersion = :modelVersion AND productId IN (:ids)")
    suspend fun findByIds(modelVersion: String, ids: List<String>): List<ProductDocEntity>

    @Upsert
    suspend fun upsert(docs: List<ProductDocEntity>)

    @Query("DELETE FROM product_doc WHERE productId NOT IN (:keepIds)")
    suspend fun deleteNotIn(keepIds: List<String>)
}

data class DocHash(val productId: String, val textHash: String)
