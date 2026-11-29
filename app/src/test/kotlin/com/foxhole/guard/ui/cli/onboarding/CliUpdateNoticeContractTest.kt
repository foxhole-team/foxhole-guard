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
        val expected = listOf(
            R.string.cli_release_notes_performance_108,
            R.string.cli_release_notes_home_screen_108,
            R.string.cli_release_notes_night_widgets_108,
            R.string.cli_release_notes_hide_hints_108,
            R.string.cli_release_notes_router_management_108,
            R.string.cli_release_notes_router_wifi_management,
            R.string.cli_release_notes_interface_108,
            R.string.cli_release_notes_widget_design_108,
            R.string.cli_release_notes_compact_widget_108,
        )
        val names = listOf(
            "performance",
            "home_screen",
            "night_widgets",
            "hide_hints",
            "router_management",
            "interface",
            "widget_design",
            "compact_widget",
        )
        listOf(
            "values",
            "values-ru",
            "values-de",
            "values-fr",
            "values-es",
            "values-ja",
            "values-zh-rCN",
            "values-ar"
        ).forEach { qualifier ->
            val localized = releaseNoteCopy(qualifier)
            val lines = names.map { localized.getValue("cli_release_notes_${it}_108") }.toMutableList()
            lines.add(names.indexOf("interface"), localized.getValue("cli_release_notes_router_wifi_management"))
            assertTrue(lines.all { it.isNotBlank() })
            assertEquals(lines, updateNoticeItems(lines.joinToString("\n")).map { it.text })
        }
        listOf(24, 25, 26, 28, 29, 33).forEach { apiLevel ->
            assertEquals(expected, releaseNoteKeys(apiLevel, "fdroid"))
            assertEquals(expected, releaseNoteKeys(apiLevel, "github"))
            assertFalse(releaseNoteKeys(apiLevel, "fdroid").contains(R.string.app_update_available_release_note))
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
