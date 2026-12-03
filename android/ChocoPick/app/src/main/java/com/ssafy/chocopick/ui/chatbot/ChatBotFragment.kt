package com.ssafy.chocopick.ui.chatbot

import android.os.Bundle
import android.view.*
import android.view.inputmethod.InputMethodManager
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ssafy.chocopick.ai.ChatEngine
import com.ssafy.chocopick.databinding.FragmentChatbotBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatBotFragment : Fragment() {

    private var _binding: FragmentChatbotBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: ChatAdapter

    private var engineReady = false
    private var busy = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentChatbotBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = ChatAdapter()
        binding.rvChat.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        binding.rvChat.adapter = adapter

        addBot("안녕하세요 😊 무엇을 도와드릴까요?")

        // 모델 복사(수백 MB) + 로딩은 오래 걸리므로 백그라운드에서. 예전엔 메인 스레드라 화면이 멈췄다
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val status = withContext(Dispatchers.IO) { ChatEngine.initialize(appContext) }
            engineReady = true
            addBot(status)
        }

        binding.btnSend.setOnClickListener { send() }
    }

    private fun send() {
        val text = binding.etMessage.text.toString().trim()
        if (text.isEmpty() || busy) return

        addUser(text)
        binding.etMessage.setText("")
        hideKeyboard()

        if (!engineReady) {
            addBot("⏳ 모델 준비 중이에요.")
            return
        }

        busy = true
        binding.btnSend.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            // 검색 + 추론은 수 초 걸리는 블로킹 작업
            val reply = withContext(Dispatchers.Default) {
                runCatching { ChatEngine.answer(text).text }
                    .getOrElse { "⚠️ 답변 중 문제가 생겼어요: ${it.message}" }
            }
            if (reply.isNotBlank()) addBot(reply)
            busy = false
            binding.btnSend.isEnabled = true
        }
    }

    private fun addUser(text: String) {
        adapter.submit(ChatMessage(text, true))
        scroll()
    }

    private fun addBot(text: String) {
        adapter.submit(ChatMessage(text, false))
        scroll()
    }

    private fun scroll() {
        binding.rvChat.scrollToPosition(adapter.itemCount - 1)
    }

    private fun hideKeyboard() {
        requireContext().getSystemService<InputMethodManager>()
            ?.hideSoftInputFromWindow(binding.etMessage.windowToken, 0)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        ChatEngine.close()
        _binding = null
    }
}
