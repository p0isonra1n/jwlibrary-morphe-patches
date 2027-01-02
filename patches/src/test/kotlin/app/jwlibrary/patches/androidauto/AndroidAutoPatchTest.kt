package app.jwlibrary.patches.androidauto

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.apk.ApkUtils.applyTo
import app.morphe.patcher.patch.loadPatchesFromJar
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidAutoPatchTest {

    @Test
    fun `patch bundle loads with expected metadata and options`() {
        val bundlePath = System.getProperty("patchesBundlePath")
            ?: error("patchesBundlePath system property was not set")
        val bundleFile = File(bundlePath)
        assertTrue(bundleFile.isFile, "Expected built patch bundle at $bundleFile")

        val patches = loadPatchesFromJar(setOf(bundleFile))
        val autoPatch = patches.firstOrNull { it.name == "Android Auto support" }
        assertNotNull(autoPatch, "Expected 'Android Auto support' patch in bundle")

        val compat = autoPatch.compatibility?.firstOrNull()
        assertNotNull(compat, "Expected JW Library compatibility entry")
        assertEquals("org.jw.jwlibrary.mobile", compat.packageName)
        assertTrue("includeVideoAudioInPlaylists" in autoPatch.options)
        assertTrue("keepPlayingWhenSwiped" in autoPatch.options)

        val meetingPatch = patches.firstOrNull { it.name == "Meeting part start times" }
        assertNotNull(meetingPatch, "Expected 'Meeting part start times' patch in bundle")
        assertEquals("org.jw.jwlibrary.mobile", meetingPatch.compatibility?.firstOrNull()?.packageName)

        val brandingPatch = patches.firstOrNull { it.name == "Custom branding" }
        assertNotNull(brandingPatch, "Expected 'Custom branding' patch in bundle")
        assertEquals("org.jw.jwlibrary.mobile", brandingPatch.compatibility?.firstOrNull()?.packageName)
        assertTrue("appName" in brandingPatch.options)
        assertTrue("changeIcon" in brandingPatch.options)

        val highlightsPatch = patches.firstOrNull { it.name == "Extra highlight colors" }
        assertNotNull(highlightsPatch, "Expected 'Extra highlight colors' patch in bundle")
        assertEquals("org.jw.jwlibrary.mobile", highlightsPatch.compatibility?.firstOrNull()?.packageName)

        val cloudSyncPatch = patches.firstOrNull { it.name == "Cloud sync (Google Drive)" }
        assertNotNull(cloudSyncPatch, "Expected 'Cloud sync (Google Drive)' patch in bundle")
        assertEquals("org.jw.jwlibrary.mobile", cloudSyncPatch.compatibility?.firstOrNull()?.packageName)

        for (expectedName in listOf(
            "Reading & display customization",
            "Bible reading tracker",
            "Export notes (Markdown / PDF)",
            "Background audio for videos",
        )) {
            val p = patches.firstOrNull { it.name == expectedName }
            assertNotNull(p, "Expected '$expectedName' patch in bundle")
            assertEquals("org.jw.jwlibrary.mobile", p.compatibility?.firstOrNull()?.packageName)
        }
    }

    @Test
    fun `patch applies cleanly to JW Library APK when provided`() {
        val apkPath = System.getProperty("jwLibraryApk") ?: return
        val apkFile = File(apkPath)
        assertTrue(apkFile.isFile, "Provided jwLibraryApk does not exist: $apkFile")

        val bundlePath = System.getProperty("patchesBundlePath")
            ?: error("patchesBundlePath system property was not set")
        val patches = loadPatchesFromJar(setOf(File(bundlePath)))

        val tempDir = Files.createTempDirectory("jwlibrary-patch-test").toFile()
        try {
            val patcherResult = Patcher(
                PatcherConfig(
                    apkFile = apkFile,
                    temporaryFilesPath = tempDir,
                    validate = true,
                ),
            ).use { patcher ->
                patcher += patches
                runBlocking {
                    patcher().collect { result ->
                        assertNull(
                            result.exception,
                            "Patch '${result.patch.name}' failed: ${result.exception?.stackTraceToString()}",
                        )
                    }
                }
                patcher.get()
            }

            val outputApk = System.getProperty("patchedApkOut")?.let(::File)
                ?: File(tempDir, "jwlibrary-patched.apk")
            outputApk.parentFile?.mkdirs()
            apkFile.copyTo(outputApk, overwrite = true)
            patcherResult.applyTo(outputApk)

            assertTrue(outputApk.isFile && outputApk.length() > 0L, "Expected non-empty patched APK")
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
