package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The release body is Markdown plus material the workflow adds, and the update card shows it
 * as plain text. These are the pieces that would otherwise read as raw markup or noise.
 */
class ReleaseNotesTest {

    @Test
    fun `folded chores and the virus report are left out`() {
        val body = """
            ### Fixes

            - **start:** stop the retry loop

            <details>
            <summary>chores (1 change)</summary>

            ### Chores

            - **i18n:** new translations
            </details>

            **Full Changelog**: https://github.com/example/compare/a...b

            ### VirusTotal

            [Scan report](https://www.virustotal.com/example)

            0 malicious, 0 suspicious, 61 undetected
        """.trimIndent()

        assertEquals("## Fixes\n\n• Start: stop the retry loop", releaseNotesText(body))
    }

    @Test
    fun `markdown markers become plain text`() {
        assertEquals("## New Features\n\n• Firewall: add Hybrid policies", releaseNotesText("### New Features\r\n\r\n- **firewall:** add Hybrid policies"))
    }

    @Test
    fun `downloads table hashes and compare link never reach the dialog`() {
        // The exact shape that shipped in v14.0.47-next-shizaki.5 and rendered
        // as raw markdown in the update dialog.
        val body = """
            ## What's changed

            Changes since v14.0.46-next-shizaki.4:

            - fix: bump base version so .3 updater triggers (2acf948e)

            **Full changelog**: https://github.com/XbibzOfficial777/Shizaki/compare/v14.0.46-next-shizaki.4...v14.0.47-next-shizaki.5

            ## Downloads

            Pick the build for your device — not sure? Take **universal**.

            | Variant | Size | SHA-256 |
            |---|---|---|
            | shizaki-universal.apk | 8158889 bytes | `2a6ae191369d71a37db7022cb8b8758255ab76e2a0a17e87a49848a3842e0f33` |
            | shizaki-arm64-v8a.apk | 7692220 bytes | `25c7922918297a8386a06a5cb8c27bdd2c9fc6c582e1669c590a401edfd49e35` |

            arm64-v8a: most modern phones. universal: everything in one file.
        """.trimIndent()

        assertEquals(
            "## What's changed\n\n• Bump base version so .3 updater triggers",
            releaseNotesText(body)
        )
    }

    @Test
    fun `downloads marker cuts everything after it`() {
        val body = "## What's new\n\n- feat(updater): clean changelog dialog\n\n" +
            "<!-- shizaki:downloads -->\n\n## Downloads\n\n| Variant | Size |\n|---|---|"
        assertEquals(
            "## What's new\n\n• Updater: clean changelog dialog",
            releaseNotesText(body)
        )
    }

    @Test
    fun `empty notes stay empty`() {
        assertEquals("", releaseNotesText(""))
        assertEquals("", releaseNotesText("\n\n"))
    }
}
