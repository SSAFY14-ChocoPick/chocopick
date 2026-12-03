package com.ssafy.chocopick.ai

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 전체 흐름 확인 (실기기/에뮬레이터 + 두 모델 필요): 규칙 라우터 → 검색 → Gemma 3 1B 답변.
 * 실행 후 adb logcat -s ChatSmoke
 */
@RunWith(AndroidJUnit4::class)
class ChatEngineSmokeTest {

    private val questions = listOf(
        "강남점 주소 알려줘",
        "린트 얼마야?",
        "원하는 거 추천해줘",
        "여자친구 선물로 초콜릿 추천해줘",
        "5천원 이하로 달지 않은 거 있어?",
        "땅콩 알레르기 있는데 먹을 만한 거 추천해줘",
        "2번 얼마야?",
        "치즈케이크 있어?",
    )

    @Test
    fun conversation() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val t0 = System.currentTimeMillis()
        val status = ChatEngine.initialize(ctx)
        Log.i(TAG, "init: $status (${System.currentTimeMillis() - t0}ms)")

        for (q in questions) {
            val start = System.currentTimeMillis()
            val reply = ChatEngine.answer(q).text
            Log.i(TAG, "\n[Q] $q  (${System.currentTimeMillis() - start}ms)\n[A] $reply")
            assertTrue("빈 답변: $q", reply.isNotBlank())
        }
        ChatEngine.close()
    }

    private companion object { const val TAG = "ChatSmoke" }
}
