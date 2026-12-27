package app.anashot.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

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
        val jar = File(appDir, "desktop-0.6.14.jar").apply { writeText("") }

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
        val installer = File(temp.root, "AnaShot-0.6.14.exe")
        val installDir = temp.newFolder("My Apps", "AnaShot")

        val cmd = DesktopAppUpdater.buildInstallerCommand(installer, installDir)
        assertEquals(
            listOf(installer.absolutePath, "INSTALLDIR=${installDir.absolutePath}"),
            cmd
        )
    }

    @Test
    fun buildInstallerCommandOmitsInstallDirWhenUnknown() {
        val installer = File(temp.root, "AnaShot-0.6.14.exe")
        assertEquals(
            listOf(installer.absolutePath),
            DesktopAppUpdater.buildInstallerCommand(installer, null)
        )
    }
}
