package com.newoether.agora.sync

import com.newoether.agora.data.*
import java.io.File
import java.nio.file.Files


internal typealias NativeLibrary = Map<Int, ByteArray>
internal data class LibraryItem(val key: String, val stamp: String, val content: () -> NativeLibrary)
internal class LibraryNameCollision : Exception()
internal interface LibraryOwner {
    fun isolate(kind: Int, names: Set<String>) {}
    suspend fun items(kind: Int): List<LibraryItem>
    suspend fun publish(kind: Int, key: String, before: NativeLibrary?, after: NativeLibrary?)
}

internal fun NativeLibrary.same(other: NativeLibrary?) =
    keys == other?.keys && all { (k, v) -> v.contentEquals(other[k]) }

internal class LibraryNative(
    private val files: File, private val privateRoot: File,
    settings: SettingsManager, private val memory: MemoryManager, private val skills: SkillManager,
) : LibraryOwner {
    override fun isolate(kind: Int, names: Set<String>) {
        when (kind) {
            1 -> memory.blockedPrompts = names
            2 -> skills.blockedNames = names
            3 -> memory.blockedNames = names
            4 -> memory.activeBlocked = names.isNotEmpty()
        }
    }
    private val prompts = settings.systemPromptStore
    private fun link(kind: Int, name: String) = File(privateRoot, "handles/$kind/" + hash(name.toByteArray()).hex())
    private fun moved(kind: Int, name: String, target: String?) {
        val old = link(kind, name)
        if (!old.exists()) return
        if (target != null) libSave(link(kind, target), old.readBytes())
        check(old.delete())
    }
    init {
        skills.libraryMoved = { a, b -> moved(2, a, b) }
        memory.libraryMoved = { a, b -> moved(3, a, b) }
    }
    private fun handle(kind: Int, name: String): String {
        if (kind == 4) return "active"
        val file = link(kind, name)
        if (!file.exists()) libSave(file, nonce())
        return bytes(file.readBytes()).hex()
    }
    private fun prompt(entry: SystemPromptEntry): NativeLibrary {
        val roles = listOf(entry.resolvedSystemItems, entry.resolvedUserItems, entry.resolvedAssistantItems)
        return mapOf(1 to entry.title.toByteArray(), 2 to pack(roles.map { items ->
            items.map { listOf(if (it.type == PromptItemType.CUSTOM) 0 else 1, it.value) }
        }, true, LIB_LIMIT))
    }
    private fun promptItems(all: List<SystemPromptEntry>): List<LibraryItem> {
        val stock = prompt(DefaultSystemPrompt.create())
        // Template items are immutable. A stamp only suppresses work until the next full audit.
        val stockId = all.firstOrNull { prompt(it).same(stock) }?.id
        return all.filterNot { it.id == stockId }.map { LibraryItem(it.id, it.hashCode().toString()) { prompt(it) } }
    }
    private fun directory(kind: Int) = when (kind) {
        2 -> File(files, "skill_db")
        3 -> File(files, "memory_db")
        else -> files
    }
    private fun monitor(kind: Int): Any = if (kind == 2) skills else memory
    private fun names(kind: Int): List<Pair<String, String>> = when (kind) {
        2 -> skills.listFiles().map { it.name to it.description }
        3 -> memory.listFiles().map { it.name to it.description }
        else -> if (File(files, "active_memory.md").exists()) listOf("active_memory.md" to "") else emptyList()
    }
    private fun documents(kind: Int): List<LibraryItem> {
        val root = directory(kind)
        require(!Files.isSymbolicLink(root.toPath()))
        return names(kind).map { (name, description) ->
            val file = File(root, name)
            val revision = when (kind) {
                2 -> skills.catalogRevision.value
                3 -> memory.catalogRevision.value
                else -> memory.activeMemoryRevision.value
            }
            val stamp = hash(pack(listOf(name, hash(description.toByteArray()), file.lastModified(), file.length(), revision))).hex()
            LibraryItem(handle(kind, name), stamp) {
                synchronized(monitor(kind)) {
                    require(!Files.isSymbolicLink(file.toPath()) && file.length() <= LIB_LIMIT)
                    val data = file.readBytes()
                    if (kind == 4) mapOf(5 to data)
                    else mapOf(3 to libraryName(name).toByteArray(), 4 to description.toByteArray(), 5 to data)
                }
            }
        }
    }
    override suspend fun items(kind: Int) = if (kind == 1) promptItems(prompts.snapshot())
        else synchronized(monitor(kind)) { documents(kind) }

    override suspend fun publish(kind: Int, key: String, before: NativeLibrary?, after: NativeLibrary?) {
        fun checkBase(current: NativeLibrary?) = check(if (current == null) before == null else current.same(before))
        if (kind == 1) {
            prompts.publish { list ->
                val old = list.singleOrNull { it.id == key }
                checkBase(old?.let(::prompt))
                if (after == null) list.filterNot { it.id == key }
                else {
                    val roles = libTemplate(after.getValue(2)).map { role -> role.map { (t, v) ->
                        PromptTemplateItem(type = PromptItemType.entries[t], value = v)
                    } }
                    val entry = SystemPromptEntry(key, after.getValue(1).decodeToString(), systemItems = roles[0],
                        userItems = roles[1], assistantItems = roles[2],
                        builtInMigrationVersion = DefaultSystemPrompt.BUILT_IN_MIGRATION_VERSION)
                    if (old == null) list + entry else list.map { if (it.id == key) entry else it }
                }
            }
            return
        }
        synchronized(monitor(kind)) {
            checkBase(documents(kind).singleOrNull { it.key == key }?.content?.invoke())
            if (kind == 4) {
                memory.updateActiveMemory(checkNotNull(after).getValue(5).decodeToString(), "replace")
                return
            }
            val old = before?.getValue(3)?.decodeToString()
            if (after == null) {
                if (old != null) {
                    if (kind == 2) skills.deleteFile(old) else memory.deleteFile(old)
                }
                return
            }
            val name = libraryName(after.getValue(3).decodeToString())
            val description = after.getValue(4).decodeToString()
            val body = after.getValue(5).decodeToString()
            fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC).uppercase(java.util.Locale.ROOT)
            if (names(kind).any { it.first != old && fold(it.first) == fold(name) }) throw LibraryNameCollision()
            require(!Files.isSymbolicLink(File(directory(kind), name).toPath()))
            if (old == null) {
                libSave(link(kind, name), key.binary())
                if (kind == 2) skills.createFile(name, body, description) else memory.createFile(name, body, description)
            } else {
                val newName = name.takeUnless { it == old }
                if (kind == 2) skills.editFile(old, body, newName, description)
                else memory.editFile(old, body, newName, description)
            }
        }
    }
}
