package com.newoether.agora.sync

internal data class LibraryReview(
    val row: LibraryRow,
    val index: Int,
    val count: Int,
    val options: List<LibraryOption>,
    val epoch: String = "",
)

internal enum class LibrarySource { LOCAL, PEER, BOTH, COPY }
internal enum class LibraryField { NAME, DESCRIPTION, CONTENT, SYSTEM, USER, ASSISTANT }

internal data class LibraryOption(
    val ref: String,
    val source: LibrarySource,
    val fields: Map<LibraryField, String>,
) {
    val deleted get() = fields.isEmpty()
    val clear get() = fields.size == 1 && fields[LibraryField.CONTENT] == ""
    val destructive get() = deleted || clear
    val name get() = fields[LibraryField.NAME]
}

internal fun LibraryJournal.describe(row: LibraryRow, index: Int, count: Int): LibraryReview {
    val options = choices(row).map { ref ->
        val authors = row.state.fields.getValue(0).filter { it.ref == ref }
        val source = when {
            authors.size > 1 -> LibrarySource.BOTH
            authors.isEmpty() -> LibrarySource.COPY
            authors.single().actor == actor -> LibrarySource.LOCAL
            else -> LibrarySource.PEER
        }
        val fields = buildMap {
            val data = value(ref) ?: return@buildMap
            (data[1] ?: data[3])?.let { put(LibraryField.NAME, it.decodeToString()) }
            data[4]?.let { put(LibraryField.DESCRIPTION, it.decodeToString()) }
            data[5]?.let { put(LibraryField.CONTENT, it.decodeToString()) }
            val roles = listOf(LibraryField.SYSTEM, LibraryField.USER, LibraryField.ASSISTANT)
            data[2]?.let { template ->
                libTemplate(template).forEachIndexed { i, items ->
                    put(roles[i], items.joinToString("\n") { (type, text) ->
                        if (type == 0) text else "{{$text}}"
                    })
                }
            }
        }
        LibraryOption(ref, source, fields)
    }.sortedBy { if (it.destructive) 10 else it.source.ordinal }
    return LibraryReview(row, index, count, options, codec.folder.name)
}

internal fun validLibraryRename(kind: Int, name: String) = when {
    name.isEmpty() -> true
    kind == 1 -> name.isNotBlank() && name.encodeToByteArray().size <= 4096
    kind in 2..3 -> runCatching { libraryName(name) }.isSuccess
    else -> false
}
