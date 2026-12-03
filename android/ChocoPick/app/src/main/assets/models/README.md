# Local model assets

Large model files (`.litertlm`, `.task`) are tracked with Git LFS.

After cloning the repository, run:

```sh
git lfs pull
```

That's all the app needs. The chatbot uses two models, both copied to internal storage by `ModelCopier` on first launch:

- **`gemma3-1b-it-int4.litertlm`**: answer generation (MediaPipe LLM Inference)
- **`embedding_gemma.task`**: product search embeddings (see below)

## RAG embedding model: `embedding_gemma.task` (EmbeddingGemma 300M)

The chatbot's product search embeds questions and products with **EmbeddingGemma 300M** through MediaPipe `TextEmbedder` (`com.google.mediapipe:tasks-text`). It is tracked with Git LFS like the Gemma model, so `git lfs pull` fetches it too.

- Source: https://huggingface.co/litert-community/MediaPipe-TextEmbedder-EmbeddingGemma-300M (public, revision `93c96b51d328c85e4cbbfe3039d3cd9b98d8a55d`)
- Size: 183,816,181 bytes
- SHA-256: `913b7a1edc7c7c3d1da3979ec1d0648ed9e0a370f181bb59ab177ca4b97707ad`

To re-download it manually:

```sh
curl -L --fail -o embedding_gemma.task https://huggingface.co/litert-community/MediaPipe-TextEmbedder-EmbeddingGemma-300M/resolve/93c96b51d328c85e4cbbfe3039d3cd9b98d8a55d/embedding_gemma.task
shasum -a 256 embedding_gemma.task
```

The Gemma models (`gemma3-1b-it-int4`, EmbeddingGemma) are provided under the [Gemma Terms of Use](https://ai.google.dev/gemma/terms).

## Optional: `gemma-3n-E2B` (larger model)

`gemma-3n-E2B-it-int4.litertlm` is stored as split LFS files (the single file exceeds GitHub's LFS object limit). It is **not used by default** — reassemble it only if you switch `ModelCopier` to this model:

```sh
cat gemma-3n-E2B-it-int4.litertlm.part-aa gemma-3n-E2B-it-int4.litertlm.part-ab > gemma-3n-E2B-it-int4.litertlm
```
