package org.ungoogled.patches.colorosnotes

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * CN ColorOS Notes, kept apart from the upstream OnePlus Notes target in this same package
 * (ColorOsNotesConstants / COMPATIBILITY_COLOROS_NOTES = com.oneplus.note 16.6.14): the CN build is a
 * different package (com.coloros.note), a different feature set (HeyTap cloud/AI, both OplusTrack
 * generations) and a clone-beside-stock patch model, not an enable-on-non-ColorOS port. Hence the Cn
 * names and this separate file; nothing here may reuse the upstream object or val name.
 */
object ColorOsNotesCnConstants {
    /**
     * ColorOS Notes 17.1.0 [CN] (com.coloros.note, versionCode 170010000) is a single arm64 APK,
     * 174,452,165 bytes, minSdk 29, targetSdk 37, OPPO-signed (CN=AndroidTeam, O=OPPO),
     * sha256 54f6e8c275b9fe4984d4f2997d8f7fe2a0f0fc21de892dbe89b993a5c8756328.
     * Pinned to the audited build only: the manifest counts, component markers, tracker call-site
     * counts and string counts asserted by the patches in misc/ were measured against this exact APK
     * (audit/notes-audit.json). Any other version must be re-audited before this pin moves.
     */
    val COMPATIBILITY_COLOROS_NOTES_CN = Compatibility(
        name = "ColorOS Notes (CN)",
        packageName = "com.coloros.note",
        apkFileType = ApkFileType.APK,
        // Cosmetic only; not sampled from the stock launcher icon.
        appIconColor = 0xF2B705,
        targets = listOf(
            AppTarget(version = "17.1.0", minSdk = 29, description = "audited CN build 170010000"),
        ),
    )
}
