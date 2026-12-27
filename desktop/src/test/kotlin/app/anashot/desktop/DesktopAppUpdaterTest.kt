package app.anashot.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DesktopAppUpdaterTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun detectInstallDirFromJpackageProperty() {
        val installRoot = temp.newFolder("CustomAnaShot")
        val exe = File(installRoot, "AnaShot.exe").apply { writeText("") }

        val detected = DesktopAppUpdater.detectInstallDir(
            appPathProperty = "'${exe.absolutePath}'",
            codeSourceFile = null
        )
        assertEquals(installRoot, detected)
    }

    @Test
    fun detectInstallDirFromCodeSourceFallback() {
        val installRoot = temp.newFolder("DriveD_AnaShot")
        File(installRoot, "AnaShot.exe").writeText("")
        val appDir = File(installRoot, "app").apply { mkdirs() }
        val jar = File(appDir, "desktop-0.6.15.jar").apply { writeText("") }

        val detected = DesktopAppUpdater.detectInstallDir(
            appPathProperty = null,
            codeSourceFile = jar
        )
        assertEquals(installRoot, detected)
    }

    @Test
    fun detectInstallDirReturnsNullWhenRunningFromDevBuild() {
        val buildLibs = temp.newFolder("build", "libs")
        val jar = File(buildLibs, "desktop.jar").apply { writeText("") }

        assertNull(
            DesktopAppUpdater.detectInstallDir(
                appPathProperty = null,
                codeSourceFile = jar
            )
        )
    }

    @Test
    fun buildInstallerCommandPassesInstallDirWithoutTrailingSlash() {
        val installer = File(temp.root, "AnaShot-0.6.15.exe")
        val installDir = temp.newFolder("My Apps", "AnaShot")

        val cmd = DesktopAppUpdater.buildInstallerCommand(installer, installDir)
        assertEquals(
            listOf(installer.absolutePath, "INSTALLDIR=${installDir.absolutePath}"),
            cmd
        )
    }

    @Test
    fun buildInstallerCommandOmitsInstallDirWhenUnknown() {
        val installer = File(temp.root, "AnaShot-0.6.15.exe")
        assertEquals(
            listOf(installer.absolutePath),
            DesktopAppUpdater.buildInstallerCommand(installer, null)
        )
    }

    @Test
    fun patchArchiveInstallsAndResolvesValidPatchUrls() {
        val patchDir = temp.newFolder("app-patch")
        val zipFile = File(temp.root, "AnaShot-0.6.16-patch.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            listOf("desktop.jar", "core.jar", "provider-api.jar").forEach { name ->
                zos.putNextEntry(ZipEntry(name))
                zos.write("fake-$name-bytes".toByteArray())
                zos.closeEntry()
            }
        }
        val release = DesktopAppRelease(
            versionCode = 20,
            versionName = "0.6.16",
            runtimeVersion = 1,
            exeUrl = "https://github.com/Bmak7/AnaShot/releases/download/v0.6.16-desktop/AnaShot-0.6.16.exe",
            sha256 = "0".repeat(64),
            sizeBytes = 105_000_000L,
            patchUrl = "https://github.com/Bmak7/AnaShot/releases/download/v0.6.16-desktop/AnaShot-0.6.16-patch.zip",
            patchSha256 = "a".repeat(64),
            patchSizeBytes = zipFile.length(),
            notesEn = "Patch",
            notesAr = ""
        )
        assertTrue(release.canApplyPatch(currentRuntimeVersion = 1))
        assertFalse(release.canApplyPatch(currentRuntimeVersion = 2))
        assertEquals(zipFile.length(), release.effectiveDownloadBytes(currentRuntimeVersion = 1))
        assertEquals(105_000_000L, release.effectiveDownloadBytes(currentRuntimeVersion = 2))

        DesktopAppUpdater.installPatchArchive(zipFile, release, patchDir)

        // Newer patch with matching runtimeVersion is accepted
        val urls = PatchBootstrap.resolveValidPatchUrls(patchDir, bundledVersionCode = 19, bundledRuntimeVersion = 1)
        assertNotNull(urls)
        assertEquals(3, urls!!.size)

        // Mismatched runtimeVersion retires patch
        assertNull(PatchBootstrap.resolveValidPatchUrls(patchDir, bundledVersionCode = 19, bundledRuntimeVersion = 2))
        assertFalse(File(patchDir, "active.json").exists())

        // Re-install and tamper with desktop.jar -> rejected and retired
        DesktopAppUpdater.installPatchArchive(zipFile, release, patchDir)
        File(patchDir, "v20/desktop.jar").writeText("tampered")
        assertNull(PatchBootstrap.resolveValidPatchUrls(patchDir, bundledVersionCode = 19, bundledRuntimeVersion = 1))
        assertFalse(File(patchDir, "active.json").exists())
    }
}
