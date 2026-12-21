package dev.roketnas

import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * Walks the UI as a user would, without changing anything (no switch, no tier, no START): every
 * page of Pengaturan opens and goes back, every sheet opens and closes (✕ and Back). Then:
 * - the activity is collected once closed ([ActivityLeakRule]; else a heap dump in files/ui-checks);
 * - no Closeable, registration or activity leaked (StrictMode VM policy, [Checks]);
 * - main-thread disk and network use go to files/ui-checks/strictmode.txt, which
 *   tools/uitest.py compares with tools/strictmode-baseline.txt.
 * Reads the phone's real settings: run on a test phone, or accept what it shows.
 */
@RunWith(AndroidJUnit4::class)
class UiFlowTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    private val leak = ActivityLeakRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(leak).around(compose)

    companion object {
        /** Settings rows and the title of the page each opens (null: the page shows none). */
        private val PAGES = listOf(
            "Profil" to "Profil",
            "Prioritas aplikasi" to "Prioritas aplikasi",
            "Notifikasi" to "Notifikasi",
            "Panduan aktif" to "Tetap menyala",
            "Catatan" to "Catatan",
            "Rincian jaringan" to "Rincian jaringan",
            "Bantuan dan batasan" to "Bantuan",
            "Tentang Roketnas" to null,
        )

        /** Settings groups with an (i). */
        private val INFOS = listOf("Prioritas Komunikasi", "Aplikasi", "Hemat data", "Tetap menyala")
    }

    @Before
    fun fresh() {
        Checks.clear()
        leak.watch(compose.activity)
    }

    @After
    fun checks() {
        val found = Checks.found
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        File(ctx.filesDir, "ui-checks").apply { mkdirs() }.resolve("strictmode.txt")
            .appendText(found.filter { it.kind == "thread" }.joinToString("") { it.signature + "\n" })
        val leaks = found.filter { it.kind == "vm" }
        assertTrue("StrictMode VM (leaked Closeable, registration, activity):\n" + leaks.joinToString("\n") { it.signature }, leaks.isEmpty())
    }

    @Test
    fun everySettingsPageOpensAndGoesBack() {
        toSettings()
        for ((row, title) in PAGES) {
            scrollTo(row)
            compose.onAllNodesWithText(row).onFirst().performClick()
            compose.waitForIdle()
            if (title != null) compose.onAllNodesWithText(title).onFirst().assertExistsOrFail("page $title after $row")
            Espresso.pressBack()
            compose.waitForIdle()
            scrollTo(row) // back on Pengaturan
        }
        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Pengaturan").assertExistsOrFail("home after Pengaturan")
    }

    @Test
    fun everySheetCloses() {
        // Home: the priority box's (i), closed by ✕ then by Back. The box shows once the VPN
        // runs (tools/uitest.py wants it on; the watchdog starts it with the app).
        compose.waitUntil(15_000) { compose.count("Penjelasan kotak ini") > 0 }
        for (byBack in listOf(false, true)) {
            compose.onNodeWithContentDescription("Penjelasan kotak ini").performClick()
            closeSheet(byBack)
        }
        toSettings()
        for (group in INFOS) for (byBack in listOf(false, true)) {
            scrollTo(group)
            compose.onNodeWithContentDescription("Penjelasan $group").performClick()
            closeSheet(byBack)
        }
    }

    private fun toSettings() {
        compose.onNodeWithContentDescription("Pengaturan").performClick()
        compose.waitForIdle()
    }

    private fun scrollTo(text: String) {
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
    }

    private fun closeSheet(byBack: Boolean) {
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("Tutup").onFirst().assertExistsOrFail("an open sheet")
        if (byBack) Espresso.pressBack() else compose.onAllNodesWithContentDescription("Tutup").onFirst().performClick()
        compose.waitForIdle()
        assertTrue("the sheet closed (${if (byBack) "Back" else "✕"})", compose.count("Tutup") == 0)
    }

    private fun SemanticsNodeInteractionsProvider.count(desc: String) =
        onAllNodesWithContentDescription(desc).fetchSemanticsNodes().size

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsOrFail(what: String) {
        runCatching { assertExists() }.onFailure { throw AssertionError("expected $what", it) }
    }
}
