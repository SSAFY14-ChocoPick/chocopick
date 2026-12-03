package com.ssafy.chocopick.ai.rag

import android.util.Log
import com.ssafy.chocopick.data.model.Product
import com.ssafy.chocopick.data.model.Review
import com.ssafy.chocopick.data.source.firebase.realtime.ProductDataSource
import com.ssafy.chocopick.data.source.firebase.realtime.ReviewDataSource
import com.ssafy.chocopick.data.source.local.rag.ProductDocDao
import com.ssafy.chocopick.data.source.local.rag.ProductDocEntity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

private const val TAG = "RagIndexer"

/**
 * 준비 단계(인덱싱): 상품 + 리뷰 → 문장 → EmbeddingGemma → Room.
 *
 * 데이터(상품 19개 + 리뷰)는 작으니 매번 전부 받고, 비싼 임베딩은 문장이 바뀐 상품만 다시 한다.
 * updatedAt 증분 방식은 리뷰 '삭제'를 알아챌 수 없어서 쓰지 않았다(삭제되면 updatedAt 도 같이 사라짐).
 */
class RagIndexer(
    private val dao: ProductDocDao,
    private val embedder: Embedder,
    // 함수로 받아서 테스트에서 오프라인 상황을 흉내 낼 수 있게 한다 (Firebase 객체도 실제로 쓸 때만 만든다)
    private val fetchProducts: suspend () -> List<Product> = { ProductDataSource().fetchProduct() },
    private val fetchReviews: suspend (productId: String) -> List<Review> = { ReviewDataSource().getReviews(it, limit = 50) },
) {
    private val mutex = Mutex()

    data class Report(val total: Int, val reEmbedded: Int, val online: Boolean)

    /**
     * 인덱스가 비어 있으면 네트워크를 기다리지 않고 앱에 들어 있는 상품 정보로 먼저 만든다.
     * (예전엔 Firebase 응답을 최대 15초 기다린 뒤에 만들어서 첫 추천 질문이 20초 걸렸다)
     */
    suspend fun ensureIndex(): Unit = mutex.withLock {
        val existing = currentHashes()
        if (existing.isNotEmpty()) return
        val changed = index(ProductCatalog.products, emptyMap(), existing)
        Log.d(TAG, "bootstrap from bundled data: ${changed}개 임베딩")
    }

    /** Firebase 최신 상품 + 리뷰로 바뀐 상품만 다시 임베딩. 오프라인이면 기존 인덱스를 그대로 둔다 */
    suspend fun sync(): Report {
        ensureIndex()
        return mutex.withLock {
            val existing = currentHashes()
            val remote = runCatching { fetchRemote() }
                .onFailure { Log.w(TAG, "동기화 실패, 오프라인으로 처리: ${it.message}") }
                .getOrNull()
                ?: return@withLock Report(existing.size, 0, online = false)

            val (products, reviewsById) = remote
            val changed = index(products, reviewsById, existing)
            dao.deleteNotIn(products.map { it.productId })
            Log.d(TAG, "sync done: total=${products.size}, reEmbedded=$changed, online=true")
            Report(products.size, changed, online = true)
        }
    }

    private suspend fun currentHashes(): Map<String, String> =
        dao.getHashes().associate { it.productId to it.textHash }

    /** 문서 만들기 → 문장이 바뀐 상품만 임베딩 → 저장. 다시 임베딩한 개수를 돌려준다 */
    private suspend fun index(
        products: List<Product>,
        reviewsById: Map<String, List<Review>>,
        existing: Map<String, String>,
    ): Int {
        val changed = mutableListOf<ProductDocEntity>()
        for (p in products) {
            val draft = ProductDocBuilder.build(p, ProductCatalog.profiles[p.productId], reviewsById[p.productId].orEmpty())
            val hash = ProductDocBuilder.hash(draft.text, Embedder.MODEL_VERSION)
            if (existing[p.productId] == hash) continue

            val vector = embedder.embedDocument(title = p.name, text = draft.text)
            changed += ProductDocEntity(
                productId = p.productId,
                name = p.name,
                text = draft.text,
                textHash = hash,
                embedding = VectorMath.toBytes(vector),
                modelVersion = Embedder.MODEL_VERSION,
                price = p.price,
                type = p.type,
                cacaoPercent = draft.profile?.cacaoPercent,
                sugarFree = draft.profile?.sugarFree ?: false,
                containsNuts = draft.profile?.containsNuts ?: false,
                avgRating = draft.avgRating,
                reviewCount = draft.reviewCount,
                updatedAt = System.currentTimeMillis(),
            )
        }
        if (changed.isNotEmpty()) dao.upsert(changed)
        return changed.size
    }

    private suspend fun fetchRemote() = withTimeout(15_000) {
        coroutineScope {
            val products = fetchProducts()
            require(products.isNotEmpty()) { "상품이 비어 있음" }
            ProductCatalog.replaceProducts(products)

            val reviews: Map<String, List<Review>> = products.map { p ->
                async { p.productId to fetchReviews(p.productId) }
            }.awaitAll().toMap()

            products to reviews
        }
    }
}
