package com.newoether.agora

import android.app.Application
import com.newoether.agora.auth.accountError
import com.newoether.agora.auth.signInPage
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.accountLabel
import com.newoether.agora.data.modelDisplayName
import com.newoether.agora.util.Constants
import com.newoether.agora.util.appLanguageResources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ProviderLocalizationTest {
    @Test
    fun displayLanguageChangesForSavedModelsWithoutRewritingTheirKeysOrAliases() {
        val provider = Constants.PROVIDER_CHATGPT
        assertEquals("ChatGPT Account", provider)
        val id = "$provider:gpt-test"
        val aliases = mapOf(id to "ChatGPT Account")
        for (code in listOf("en", "zh", "zh-Hant", "es", "fr", "de", "ru", "pt-BR", "ja", "ko", "ar", "vi", "pl", "en")) {
            val res = RuntimeEnvironment.getApplication().appLanguageResources(code)
            val template = res.getString(R.string.provider_account_name)
            val account = accountLabel(provider, template)
            val toggle = res.getString(R.string.models_show_provider_name)
            if (code == "zh") {
                assertEquals("显示提供商名称", toggle)
                assertEquals("ChatGPT 账号", account)
                assertEquals("DeepSeek 账号", accountLabel(Constants.PROVIDER_DEEPSEEK_ACCOUNT, template))
                assertEquals("OpenCode 账号", accountLabel(Constants.PROVIDER_OPENCODE_ACCOUNT, template))
                assertEquals("DeepSeek · 登录失败 (HTTP 400)", res.accountError("DeepSeek sign-in failed (HTTP 400)"))
                assertEquals("登录失败", res.signInPage("Sign-in timed out").title)
                assertEquals("登录超时", res.signInPage("Sign-in timed out").message)
            }
            if (code == "en") assertEquals(provider, account)
            else {
                assertNotEquals(provider, account)
                assertNotEquals("Show Provider Name", toggle)
            }
            assertEquals("ChatGPT Account ($account)", modelDisplayName(id, aliases, emptyList(), true, template))
            assertEquals(provider, modelDisplayName(id, aliases, emptyList(), false, template))
            assertEquals("Settings", res.accountError("Settings"))
        }
        val customId = "custom-provider-23c4f231-5ea4-47c7-b09d-621c2a3c6420"
        val custom = CustomProviderConfig(name = provider, id = customId)
        val key = "$customId:gpt-test"
        val template = RuntimeEnvironment.getApplication().appLanguageResources("zh").getString(R.string.provider_account_name)
        assertEquals("Alias (ChatGPT Account)", modelDisplayName(key, mapOf(key to "Alias"), listOf(custom), true, template))
    }
}
