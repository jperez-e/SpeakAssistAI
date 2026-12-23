package com.speakassist.core

enum class ModelKind(val label: String) { SPEECH("Reconocimiento de voz"), LANGUAGE("Traducción y respuestas") }

data class ModelSpec(
    val id: String,
    val kind: ModelKind,
    val name: String,
    val description: String,
    val version: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    /** RAM aproximada necesaria: estimación (pesos + contexto), no medición en el teléfono. */
    val ramMb: Int,
    val license: String,
    val licenseUrl: String,
    val source: String,
    val template: ChatTemplate = ChatTemplate.CHATML_NO_THINK,
    val recommended: Boolean = false,
)

/** Únicos modelos que la app descarga: URL fijada a una revisión concreta y hash verificado. */
object ModelCatalog {
    private const val HF = "https://huggingface.co"
    private const val WHISPER = "$HF/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1"
    private const val MIT = "https://github.com/openai/whisper/blob/main/LICENSE"
    private const val APACHE = "https://www.apache.org/licenses/LICENSE-2.0"

    private fun whisper(size: String, desc: String, bytes: Long, sha: String, ram: Int, rec: Boolean = false) = ModelSpec(
        "whisper-$size", ModelKind.SPEECH, "Whisper ${size.replaceFirstChar { it.uppercase() }}", desc, "q5_1",
        "ggml-$size-q5_1.bin", "$WHISPER/ggml-$size-q5_1.bin", bytes, sha, ram, "MIT", MIT, "OpenAI · ggerganov/whisper.cpp", recommended = rec,
    )

    private fun qwen(id: String, name: String, desc: String, repo: String, rev: String, file: String, bytes: Long, sha: String, ram: Int, rec: Boolean = false) = ModelSpec(
        id, ModelKind.LANGUAGE, name, desc, file.substringAfterLast('-').substringBefore('.'), file, "$HF/$repo/resolve/$rev/$file",
        bytes, sha, ram, "Apache-2.0", APACHE, "Alibaba Qwen · $repo", recommended = rec,
    )

    val all: List<ModelSpec> = listOf(
        whisper("tiny", "El más rápido; se equivoca más con acentos y ruido.", 32_152_673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7", 200),
        whisper("base", "Equilibrio entre rapidez y precisión.", 59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898", 300, true),
        whisper("small", "Más preciso; bastante más lento.", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", 650),
        qwen("qwen3.5-0.8b", "Qwen3.5 0.8B", "Solo para pruebas o poca memoria: traduce regular y responde mal a menudo.", "unsloth/Qwen3.5-0.8B-GGUF", "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0",
            "Qwen3.5-0.8B-Q4_0.gguf", 507_154_688, "444406ddd926550c724ec18d5120a9d40ded44908a063b0e66e9a7e5464c652c", 900),
        qwen("qwen3-1.7b", "Qwen3 1.7B", "Más ligero que el recomendado; comete más errores al traducir modismos.", "unsloth/Qwen3-1.7B-GGUF", "d7f544eead698dbd1f15126ef60b45a1e1933222",
            "Qwen3-1.7B-Q4_0.gguf", 1_056_782_912, "c876f159707a4e4f70e045106c69db15bfc935a4981706fd4f65c6e7ea1e81c5", 1700),
        qwen("qwen3.5-2b", "Qwen3.5 2B", "El que mejor tradujo y respondió en nuestras pruebas de escritorio.", "unsloth/Qwen3.5-2B-GGUF", "f6d5376be1edb4d416d56da11e5397a961aca8ae",
            "Qwen3.5-2B-Q4_0.gguf", 1_214_873_856, "cd70221bebaee0503e0f6717e174250cd7825aa88438b3aabec9ad55731d9bb1", 1900, true),
        qwen("qwen3.5-4b", "Qwen3.5 4B", "Sin evaluar; más grande y previsiblemente más lento.", "unsloth/Qwen3.5-4B-GGUF", "e87f176479d0855a907a41277aca2f8ee7a09523",
            "Qwen3.5-4B-Q4_0.gguf", 2_583_221_408, "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb", 3400),
    )

    fun byId(id: String?): ModelSpec? = all.firstOrNull { it.id == id }
    fun recommended(kind: ModelKind): ModelSpec = all.first { it.kind == kind && it.recommended }
}
