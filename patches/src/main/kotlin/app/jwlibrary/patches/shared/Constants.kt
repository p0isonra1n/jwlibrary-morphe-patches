package app.jwlibrary.patches.shared

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object Constants {
    val COMPATIBILITY_JW_LIBRARY = Compatibility(
        name = "JW Library",
        packageName = "org.jw.jwlibrary.mobile",
        apkFileType = ApkFileType.APK,
        appIconColor = 0x5B3C88,
        targets = listOf(
            AppTarget(
                version = "26.12.1",
            ),
            AppTarget(
                version = "15.10",
            ),
            AppTarget(
                version = null,
                isExperimental = true,
            ),
        ),
    )
}
