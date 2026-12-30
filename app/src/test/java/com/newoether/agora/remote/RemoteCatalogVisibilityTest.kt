package com.newoether.agora.remote

import com.newoether.agora.ui.remote.conversationAgents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCatalogVisibilityTest {
    private val named = RemoteSession("first", "Fix New Chat visibility", "/workspace", 1)
    private val blank = RemoteSession("blank", "", "/workspace", 4)
    private val child = RemoteSession("child", "", "", 3, parentId = named.id, agentName = "Worker")
    private val rows = listOf(
        blank, named, child, blank.copy(id = "only-id", title = " only-id "),
        blank.copy(id = "fallback", title = "New Chat"),
        blank.copy(id = "active", title = " \tneW\u00a0 ChAt\n", status = "active"),
        blank.copy(id = "zero-width", title = "\u200b\ufeff "),
        blank.copy(id = "later", title = "New Chat checklist", listCursor = "next"),
    )

    @Test fun onlyVerifiedCliRostersAdmitUntitledRootsWhileRetainingAgentsAndRawRows() {
        val terminals = setOf("codex-cli", "claude-code", "opencode", "opencode-admin",
            "antigravity-cli", "deepseek-harness")
        val adapters = RemoteSource.entries.map {
            RemoteAdapter(it.id, it.family, it.origin, "connected", nativeScopeId = it.id,
                capabilities = RemoteCapabilities(history = true, liveTerminalCatalog = true))
        }
        val device = RemoteDevice("device", "Desktop", "http://localhost", multiAdapter = true, adapters = adapters)
        for (adapter in adapters + RemoteAdapter.legacy(RemoteDeviceStatus.CONNECTED)) {
            val state = RemoteState(
                deviceId = device.id, devices = listOf(device.copy(multiAdapter = !adapter.legacy)),
                adapterSelections = mapOf(device.id to adapter.id), sessions = rows, session = named,
            )
            val expected = if (adapter.id in terminals) rows.filterNot { it == child }.map { it.id }
                else listOf("first", "later")
            assertEquals(adapter.id, expected, state.catalogSessions().map { it.id })
            assertEquals(adapter.id, rows, state.sessions)
            assertEquals(adapter.id, child.id, state.conversationAgents().single().id)
        }
    }

    @Test fun eachOpenCodeRouteUsesItsOwnCatalogGrantAndPreservesTheOriginalRow() {
        val adapters = listOf("opencode", "opencode-admin").map {
            RemoteAdapter(it, "opencode", "cli", "connected", nativeScopeId = it,
                capabilities = RemoteCapabilities(history = true))
        }
        val device = RemoteDevice("pc", "Desktop", "http://localhost", multiAdapter = true, adapters = adapters)
        val admin = TerminalRoute(device.id, adapters.last().id, adapters.last().nativeScopeId)
        val state = RemoteState(
            deviceId = device.id, devices = listOf(device), sessions = listOf(blank.copy(title = "新对话")),
            otherTerminals = TerminalSection(admin, listOf(blank.copy(title = "New Chat"), named)),
        )
        val labels = setOf("新对话")
        val rows = state.catalogSessions(labels)
        assertEquals(listOf("New Chat", named.title), rows.map { it.title })
        assertTrue(rows.all { it.terminalRoute == admin && state.forCatalogRow(it)?.selectedAdapter == adapters.last() })
        val both = state.copy(devices = listOf(device.copy(adapters = adapters.map {
            it.copy(capabilities = it.capabilities.copy(liveTerminalCatalog = true))
        })))
        val sharedId = both.catalogSessions(labels).filter { it.id == blank.id }
        assertEquals(listOf("新对话", "New Chat"), sharedId.map { it.title })
        assertEquals(adapters.map { it.id }, sharedId.map { both.forCatalogRow(it)?.selectedAdapter?.id })
        assertTrue(sharedId.all { it.catalogDisplayTitle("Localized", labels) == "Localized" })
    }

    @Test fun cacheRefreshAndPageReplacementNeverShowFallbackTitles() {
        val adapter = RemoteAdapter.legacy(RemoteDeviceStatus.CONNECTED)
        val device = RemoteDevice("pc", "Desktop", "http://localhost")
        val cache = SessionCatalogCaches()
        cache.put(device.id, adapter, rows, "next")
        val cached = requireNotNull(cache.get(device.id, adapter, listOf(device)))
        assertEquals("next", cached.cursor)
        assertEquals(listOf("first", "later"), RemoteState(sessions = cached.sessions).catalogSessions().map { it.id })
        val firstPage = cached.sessions.replaceCatalogPage(null, RemoteSessionPage(listOf(blank), "next"))
        assertEquals(listOf("later"), RemoteState(sessions = firstPage).catalogSessions().map { it.id })
        val promoted = firstPage.replaceCatalogPage(null, RemoteSessionPage(listOf(blank.copy(title = "Has content")), "next"))
        assertEquals(listOf("blank", "later"), RemoteState(sessions = promoted).catalogSessions().map { it.id })
        assertTrue(RemoteState(sessions = listOf(blank, blank.copy(title = "New Chat"))).catalogSessions().isEmpty())
    }

    @Test fun codexDesktopLeadingEncodedSpaceIsShownAfterTheLineBreakEvenAcrossFragments() {
        val row = RemoteMessage("a", "turn", null, "user", "健康工程基线再停。\n&#x", 1, nativeId = "same", textContinues = true)
        val next = row.copy(id = "b", text = "20;告诉我目前的进展。", textContinues = false, textOffset = row.text.length)
        val shown = projectRemoteMessages(listOf(row, next), adapterId = "codex-desktop").single()
        assertEquals("健康工程基线再停。\n 告诉我目前的进展。", shown.text)
        assertEquals("健康工程基线再停。\n&#x", row.text)
    }

    @Test fun literalExamplesCodeOtherSourcesAndOutgoingTextRemainVerbatim() {
        val raw = "问：&#x20; 是空格吗？\n```html\n&#x20;example\n```\n`&#x20;`\n&#x20;\n&#x20\n&#x20; "
        val row = RemoteMessage("row", "turn", null, "user", raw, 1)
        assertEquals(raw, projectRemoteMessages(listOf(row), adapterId = "codex-desktop").single().text)
        val literal = "Heading\n&#x20;body"
        val other = row.copy(text = literal)
        for (source in RemoteSource.entries.filterNot { it == RemoteSource.CODEX_DESKTOP }) {
            assertEquals(source.id, literal, projectRemoteMessages(listOf(other), adapterId = source.id).single().text)
        }
        for (message in listOf(other.copy(role = "assistant"), other.copy(clientId = "sent"))) {
            assertEquals(literal, projectRemoteMessages(listOf(message), adapterId = "codex-desktop").single().text)
        }
    }

    @Test fun titlesMatchingRawOrFormattedIdsCannotBecomeFallbackRows() {
        val formatted = blank.copy(id = " \u200braw-id ", title = " \u200braw-id ")
        val state = RemoteState(sessions = listOf(
            formatted, blank.copy(id = " raw ", title = "raw"),
            blank.copy(id = "x", title = "Raw notes"),
        ))
        assertEquals(listOf("x"), state.catalogSessions().map { it.id })
        assertEquals(formatted, state.sessions.first())
        assertEquals("New Chat", formatted.displayTitle("New Chat"))
    }

    @Test fun codexOnlyFixesProseOutsideCompleteFencesAndNeverOutgoingFragments() {
        fun project(text: String) = projectRemoteMessages(
            listOf(RemoteMessage("part", "turn", null, "user", text, 1)),
            adapterId = "codex-desktop",
        ).single().text
        for (fence in listOf("```", "~~~~")) {
            val code = "${fence}html\n&#x20;body\n$fence"
            val raw = "Intro\n&#x20;one\n\n$code\n\nAfter\n&#x20;&#x20;two"
            assertEquals("Intro\n one\n\n$code\n\nAfter\n  two", project(raw))
            val unclosed = "Intro\n&#x20;one\n$fence\n&#x20;example"
            assertEquals(unclosed, project(unclosed))
        }
        val first = RemoteMessage("a", "turn", null, "user", "Intro\n", 1, nativeId = "n", textContinues = true)
        val last = first.copy(id = "b", clientId = "local", text = "&#x20;body", textContinues = false)
        assertEquals("Intro\n&#x20;body", projectRemoteMessages(listOf(first, last), adapterId = "codex-desktop").single().text)
    }
}
