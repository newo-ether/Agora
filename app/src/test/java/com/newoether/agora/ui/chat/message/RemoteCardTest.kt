package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.ToolExecutionStates
import com.newoether.agora.tool.ToolExecutionResult
import com.newoether.agora.util.appLanguageResources
import com.newoether.agora.viewmodel.finalToolState
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemoteCardTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun call(id: String, result: String? = null) = MessageSegment(
        type = "tool", toolName = "remote_call_tool", toolArgs = """{"name":"$id","arguments":{}}""",
        toolResult = result, toolState = if (result == null) ToolExecutionStates.CALLING else ToolExecutionStates.SUCCEEDED,
    )

    @Test fun allOperationsAndWireErrorsUseCurrentResources() {
        val operations = "list_devices list_harnesses list_conversations get_conversation read_messages send_message stop_turn get_operation".split(" ")
        val errors = "disabled invalid_context result_too_large not_authorized offline stale_target busy confirmation_denied confirmation_expired duplicate_pending invalid_arguments not_found operation_expired stale_cursor stale_turn temporarily_unavailable unsupported".split(" ")
        val en = app.appLanguageResources("en")
        for (lang in "en zh zh-Hant es fr de ru pt-BR ja ko ar vi pl".split(" ")) {
            val r = app.appLanguageResources(lang)
            for (name in operations) {
                val row = call(name)
                val title = r.toolDisplayName(row)
                assertNotEquals(r.getString(R.string.remote_tools_call), title)
                assertNotEquals(title, r.toolSummary(row))
                assertEquals(title, r.toolDisplayName(row.copy(toolDisplayName = name, toolArgs = null)))
                if (lang != "en") assertNotEquals(name, en.toolDisplayName(row), title)
            }
            for (code in errors) {
                val row = call("read_messages", """{"ok":false,"error":{"code":"$code","next":"none"}}""")
                val summary = r.toolSummary(row)
                val reason = r.getIdentifier("remote_card_error_$code", "string", app.packageName)
                assertTrue(code, reason != 0)
                assertEquals(code, r.getString(reason), summary)
                if (lang != "en") assertNotEquals(code, en.toolSummary(row), summary)
                val failed = r.toolDetailPresentation(row).body as ToolDetailBody.Failed
                assertEquals(code, summary, failed.text)
            }
        }
    }

    @Test fun remoteReadModesUseLocalizedStateWithoutLeakingText() {
        val r = app.appLanguageResources("zh")
        fun result(data: String, id: String = "read_messages") = r.toolSummary(call(id, """{"ok":true,"data":$data}"""))
        assertEquals("没有新消息", result("""{"items":[],"update_status":"no_update"}"""))
        assertEquals("已达扫描上限，可继续读取", result("""{"items":[],"scan_limited":true}"""))
        assertEquals("消息锚点已失效", result("""{"items":[],"update_status":"anchor_invalid"}"""))
        assertEquals("已检查会话状态", result("""{"items":[{}]}""", "get_conversation"))
        assertEquals("已找到匹配的消息", result("""{"items":[{"text":"secret"}],"search":true}"""))
    }

    @Test fun streamedSelectorAndSummariesNeverReadTheMessageBody() {
        val r = app.appLanguageResources("zh")
        val row = call("read_messages")
        fun title(args: String) = r.toolDisplayName(row.copy(toolArgs = args))
        assertEquals("使用远程工具", title("""{"arguments":{"name":"read_messages"},"name":"read_messages"""))
        assertEquals("读取远程消息", title("""{"name":"read\u005fmessages"""" ))
        assertEquals("正在读取远程消息…", r.toolSummary(row))
        assertEquals("查找远程工具", r.toolDisplayName(row.copy(toolName = "remote_search_tools")))
        fun result(data: String, id: String = "read_messages") = r.toolSummary(call(id, """{"ok":true,"data":$data}"""))
        assertEquals("已读取 2 条远程消息", result("""{"items":[{"error":{"message":"secret"}},{}]}"""))
        assertEquals("本页没有消息", result("""{"items":[],"next_cursor":"opaque"}"""))
        assertTrue(result("{}").contains("未知"))
        assertEquals("操作待处理", result("""{"status":"pending","action":"stop_turn"}""", "get_operation"))
        assertEquals("消息已提交", result("""{"status":"submitted"}""", "send_message"))
        assertEquals("消息已送达", result("""{"status":"delivered","action":"send_message"}""", "get_operation"))
        assertEquals("已请求停止", result("""{"status":"stop_requested"}""", "stop_turn"))
        assertEquals("已停止生成", result("""{"status":"stopped"}""", "stop_turn"))
        val stale = call("get_conversation", """{"ok":false,"error":{"code":"stale_target","next":"refresh"}}""")
        assertTrue(r.toolSummary(stale).contains("刷新"))
        val detail = (r.toolDetailPresentation(stale).body as ToolDetailBody.Failed).text
        assertTrue(detail.contains("刷新"))
        assertFalse(detail.contains("stale_target"))
        assertTrue(r.toolSummary(stale.copy(toolState = "stopped")).contains("取消"))
        val unknown = call("send_message", """{"ok":false,"error":{"code":"new_code","message":"access token: secret"}}""")
        assertEquals("New code", r.toolSummary(unknown))
        assertEquals("new_code", (r.toolDetailPresentation(unknown).body as ToolDetailBody.Failed).text)
        assertTrue(r.toolSummary(call("read_messages", "malformed")).contains("未知"))
    }
}
