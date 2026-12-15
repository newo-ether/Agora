package com.newoether.agora.data

/** Declaration order is the picker order. Voice profiles persist the stable id, not the label. */
internal enum class ModelDownloadSource(val id: String, val host: String, val label: String = host) {
    HUGGING_FACE("huggingface", "huggingface.co", "Hugging Face"),
    HF_MIRROR_NET("hf-mirror-net", "hf-mirror.net"),
    HF_MIRROR("hf-mirror", "hf-mirror.com"),
    SUFY("sufy", "hf-cdn.sufy.com"),
    HF_MIRROR_BETA("hf-mirror-beta", "beta.hf-mirror.com");

    fun url(repo: String, revision: String, path: String) = "https://$host/$repo/resolve/$revision/$path"

    companion object {
        val DEFAULT = HUGGING_FACE

        fun fromId(id: String?): ModelDownloadSource = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
