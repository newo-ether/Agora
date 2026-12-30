package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.ModelDownloadSource
import com.newoether.agora.data.recommendedGgufs
import com.newoether.agora.speech.LocalSpeechModelStore
import com.newoether.agora.speech.LocalSpeechModels
import com.newoether.agora.speech.LocalTtsModelStore
import com.newoether.agora.speech.LocalTtsModels
import com.newoether.agora.speech.formatSize
import com.newoether.agora.ui.onboarding.ApiKeyPage
import com.newoether.agora.ui.onboarding.WelcomeRecommendations
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.ChatViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
class RecommendedModelsTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun switchDownloadSource() {
        compose.onNodeWithText("Hugging Face").assertIsDisplayed()
        compose.onNodeWithText("Download Source").performClick()
        compose.onAllNodesWithText("Hugging Face").assertCountEquals(2)
        for (source in ModelDownloadSource.entries.drop(1)) {
            compose.onNodeWithText(source.label).assertExists()
        }
        compose.onNodeWithText("hf-mirror.net").performClick()
        compose.onNodeWithText("hf-mirror.net").assertIsDisplayed()
        compose.onNodeWithText("Hugging Face").assertDoesNotExist()
    }

    @Test fun speechRecognitionUsesTheSameSources() {
        val store = mockk<LocalSpeechModelStore>()
        every { store.status } returns MutableStateFlow(emptyMap())
        compose.setContent {
            var source by remember { mutableStateOf(ModelDownloadSource.DEFAULT) }
            MaterialTheme {
                LocalSpeechModelGroup(store, LocalSpeechModels.all.first(), source, {}) { source = it }
            }
        }
        switchDownloadSource()
    }

    @Test fun textToSpeechUsesTheSameSources() {
        val store = mockk<LocalTtsModelStore>()
        every { store.status } returns MutableStateFlow(emptyMap())
        compose.setContent {
            var source by remember { mutableStateOf(ModelDownloadSource.DEFAULT) }
            MaterialTheme {
                LocalTtsModelGroup(store, LocalTtsModels.all.first(), source, {}) { source = it }
            }
        }
        switchDownloadSource()
    }

    @Test fun returningFromEmbeddingCatalogPreservesDraft() {
        val ragManager = mockk<com.newoether.agora.viewmodel.RagManager>(relaxed = true)
        val initial = EmbeddingModelConfig(name = "", type = EmbeddingModelType.LOCAL)
        compose.setContent {
            MaterialTheme {
                EmbeddingModelEditor(
                    initial, true, ragManager, { _, _, _ -> error("Unexpected connection test") },
                    null, {}, {}, {}, { fail("Exited editor") }, false,
                )
            }
        }
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Draft")
        compose.onNodeWithText("Recommended Models").performClick()
        switchDownloadSource()
        compose.onNodeWithText("EmbeddingGemma 2").assertIsDisplayed()
        compose.onNodeWithText("mmproj", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Apache-2.0", substring = true).assertDoesNotExist()
        compose.onNodeWithText("ggml-org/", substring = true).assertDoesNotExist()
        compose.onNodeWithText("start indexing separately", substring = true).assertDoesNotExist()
        compose.onNodeWithText("SHA-256", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Qwen3.5 4B").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Draft").assertExists()
    }

    @Test fun welcomeButtonsHaveIdenticalHorizontalBounds() {
        val vm = mockk<ChatViewModel>(relaxed = true)
        compose.setContent {
            MaterialTheme {
                ApiKeyPage(
                    Constants.PROVIDER_LOCAL, false, "", {}, "", {}, CustomEndpointProtocol.OPENAI,
                    {}, false, {}, false, {}, Modifier,
                    recommended = { WelcomeRecommendations(vm, false, it) },
                )
            }
        }
        val recommended = compose.onNodeWithText("Recommended Models").fetchSemanticsNode().boundsInRoot
        val picker = compose.onNodeWithText("Import GGUF Model").fetchSemanticsNode().boundsInRoot
        assertEquals(picker.left, recommended.left)
        assertEquals(picker.right, recommended.right)
        assertTrue(picker.width > 0f)
        compose.onNodeWithText("Recommended Models").performClick()
        compose.onNodeWithText("Qwen3.5 0.8B").assertIsDisplayed()
        val model = recommendedGgufs.first()
        val extra = requireNotNull(model.projector).size
        val option = compose.onNodeWithText("Vision +${formatSize(extra)}")
        compose.onNodeWithText("mmproj", substring = true).assertDoesNotExist()
        option.assertIsDisplayed().assertIsNotSelected().performClick().assertIsSelected()
        switchDownloadSource()
        option.assertIsSelected()
        compose.onNodeWithText(formatSize(model.size + extra), substring = true).assertExists()
        option.performClick().assertIsNotSelected()
        compose.onNodeWithText(formatSize(model.size), substring = true).assertExists()
        compose.onNodeWithText("unsloth/", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Text model only", substring = true).assertDoesNotExist()
        for (label in listOf("Qwen3.5 4B", "Gemma 4 E2B IT", "MiniCPM5 2B")) {
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("EmbeddingGemma 2").assertDoesNotExist()
    }

    @Test fun inlineDownloadBecomesRingAndPausesWithoutDiscardingPartialBytes() {
        val dir = temp.newFolder()
        val model = recommendedGgufs.first()
        val part = File(dir, model.sha256 + ".part").apply { writeText("GGUF") }
        val gate = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor {
            gate.await(15, TimeUnit.SECONDS)
            throw IOException("stopped")
        }.build()
        val download = GgufDownload(dir, model, client)
        val imports = LocalChatModelImports()
        compose.setContent {
            var running by remember { mutableStateOf(false) }
            MaterialTheme {
                RecommendedDownloadRow(download, imports, running, !running,
                    onStart = { running = true }, onStop = { running = false }, onReady = { fail() })
            }
        }
        try {
            compose.waitUntil(5000) {
                compose.onAllNodesWithContentDescription("Resume").fetchSemanticsNodes().isNotEmpty()
            }
            val card = compose.onNode(hasText(model.title) and hasClickAction())
            val vision = compose.onNodeWithText("Vision +${formatSize(requireNotNull(model.projector).size)}")
            val bounds = card.fetchSemanticsNode().boundsInRoot
            val chip = vision.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.bottom > chip.bottom)
            vision.performTouchInput { click() }.assertIsSelected()
            compose.onNodeWithContentDescription("Resume").assertIsDisplayed()
            card.performTouchInput { click(Offset((chip.left - bounds.left) / 2, chip.center.y - bounds.top)) }
            val ring = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            compose.onNode(ring, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Pause").performClick()
            compose.onNode(ring, useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("Resume").assertIsDisplayed()
            assertEquals(4L, part.length())
            gate.countDown()
            compose.onNodeWithContentDescription("Cancel").performClick()
            compose.waitUntil(5000) { !part.exists() }
        } finally {
            gate.countDown()
            imports.close()
        }
    }
}
