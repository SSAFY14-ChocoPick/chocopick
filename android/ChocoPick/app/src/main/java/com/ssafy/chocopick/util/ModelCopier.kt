package com.ssafy.chocopick.util

import android.content.Context
import java.io.File
import java.io.FileNotFoundException

/**
 * assets/models 의 모델 파일을 내부 저장소로 한 번만 복사한다.
 * (MediaPipe는 파일 경로로 모델을 읽어야 하고, 수백 MB 파일을 매번 assets에서 읽으면 느리다)
 */
object ModelCopier {

    const val GEMMA_LLM = "gemma3-1b-it-int4.litertlm"
    const val EMBEDDING_GEMMA = "embedding_gemma.task"

    fun copyIfNeeded(context: Context, fileName: String = GEMMA_LLM): File {
        val out = File(context.filesDir, fileName)
        if (out.exists() && out.length() > 0) return out

        val tmp = File(context.filesDir, "$fileName.part")
        try {
            context.assets.open("models/$fileName").use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: FileNotFoundException) {
            tmp.delete()
            throw IllegalStateException(
                "모델 파일이 없어요: assets/models/$fileName (assets/models/README.md 참고)", e
            )
        }
        // 복사 중 앱이 죽어도 반쪽 파일이 남지 않도록 다 받은 뒤 이름을 바꾼다
        if (!tmp.renameTo(out)) throw IllegalStateException("모델 파일 저장 실패: $fileName")
        return out
    }
}
