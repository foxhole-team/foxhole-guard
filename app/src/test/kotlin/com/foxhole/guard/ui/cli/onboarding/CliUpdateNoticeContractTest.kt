package com.foxhole.guard.ui.cli.onboarding

import com.foxhole.core.model.UiSettings
import com.foxhole.guard.R
import com.foxhole.guard.core.settings.withUpdateNoticeChoices
import com.foxhole.guard.ui.CURRENT_UPDATE_NOTICE
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CliUpdateNoticeContractTest {
    @Test fun fiveSummaryLinesRetainTheFullOwnerApprovedRouterText() {
        listOf("values", "values-ru").forEach { qualifier ->
            val strings = releaseNoteCopy(qualifier)
            val texts = listOf(
                "router_setup",
                "app_updates",
                "notices",
                "help",
                "router_management",
                "pin6"
            ).map { topic ->
                strings.getValue("cli_release_notes_$topic")
            }
            val items = updateNoticeItems(texts.joinToString("\n"))
            assertEquals(texts, items.map { it.text })
        }
    }

    @Test fun currentReleaseShowsTheApprovedNotesInEveryLanguageAndChannel() {
        val notes = listOf(
            "release_110_palette" to R.string.release_110_palette,
            "release_110_nav" to R.string.release_110_nav,
            "release_110_tiles" to R.string.release_110_tiles,
            "release_110_appearance" to R.string.release_110_appearance,
            "release_110_home" to R.string.release_110_home,
            "release_110_router" to R.string.release_110_router,
        )
        val summaryIds = notes.map { it.second }
        listOf(24, 25, 26, 28, 29, 33).forEach { apiLevel ->
            listOf("fdroid", "github").forEach { channel ->
                assertEquals(summaryIds, releaseNoteKeys(apiLevel, channel))
            }
        }
        listOf("values", "values-ru", "values-de", "values-fr", "values-es", "values-ja", "values-zh-rCN", "values-ar")
            .forEach { qualifier ->
                val localized = releaseNoteCopy(qualifier)
                val lines = notes.map { (key, _) -> localized.getValue(key) }
                assertTrue(lines.all(String::isNotBlank))
                assertEquals(lines, updateNoticeItems(lines.joinToString("\n")).map { it.text })
            }
    }

    @Test fun routingAndNotificationSummariesUseTheApprovedRussianAndEnglishCopy() {
        val ru = releaseNoteCopy("values-ru")
        val en = releaseNoteCopy("values")
        assertEquals("Доработаны фильтры для маршрутизации web-адресов", ru.getValue("cli_release_notes_web_filters"))
        assertEquals("Доработан визуальный стиль уведомлений", ru.getValue("cli_release_notes_notice_style"))
        assertEquals("Обновлен интерфейс управления роутером", ru.getValue("cli_release_notes_router_interface_107"))
        assertEquals("Общие улучшения интерфейса", ru.getValue("cli_release_notes_general_interface_107"))
        assertEquals("Improved web-address routing filters", en.getValue("cli_release_notes_web_filters"))
        assertEquals("Improved the visual style of notifications", en.getValue("cli_release_notes_notice_style"))
    }

    @Test fun noticeOnlyChangesMonochromeAndAcknowledgement() {
        val original = UiSettings(pixelArtEnabled = false, showHomeAdditionalInfo = true)
        val changed = original.withUpdateNoticeChoices(
            true,
            CURRENT_UPDATE_NOTICE.contentId,
            CURRENT_UPDATE_NOTICE.revision
        )
        assertEquals(
            original.copy(
                monochromeEnabled = true,
                updateNoticeAcknowledgedContentId = CURRENT_UPDATE_NOTICE.contentId,
                updateNoticeAcknowledgedRevision = CURRENT_UPDATE_NOTICE.revision
            ),
            changed
        )
    }

    @Test fun legacySerializedSettingsKeepChoicesAndGetSafeOptionalMarkerDefaults() {
        val decoded = Json.decodeFromString(
            UiSettings.serializer(),
            """{"alphaNoticeShownVersionCode":42,"monochromeEnabled":true,"pixelArtEnabled":false}"""
        )
        assertEquals(42, decoded.alphaNoticeShownVersionCode)
        assertTrue(decoded.monochromeEnabled)
        assertFalse(decoded.pixelArtEnabled)
        assertEquals("", decoded.updateNoticeAcknowledgedContentId)
        assertEquals(0L, decoded.updateNoticeAcknowledgedRevision)
    }

    @Test fun newMarkerRoundTripsInSerializedUiWithoutTouchingPreferences() {
        val ui = UiSettings(monochromeEnabled = true).withUpdateNoticeChoices(
            true,
            CURRENT_UPDATE_NOTICE.contentId,
            CURRENT_UPDATE_NOTICE.revision
        )
        assertEquals(
            ui,
            Json.decodeFromString(UiSettings.serializer(), Json.encodeToString(UiSettings.serializer(), ui))
        )
    }
}
