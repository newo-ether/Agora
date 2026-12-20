package com.newoether.agora.auth

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpenCodeCredentialFileTest {
    @Test fun keystoreFallbackCannotPersistOrLoadPlaintextCredentials() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val storage = OAuthCredentialFile(context, "test-go", requireEncryption = true)
        val target = File(context.noBackupFilesDir, "oauth/test-go.json")
        target.parentFile!!.mkdirs()
        target.writeText("plaintext")
        assertNull(storage.read())
        target.writeText("enc:v1:prior")
        mockkObject(SecretCrypto)
        try {
            every { SecretCrypto.encrypt("sample") } returns "sample"
            assertTrue(runCatching { storage.write("sample") }.exceptionOrNull() is IOException)
            assertEquals("enc:v1:prior", target.readText())
            assertFalse(File(target.parentFile, "test-go.json.tmp").exists())
        } finally {
            unmockkObject(SecretCrypto)
            storage.delete()
        }
    }
}
