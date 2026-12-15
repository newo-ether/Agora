package com.newoether.agora.sandbox

/**
 * Source used for the sandbox rootfs archive and the guest package manager.
 *
 * All choices point at the same upstream artifacts, so a download stays verifiable by the
 * pinned SHA-256 regardless of which mirror served it.
 */
enum class SandboxMirror(val id: String, val host: String? = null) {
    OFFICIAL("official"),
    ALIYUN("aliyun", "mirrors.aliyun.com"),
    HUAWEI("huawei", "mirrors.huaweicloud.com"),
    NJU("nju", "mirrors.nju.edu.cn"),
    TUNA("tuna", "mirrors.tuna.tsinghua.edu.cn");

    // Keep the host-side Alpine installer and the guest's apk repositories in lockstep.
    internal val alpineRepositories: List<String>
        get() {
            val base = "http://${host ?: "dl-cdn.alpinelinux.org"}/alpine/v3.21"
            return listOf("$base/main", "$base/community")
        }

    companion object {
        val DEFAULT = OFFICIAL

        fun fromId(id: String?): SandboxMirror = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
