// app/src/main/java/com/ssafy/chocopick/ai/HardcodedContext.kt
package com.ssafy.chocopick.ai

object HardcodedContext {

    // ✅ 매장 (하드코딩)
    private val STORES = listOf(
        StoreInfo("store_001", "초코픽 강남점", "서울", "서울특별시 강남구 테헤란로"),
        StoreInfo("store_002", "초코픽 홍대점", "서울", "서울특별시 마포구 양화로"),
        StoreInfo("store_003", "초코픽 잠실점", "서울", "서울특별시 송파구 올림픽로"),
        StoreInfo("store_004", "초코픽 수원점", "경기", "경기도 수원시 팔달구"),
        StoreInfo("store_005", "초코픽 성남점", "경기", "경기도 성남시 분당구"),
        StoreInfo("store_006", "초코픽 인천점", "인천", "인천광역시 남동구"),
        StoreInfo("store_007", "초코픽 대전 둔산점", "대전", "대전광역시 서구 둔산동"),
        StoreInfo("store_008", "초코픽 광주 상무점", "광주", "광주광역시 서구 치평동"),
        StoreInfo("store_009", "초코픽 대구 동성로점", "대구", "대구광역시 중구 동성로"),
        StoreInfo("store_010", "초코픽 부산 서면점", "부산", "부산광역시 부산진구 서면"),
        StoreInfo("store_011", "초코픽 부산 해운대점", "부산", "부산광역시 해운대구"),
        StoreInfo("store_012", "초코픽 울산 삼산점", "울산", "울산광역시 남구 삼산동"),
        StoreInfo("store_013", "초코픽 창원 상남점", "경남", "경상남도 창원시 성산구 상남동"),
        StoreInfo("store_014", "초코픽 포항 북구점", "경북", "경상북도 포항시 북구"),
        StoreInfo("store_015", "초코픽 구미 인동점", "경북", "경상북도 구미시 인동"),
        StoreInfo("store_016", "초코픽 구미 진평점", "경북", "경상북도 구미시 진평동"),
        StoreInfo("store_017", "초코픽 전주 한옥마을점", "전북", "전라북도 전주시 완산구"),
        StoreInfo("store_018", "초코픽 춘천점", "강원", "강원도 춘천시 중앙로"),
        StoreInfo("store_019", "초코픽 청주 성안길점", "충북", "충청북도 청주시 상당구"),
        StoreInfo("store_020", "초코픽 제주 연동점", "제주", "제주특별자치도 제주시 연동"),
    )

    data class StoreInfo(
        val id: String,
        val name: String,
        val region: String,
        val address: String
    )

    fun allStoresText(): String =
        STORES.mapIndexed { i, s -> "${i + 1}. ${s.name} - ${s.address}" }.joinToString("\n")

    /**
     * 질문(띄어쓰기 제거)에서 매장을 찾는다.
     * "강남점" → 강남점, "둔산점" → 대전 둔산점, "부산 매장" → 부산 두 곳
     */
    fun findStores(noSpaceQuery: String): List<StoreInfo> {
        val q = noSpaceQuery
        // 1) 지점 이름으로 정확히: "강남점", "대전둔산점", "둔산점"
        val byName = STORES.filter { s ->
            val short = s.name.removePrefix("초코픽").replace(" ", "")          // "대전둔산점"
            val branch = s.name.split(" ").last()                               // "둔산점"
            q.contains(short) || q.contains(branch)
        }
        if (byName.isNotEmpty()) return byName
        // 2) 도시 이름으로: "부산", "구미" (첫 단어가 '점'으로 끝나지 않는 지점만)
        return STORES.filter { s ->
            val city = s.name.removePrefix("초코픽 ").split(" ").first()
            !city.endsWith("점") && q.contains(city)
        }
    }

    fun storesText(stores: List<StoreInfo>): String =
        stores.joinToString("\n") { "${it.name} - ${it.address}" }
}
