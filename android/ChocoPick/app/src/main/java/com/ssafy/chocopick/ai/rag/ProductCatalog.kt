package com.ssafy.chocopick.ai.rag

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.ssafy.chocopick.data.model.Product

/** RAG 문서에 들어가는 객관 정보 (assets/rag/product_profiles.json) */
data class ProductProfile(
    val productId: String = "",
    val aliases: List<String> = emptyList(),
    val cacaoPercent: Int? = null,
    val sugarFree: Boolean = false,
    val containsNuts: Boolean = false,
    val tags: List<String> = emptyList(),
    val description: String = "",
    val needsCheck: Boolean = false,
)

/**
 * 상품 목록 + 프로필.
 * - 처음엔 앱에 들어 있는 products_fallback.json 으로 시작 (첫 실행부터 오프라인이어도 동작)
 * - 동기화 때 Firebase 최신 값으로 교체
 * 규칙 라우터(가격 즉답)와 문서 빌더가 같은 목록을 본다.
 */
object ProductCatalog {

    private val gson = Gson()

    @Volatile var products: List<Product> = emptyList()
        private set
    @Volatile var profiles: Map<String, ProductProfile> = emptyMap()
        private set

    fun loadBundled(context: Context) {
        if (products.isNotEmpty()) return
        val assets = context.assets
        loadFromJson(
            productsJson = assets.open("rag/products_fallback.json").bufferedReader().use { it.readText() },
            profilesJson = assets.open("rag/product_profiles.json").bufferedReader().use { it.readText() },
        )
    }

    /** 단위 테스트에서도 같은 JSON 으로 불러올 수 있도록 분리 */
    fun loadFromJson(productsJson: String, profilesJson: String) {
        val root = gson.fromJson(productsJson, JsonObject::class.java).getAsJsonObject("products")
        products = root.entrySet().map { (id, obj) ->
            gson.fromJson(obj, Product::class.java).copy(productId = id)
        }
        profiles = gson.fromJson(profilesJson, ProfileFile::class.java).profiles.associateBy { it.productId }
    }

    fun replaceProducts(fresh: List<Product>) {
        if (fresh.isNotEmpty()) products = fresh
    }

    fun byId(id: String): Product? = products.firstOrNull { it.productId == id }

    private data class ProfileFile(val profiles: List<ProductProfile> = emptyList())
}
