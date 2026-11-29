package com.foxhole.guard.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

internal class WidgetUiContractTest {
    @Test
    fun `status widget preserves its wide simple status while web apps can shrink to two columns`() {
        val status = source("main/res/xml/widget_status_info.xml")
        val webApps = source("main/res/xml/widget_webapps_info.xml")

        assertTrue(status.contains("android:minWidth=\"240dp\""))
        assertTrue(status.contains("android:minResizeWidth=\"240dp\""))
        assertTrue(webApps.contains("android:minWidth=\"110dp\""))
        assertTrue(webApps.contains("android:minResizeWidth=\"110dp\""))
        assertTrue(status.contains("android:targetCellWidth=\"4\""))
        assertTrue(status.contains("android:maxResizeWidth=\"400dp\""))
        assertTrue(status.contains("android:minHeight=\"110dp\""))
        assertTrue(status.contains("android:minResizeHeight=\"110dp\""))
        assertTrue(status.contains("android:targetCellHeight=\"1\""))
        assertTrue(status.contains("android:maxResizeHeight=\"240dp\""))
        assertTrue(status.contains("android:resizeMode=\"horizontal|vertical\""))
        assertTrue(webApps.contains("android:maxResizeWidth=\"400dp\""))
        assertTrue(webApps.contains("android:resizeMode=\"horizontal|vertical\""))
    }

    @Test
    fun `connection widget adapts compact and table layouts without a redundant header label`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        val typography = source("main/kotlin/com/foxhole/guard/widget/WidgetTypography.kt")
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        val metadata = source("main/res/xml/widget_status_info.xml")

        assertTrue(status.contains("SizeMode.Exact"))
        assertTrue(status.contains("LocalSize.current.height >= STATUS_WIDGET_EXPANDED_HEIGHT"))
        assertTrue(status.contains("StatusWidgetSummary("))
        assertTrue(status.contains("StatusWidgetFacts("))
        assertTrue(status.contains("Column(modifier = GlanceModifier.fillMaxWidth())"))
        assertTrue(status.contains("STATUS_WIDGET_EXPANDED_HEIGHT = 162.dp"))
        assertTrue(status.contains("STATUS_WIDGET_CONTROL_HEIGHT = 32.dp"))
        assertTrue(status.contains(".padding(horizontal = 12.dp, vertical = 8.dp)"))
        assertTrue(status.contains("STATUS_WIDGET_SIMPLE_TOUCH_SIZE = 48.dp"))
        val simple = status.substringAfter("private fun StatusWidgetSimpleContent(")
            .substringBefore("private fun StatusWidgetSimpleLogo(")
        assertFalse(simple.contains(".fillMaxSize()"))
        assertTrue(simple.contains("GlanceModifier.fillMaxWidth(),"))
        assertTrue(simple.indexOf("StatusWidgetSimpleStatusBlock(") < simple.indexOf("StatusWidgetPowerButton("))
        assertFalse(simple.contains("GlanceModifier.fillMaxWidth().defaultWeight()"))
        assertTrue(simple.contains(".cornerRadius(WIDGET_SURFACE_CORNER_RADIUS)"))
        assertFalse(simple.contains("actionStartActivity<CliMainActivity>()"))
        assertTrue(typography.contains("max(pixelPaint.measureText(fittedText), monoPaint.measureText(fittedText))"))
        assertTrue(status.contains("countryName?.trim()?.takeIf(String::isNotBlank)"))
        assertFalse(status.contains("sectionLabel = context.getString(R.string.widget_status_section)"))
        assertTrue(config.contains("WidgetPreviewKind.STATUS -> WidgetStatusConfigPreview"))
        val slider = source("main/kotlin/com/foxhole/guard/widget/WidgetBackgroundSlider.kt")
        assertTrue(config.contains("WidgetBackgroundSlider(alphaPercent"))
        assertTrue(slider.contains("Slider("))
        assertTrue(slider.contains("onValueChangeFinished"))
        assertTrue(slider.contains("contentDescription = label"))
        assertTrue(slider.contains("stateDescription ="))
        assertTrue(metadata.contains("android:previewLayout=\"@layout/widget_status_preview\""))
        assertFalse(metadata.contains("android:previewImage=\"@drawable/fox_hero_1\""))
    }

    @Test
    fun `connection widget keeps expanded implementation but exposes only simplified layout`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        assertTrue(
            source(
                "main/kotlin/com/foxhole/guard/widget/StatusWidgetCommands.kt"
            ).contains("class StatusWidgetCommandReceiver")
        )
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        val settings = source("main/kotlin/com/foxhole/guard/ui/cli/settings/CliWidgetsSubScreen.kt")
        val connectButton = source("main/res/drawable/widget_simple_action_connect.xml")
        val stopButton = source("main/res/drawable/widget_simple_action_stop.xml")
        val splitDevice = source("main/res/drawable/widget_simple_device_vpn_tor.xml")
        val launcherPreview = source("main/res/layout/widget_status_preview.xml")
        val english = source("main/res/values/strings.xml")
        val russian = source("main/res/values-ru/strings.xml")
        val typography = source("main/kotlin/com/foxhole/guard/widget/WidgetTypography.kt")
        val simpleContent =
            slice(
                status,
                "private fun StatusWidgetSimpleContent(",
                "private fun StatusWidgetSimpleLogo(",
            )
        val simpleLogo =
            slice(
                status,
                "private fun StatusWidgetSimpleLogo(",
                "private fun StatusWidgetSimpleStatusBlock(",
            )
        val simpleStatusBlock =
            slice(
                status,
                "private fun StatusWidgetSimpleStatusBlock(",
                "private fun StatusWidgetSimpleStatusText(",
            )
        val simpleLocation =
            slice(
                status,
                "private fun StatusWidgetSimpleLocation(",
                "private fun StatusWidgetPowerButton(",
            )
        val configSimplePreview =
            slice(
                config,
                "private fun WidgetSimpleStatusConfigPreview(",
                "private fun WidgetConfigPreviewHeader(",
            )
        val settingsSimplePreview =
            slice(
                settings,
                "private fun CliSimpleStatusWidgetPreview(",
                "private fun CliWebAppsWidgetPreview(",
            )
        val simplePowerButton =
            slice(
                status,
                "private fun StatusWidgetPowerButton(",
                "internal fun statusWidgetSimpleMetrics(",
            )
        val configLayoutSelector =
            slice(
                config,
                "private fun WidgetStatusLayoutModeRow(",
                "private fun WidgetBackgroundRow(",
            )
        val settingsLayoutSelector =
            slice(
                settings,
                "private fun CliStatusWidgetLayoutRow(",
                "private fun CliFoxWidgetPanel(",
            )

        assertTrue(status.contains("initialStatusWidgetLayoutMode("))
        assertTrue(status.contains("durableDefault = settings.widgets.statusLayoutMode"))
        assertTrue(status.contains("StatusWidgetSimpleContent("))
        assertTrue(status.contains("StatusWidgetExpandedContent("))
        assertTrue(status.contains("R.string.widget_status_connect_action"))
        assertTrue(status.contains("R.string.widget_status_disconnect_action"))
        assertTrue(status.contains("statusWidgetCountryFlagCode(identity?.countryCode)"))
        assertFalse(status.contains("R.string.widget_status_updating_status"))
        assertFalse(status.contains("simpleRouteTokens()"))
        assertFalse(status.contains("StatusWidgetSimpleRouteToken"))
        assertTrue(status.contains("simpleIdentityTokens()"))
        assertFalse(status.contains("simpleDeviceTone()"))
        assertTrue(status.contains("simplePowerAction()"))
        assertTrue(simpleContent.contains("val status = presentation.simpleStatus()"))
        assertTrue(simpleContent.contains("presentation.widgetConnectionLabel(context)"))
        assertTrue(simpleContent.contains("color = status.color"))
        assertTrue(simpleContent.contains("identities = identities"))
        assertFalse(simpleContent.contains("copy(identity = null)"))
        assertFalse(status.contains("statusWidgetSimpleIdentityStatusRes("))
        assertFalse(simpleStatusBlock.contains("StatusWidgetSimpleScenarioRow("))
        assertTrue(simpleContent.contains("StatusWidgetSimpleStatusBlock("))
        assertTrue(simpleStatusBlock.contains("horizontalAlignment = Alignment.Start"))
        assertTrue(simpleStatusBlock.contains("StatusWidgetSimpleStatusText("))
        assertFalse(simpleStatusBlock.contains("Image("))
        assertTrue(simpleLocation.contains("ImageProvider(countryFlag.bitmap)"))
        assertTrue(
            simpleLocation.indexOf("ImageProvider(countryFlag.bitmap)") <
                simpleLocation.indexOf("text = identity?.city?.trim()"),
        )
        assertTrue(status.contains("R.drawable.lin_globe"))
        assertTrue(status.contains("statusFontSize = 11"))
        assertTrue(status.contains("statusFontSize = 14"))
        assertTrue(status.contains("STATUS_WIDGET_SIMPLE_WIDE_WIDTH = 240.dp"))
        assertTrue(simpleLogo.contains("R.drawable.fox_brand"))
        assertFalse(simpleLogo.contains("R.drawable.widget_simple_logo_circle"))
        assertTrue(status.contains("val logoSize = 38.dp"))
        assertTrue(status.contains("val logoTouchSize = STATUS_WIDGET_SIMPLE_TOUCH_SIZE"))
        assertEquals(1, Regex("\\.size\\(logoSize\\)").findAll(status).count())
        assertFalse(simpleLogo.contains("ColorFilter"))
        assertFalse(simpleLogo.contains("StatusWidgetCommandReceiver.ACTION_REFRESH"))
        assertFalse(simpleLogo.contains("StatusWidgetCommandReceiver.ACTION_TOGGLE"))
        assertTrue(simpleLogo.contains("actionStartActivity<CliMainActivity>()"))
        assertFalse(simpleContent.contains("actionStartActivity<CliMainActivity>()"))
        assertFalse(simpleContent.contains("StatusWidgetCommandReceiver.ACTION_TOGGLE"))
        assertTrue(simplePowerButton.contains("StatusWidgetCommandReceiver.ACTION_START"))
        assertTrue(simplePowerButton.contains("StatusWidgetCommandReceiver.ACTION_STOP"))
        assertFalse(simplePowerButton.contains("StatusWidgetCommandReceiver.ACTION_REFRESH"))
        assertFalse(simplePowerButton.contains("actionStartActivity<CliMainActivity>()"))
        assertTrue(simplePowerButton.contains("statusWidgetSimpleActionEnabled(presentation.connection)"))
        assertTrue(simplePowerButton.contains("widget_power_outline"))
        assertTrue(simplePowerButton.contains("GlanceModifier.size(38.dp)"))
        assertTrue(simpleLocation.contains("ImageProvider(countryFlag.bitmap)"))
        assertTrue(
            simpleContent.indexOf("StatusWidgetSimpleLogo(") < simpleContent.indexOf("StatusWidgetSimpleStatusBlock(")
        )
        assertTrue(
            simpleContent.indexOf("StatusWidgetSimpleStatusBlock(") < simpleContent.indexOf("StatusWidgetPowerButton(")
        )
        assertTrue(config.contains("WidgetSimpleStatusConfigPreview("))
        assertTrue(config.contains("mutableStateOf(StatusWidgetLayoutMode.SIMPLE)"))
        assertTrue(config.contains("activeStatusWidgetLayoutMode(layoutMode).persistedValue"))
        assertTrue(configLayoutSelector.contains("SELECTABLE_STATUS_WIDGET_LAYOUT_MODES"))
        assertFalse(configLayoutSelector.contains("StatusWidgetLayoutMode.EXPANDED"))
        assertTrue(settingsLayoutSelector.contains("SELECTABLE_STATUS_WIDGET_LAYOUT_MODES"))
        assertFalse(settingsLayoutSelector.contains("StatusWidgetLayoutMode.EXPANDED"))
        assertTrue(connectButton.contains("android:shape=\"rectangle\""))
        assertTrue(connectButton.contains("@color/cli_ok"))
        assertTrue(stopButton.contains("@color/cli_err"))
        assertTrue(splitDevice.contains("#FF7FB34A"))
        assertTrue(splitDevice.contains("#FFFF7A1A"))
        assertEquals(2, Regex("<clip-path").findAll(splitDevice).count())
        assertFalse(launcherPreview.contains("@drawable/widget_simple_logo_circle"))
        assertTrue(launcherPreview.contains("@drawable/fox_brand"))
        assertTrue(launcherPreview.contains("@drawable/widget_power_outline"))
        assertTrue(launcherPreview.contains("@drawable/lin_globe"))
        assertFalse(launcherPreview.contains("@string/widget_status_vpn_profile"))
        assertTrue(config.contains("pixelType.copy(fontSize = 14.sp, lineHeight = 15.sp)"))
        assertTrue(config.contains("smallType.copy(fontSize = 13.sp, lineHeight = 15.sp)"))
        assertTrue(typography.contains("renderStyledWidgetText("))
        assertTrue(typography.contains("R.font.tiny5_regular"))
        assertTrue(typography.contains("R.font.jetbrains_mono_bold"))
        assertTrue(status.contains("LocalWidgetPixelArtEnabled provides settings.ui.pixelArtEnabled"))
        assertTrue(configSimplePreview.contains("R.string.widget_status_vpn_connected"))
        assertFalse(configSimplePreview.contains("R.drawable.lin_shield"))
        assertTrue(
            configSimplePreview.indexOf("countryCode = WIDGET_PREVIEW_COUNTRY_CODE") <
                configSimplePreview.indexOf("text = WIDGET_PREVIEW_COUNTRY_CODE"),
        )
        assertTrue(configSimplePreview.contains("CliFlagIcon("))
        assertTrue(settingsSimplePreview.contains("CliFlagIcon("))
        assertTrue(settingsSimplePreview.contains("R.string.widget_status_vpn_connected"))
        assertFalse(settingsSimplePreview.contains("R.drawable.lin_shield"))
        assertTrue(
            settingsSimplePreview.indexOf("countryCode = SIMPLE_PREVIEW_COUNTRY_CODE") <
                settingsSimplePreview.indexOf("text = SIMPLE_PREVIEW_COUNTRY_CODE"),
        )
        assertTrue(config.contains("CliType.small"))
        assertTrue(config.contains("R.drawable.lin_power"))
        assertTrue(configSimplePreview.contains("WidgetRoundPowerPreview("))
        assertTrue(settingsSimplePreview.contains("WidgetRoundPowerPreview("))
        assertTrue(config.contains("androidx.compose.foundation.shape.CircleShape"))
        assertTrue(configSimplePreview.contains("R.drawable.fox_brand"))
        assertFalse(configSimplePreview.contains("CircleShape"))
        assertTrue(english.contains(">Simplified</string>"))
        assertTrue(english.contains(">Expanded</string>"))
        assertTrue(english.contains(">updating status</string>"))
        assertTrue(english.contains("name=\"widget_status_unprotected\">Traffic is unprotected</string>"))
        assertTrue(russian.contains(">Упрощённый</string>"))
        assertTrue(russian.contains(">Расширенный</string>"))
        assertTrue(russian.contains(">обновление статуса</string>"))
        assertTrue(russian.contains("name=\"widget_status_unprotected\">Трафик не защищён</string>"))
    }

    @Test
    fun `both widgets share the inset dashed pixel frame and quick settings header`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        val webApps = source("main/kotlin/com/foxhole/guard/widget/WebAppsWidget.kt")
        val chrome = source("main/kotlin/com/foxhole/guard/widget/WidgetChrome.kt")
        val frame = source("main/res/drawable/widget_frame.xml")

        assertTrue(status.contains("WidgetFrame(background = background, outlined = outlined)"))
        assertTrue(webApps.contains("WidgetFrame(background = background, outlined = outlined)"))
        assertTrue(status.contains("WidgetBrandHeader("))
        assertTrue(webApps.contains("WidgetBrandHeader("))
        assertTrue(chrome.contains("R.drawable.ic_qs_tile"))
        assertTrue(chrome.contains("WIDGET_FRAME_INSET = 4.dp"))
        assertTrue(chrome.contains("WIDGET_SURFACE_CORNER_RADIUS = 8.dp"))
        assertTrue(chrome.contains(".cornerRadius(WIDGET_SURFACE_CORNER_RADIUS)"))
        assertTrue(status.contains(".cornerRadius(WIDGET_SURFACE_CORNER_RADIUS)"))
        assertTrue(webApps.contains(".cornerRadius(WIDGET_SURFACE_CORNER_RADIUS)"))
        assertTrue(frame.contains("android:dashWidth=\"7dp\""))
        assertTrue(frame.contains("android:dashGap=\"4dp\""))
        assertTrue(frame.contains("android:radius=\"8dp\""))
        assertFalse(status.contains("R.drawable.ic_launcher_foreground"))
        assertFalse(webApps.contains("R.drawable.ic_launcher_foreground"))
    }

    @Test
    fun `modal keeps its dashed frame while default widget previews omit the outline`() {
        val modalFrame = source("main/kotlin/com/foxhole/guard/ui/cli/components/CliModalFrame.kt")
        val previewFrame = source("main/res/drawable/widget_preview_bg.xml")

        assertEquals(2, Regex("drawRoundRect\\(").findAll(modalFrame).count())
        assertTrue(modalFrame.contains("CLI_DASHED_FRAME_RADIUS = CliRadius.panel"))
        assertTrue(modalFrame.contains("val inset = cell / 2f"))
        assertTrue(previewFrame.contains("android:radius=\"8dp\""))
        assertFalse(previewFrame.contains("<stroke"))
        assertFalse(previewFrame.contains("android:dashWidth"))
    }

    @Test
    fun `widget drawable colors mirror the semantic fixed palette`() {
        val colors = source("main/res/values/colors.xml")
        val webApps = source("main/kotlin/com/foxhole/guard/widget/WebAppsWidget.kt")

        assertTrue(colors.contains("<color name=\"cli_accent\">#7FB34A</color>"))
        assertTrue(colors.contains("<color name=\"cli_ok\">#7FB34A</color>"))
        assertTrue(colors.contains("<color name=\"cli_info\">#2FD9F2</color>"))
        assertTrue(colors.contains("<color name=\"cli_err\">#E0562A</color>"))
        assertTrue(webApps.contains("internal val WIDGET_ACCENT = CliColors().accent"))
        assertTrue(webApps.contains("internal val WIDGET_OK = CliColors().ok"))
        assertTrue(webApps.contains("CliLightColors.faint"))
    }

    @Test
    fun `connection widget exposes outlined start stop restart and refresh controls`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        val receiver = source("main/kotlin/com/foxhole/guard/widget/StatusWidgetCommands.kt")
        val chrome = source("main/kotlin/com/foxhole/guard/widget/WidgetChrome.kt")
        val preview = source("main/res/layout/widget_status_preview.xml")

        assertTrue(status.contains("R.drawable.widget_start_button"))
        assertTrue(status.contains("R.drawable.widget_stop_button"))
        assertTrue(status.contains("R.drawable.widget_restart_button"))
        assertTrue(status.contains("presentation.primaryActive"))
        assertTrue(status.contains("StatusWidgetCommandReceiver.ACTION_REFRESH"))
        assertTrue(status.contains("statusWidgetRefreshSpinnerFrame(refreshFrame)"))
        assertTrue(status.contains("R.drawable.lin_update"))
        assertTrue(status.contains("StatusWidgetPowerButton(context, presentation, background)"))
        assertFalse(status.contains("WIDGET_REFRESH_SPINNER"))
        assertFalse(status.contains("widget_refresh_button"))
        assertTrue(status.contains("ColorProvider(background.icon)"))
        listOf("start", "stop", "restart", "refreshing").forEach { action ->
            assertTrue(
                source("main/res/drawable/widget_${action}_button.xml")
                    .contains("android:radius=\"6dp\""),
            )
        }
        assertTrue(chrome.contains("modifier = GlanceModifier.fillMaxWidth()"))
        assertTrue(preview.contains("@drawable/widget_power_outline"))
        assertTrue(preview.contains("@string/widget_status_vpn_disconnected"))
        assertFalse(preview.contains("@drawable/widget_start_button"))
        assertFalse(preview.contains("@drawable/widget_stop_button"))
        assertFalse(preview.contains("@drawable/widget_restart_button"))
        assertFalse(preview.contains("<Space"))
        assertFalse(preview.contains("widget_refresh_button"))
        assertTrue(preview.contains("@drawable/fox_brand"))
        assertTrue(preview.contains("@string/widget_status_open_app"))
        assertTrue(receiver.contains("renderFrame = { StatusWidget().updateAll(application) }"))
        assertTrue(receiver.contains("FoxholeConnectionServiceContract.ACTION_DISCONNECT"))
        assertTrue(receiver.contains("suppressLocalGuard = false"))
        assertTrue(receiver.contains("FoxholeConnectionServiceContract.ACTION_RELOAD"))

        val english = source("main/res/values/strings.xml")
        val russian = source("main/res/values-ru/strings.xml")
        assertTrue(english.contains("name=\"widget_status_restart\">Restart</string>"))
        assertTrue(russian.contains("name=\"widget_status_restart\">Рестарт</string>"))
    }

    @Test
    fun `widget configuration succeeds only after a bound widget renders`() {
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        val provider = source("main/kotlin/com/foxhole/guard/widget/ConfigurableWidgetProvider.kt")

        assertTrue(config.contains("if (glanceId == null)"))
        assertTrue(config.contains("if (rendered.isFailure)"))
        assertTrue(config.indexOf("if (rendered.isFailure)") < config.indexOf("RESULT_OK"))
        assertTrue(config.contains("if (configuredProvider(appWidgetId) != provider)"))
        assertTrue(config.contains("val providerClass = runCatching"))
        assertFalse(config.contains("else {\n                        WebAppsWidget()"))
        assertTrue(provider.contains("else -> null"))
    }

    @Test
    fun `launcher widget config uses dropdowns for layout and theme while opacity stays exact`() {
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        val english = source("main/res/values/strings.xml")
        val russian = source("main/res/values-ru/strings.xml")

        assertEquals(2, Regex("CliDropdownRow\\(").findAll(config).count())
        assertFalse(config.contains("CliChip("))
        assertTrue(config.contains("selectedId = layoutMode.persistedValue"))
        assertTrue(config.contains("selectedId = isBlack.toString()"))
        assertTrue(config.contains("Slider("))
        assertTrue(config.contains("WidgetBackgroundSlider(alphaPercent, onOpacityChange = onAlphaChange)"))
        assertTrue(config.contains("mutableIntStateOf(WIDGET_DEFAULT_OPACITY_PERCENT)"))
        assertTrue(config.contains("var outlined by rememberSaveable { mutableStateOf(false) }"))
        assertTrue(english.contains("name=\"cli_widget_config_bg_dark\">Dark</string>"))
        assertTrue(english.contains("name=\"cli_widget_config_bg_light\">Light</string>"))
        assertTrue(russian.contains("name=\"cli_widget_config_bg_dark\">Тёмный</string>"))
        assertTrue(russian.contains("name=\"cli_widget_config_bg_light\">Светлый</string>"))
    }

    @Test
    fun `ordinary widgets keep per-instance opacity and outline state`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        val webApps = source("main/kotlin/com/foxhole/guard/widget/WebAppsWidget.kt")
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        val chrome = source("main/kotlin/com/foxhole/guard/widget/WidgetChrome.kt")
        val defaults = source("main/kotlin/com/foxhole/guard/widget/WidgetAppearanceDefaults.kt")
        val pickerPreview = source("main/res/drawable/widget_preview_bg.xml")

        assertTrue(config.contains("getAppWidgetState(this, PreferencesGlanceStateDefinition, glanceId)"))
        assertTrue(config.contains("updateAppWidgetState(this@WidgetConfigActivity, glanceId)"))
        assertTrue(config.contains("prefs[WIDGET_ALPHA_KEY]"))
        assertTrue(config.contains("prefs[WIDGET_OUTLINE_KEY]"))
        assertTrue(config.contains("CliToggleRow("))
        assertTrue(config.contains("if (outlined) base.cliDashedBorder(colors.accent) else base"))
        assertTrue(status.contains("widgetOutlineEnabled(prefs, defaults)"))
        assertTrue(webApps.contains("widgetOutlineEnabled(prefs, defaults)"))
        assertTrue(chrome.contains("if (outlined)"))
        assertTrue(defaults.contains("outline = false"))
        assertFalse(pickerPreview.contains("<stroke"))
    }

    @Test
    fun `both Guard configuration surfaces share the saved background slider`() {
        val settings = source("main/kotlin/com/foxhole/guard/ui/cli/settings/CliWidgetsSubScreen.kt")
        val config = source("main/kotlin/com/foxhole/guard/widget/WidgetConfigActivity.kt")
        assertTrue(settings.contains("WidgetBackgroundSlider(alphaPercent"))
        assertTrue(config.contains("WidgetBackgroundSlider(alphaPercent"))
        assertFalse(settings.contains("widgetOpacityDraft("))
    }

    @Test
    fun `settings exposes the launcher configure flow for every widget provider`() {
        val settings = source("main/kotlin/com/foxhole/guard/ui/HomeViewModelWidgetsSupport.kt")
        val screen = source("main/kotlin/com/foxhole/guard/ui/cli/settings/CliWidgetsSubScreen.kt")
        val connection = source("main/res/xml/widget_status_info.xml")
        val webApps = source("main/res/xml/widget_webapps_info.xml")
        val status = source("main/res/xml/widget_fox_status_info.xml")

        assertTrue(settings.contains("HomeWidgetKind.CONNECTION -> StatusWidgetReceiver::class.java"))
        assertTrue(settings.contains("HomeWidgetKind.WEB_APPS -> WebAppsWidgetReceiver::class.java"))
        assertTrue(settings.contains("HomeWidgetKind.STATUS -> FoxStatusWidgetReceiver::class.java"))
        assertTrue(settings.contains("requestPinAppWidget(component, extras, null)"))
        assertTrue(settings.contains("AppWidgetManager.EXTRA_APPWIDGET_PREVIEW"))
        assertTrue(settings.contains("runCatching"))
        assertTrue(settings.contains("return\n        }"))
        assertTrue(settings.contains("launcher widget request failed"))
        assertTrue(screen.contains("kind = HomeWidgetKind.CONNECTION,"))
        assertTrue(screen.contains("kind = HomeWidgetKind.WEB_APPS,"))
        assertEquals(1, Regex("onAddHomeWidget\\(kind\\)").findAll(kindPanel(screen)).count())
        assertEquals(1, Regex("onAddHomeWidget\\(HomeWidgetKind\\.STATUS\\)").findAll(foxPanel(screen)).count())
        assertEquals(2, Regex("viewModel\\.onAddHomeWidget\\(").findAll(screen).count())
        assertTrue(connection.contains("android:configure=\"com.foxhole.guard.widget.WidgetConfigActivity\""))
        assertTrue(webApps.contains("android:configure=\"com.foxhole.guard.widget.WidgetConfigActivity\""))
        assertTrue(
            status.contains(
                "android:configure=\"com.foxhole.guard.widget.FoxStatusWidgetConfigActivity\"",
            ),
        )
    }

    @Test
    fun `dashed info notes own a small external vertical inset`() {
        val cliText = source("main/kotlin/com/foxhole/guard/ui/cli/components/CliText.kt")
        val noteStart = cliText.indexOf("internal fun CliDashedInfoNote(")
        val noteEnd = cliText.indexOf("private fun CliInfoLine(", startIndex = noteStart)
        val note = cliText.substring(noteStart, noteEnd)

        assertTrue(note.contains("outerVerticalPadding: Dp = CliSpacing.xs"))
        assertTrue(note.contains(".padding(vertical = outerVerticalPadding)"))
        assertTrue(
            note.indexOf(".padding(vertical = outerVerticalPadding)") <
                note.indexOf(".then(frame)"),
        )
        assertTrue(note.contains("Modifier.border(1.dp, noteColor.copy(alpha = 0.6f)"))
        assertFalse(note.contains("CliSpinner"))
        assertFalse(note.contains("Progress"))
    }

    @Test
    fun `widget picker previews and settings use the localized product copy`() {
        val english = source("main/res/values/strings.xml")
        val russian = source("main/res/values-ru/strings.xml")
        val manifest = source("main/AndroidManifest.xml")
        val settings = source("main/kotlin/com/foxhole/guard/ui/cli/settings/CliWidgetsSubScreen.kt")
        val statusMetadata = source("main/res/xml/widget_status_info.xml")
        val webAppsMetadata = source("main/res/xml/widget_webapps_info.xml")
        val foxMetadata = source("main/res/xml/widget_fox_status_info.xml")
        val statusPreview = source("main/res/layout/widget_status_preview.xml")
        val webAppsPreview = source("main/res/layout/widget_webapps_preview.xml")
        val foxPreview = source("main/res/layout/widget_fox_status_preview.xml")

        assertTrue(english.contains(">Quick access with info panel</string>"))
        assertTrue(english.contains(">Displays and controls the current connection state</string>"))
        assertTrue(english.contains(">Web apps</string>"))
        assertTrue(english.contains(">Quick access to Web apps without opening the main app</string>"))
        assertTrue(english.contains(">Quick access</string>"))
        assertTrue(english.contains(">Tap the fox to start or stop the last active connection</string>"))

        assertTrue(russian.contains(">Быстрый доступ с инфо-панелью</string>"))
        assertFalse(russian.contains(">Быстрый доступ c инфо-панелью</string>"))
        assertTrue(russian.contains(">Отображает текущее состояние подключения и управляет им</string>"))
        assertTrue(russian.contains(">Web-приложения</string>"))
        assertTrue(
            russian.contains(
                ">Быстрый доступ к Web-приложениям без перехода в основное приложение</string>",
            ),
        )
        assertTrue(russian.contains(">Быстрый доступ</string>"))
        assertTrue(
            russian.contains(
                ">Тап по лисе запускает и останавливает последнее активное подключение</string>",
            ),
        )

        assertTrue(manifest.contains("android:label=\"@string/cli_status_widget_label\""))
        assertTrue(manifest.contains("android:label=\"@string/cli_webapps_widget_label\""))
        assertTrue(manifest.contains("android:label=\"@string/fox_status_widget_label\""))
        assertTrue(statusMetadata.contains("android:description=\"@string/cli_status_widget_description\""))
        assertTrue(webAppsMetadata.contains("android:description=\"@string/cli_webapps_widget_description\""))
        assertTrue(foxMetadata.contains("android:description=\"@string/fox_status_widget_description\""))

        assertTrue(settings.contains("R.string.cli_status_widget_description"))
        assertTrue(settings.contains("R.string.cli_webapps_widget_description"))
        assertTrue(settings.contains("R.string.fox_status_widget_description"))
        assertTrue(kindPanel(settings).contains("infoText = description"))
        assertTrue(foxPanel(settings).contains("infoText = stringResource(R.string.fox_status_widget_description)"))
        assertEquals(0, Regex("CliElbowLine\\(").findAll(settings).count())
        assertTrue(statusPreview.contains("@string/cli_status_widget_label"))
        assertTrue(webAppsPreview.contains("@string/cli_webapps_widget_label"))
        assertTrue(foxPreview.contains("@string/fox_status_widget_label"))
    }

    @Test
    fun `image status widget has fixed height horizontal resize and no decorative frame`() {
        val widget = source("main/kotlin/com/foxhole/guard/widget/FoxStatusWidget.kt")
        val metadata = source("main/res/xml/widget_fox_status_info.xml")
        val manifest = source("main/AndroidManifest.xml")

        assertTrue(metadata.contains("android:minResizeHeight=\"110dp\""))
        assertTrue(metadata.contains("android:maxResizeHeight=\"110dp\""))
        assertTrue(metadata.contains("android:resizeMode=\"horizontal\""))
        assertTrue(metadata.contains("android:minResizeWidth=\"110dp\""))
        assertTrue(metadata.contains("android:maxResizeWidth=\"400dp\""))
        assertFalse(widget.contains("WidgetFrame("))
        assertTrue(widget.contains("StatusWidgetCommandReceiver.ACTION_TOGGLE"))
        assertTrue(widget.contains("booleanPreferencesKey(\"fox_status_animation\")"))
        assertFalse(widget.contains("settings.widgets.foxAnimationEnabled"))
        assertFalse(
            source(
                "main/kotlin/com/foxhole/guard/widget/FoxStatusWidgetConfigActivity.kt",
            ).contains("fox_status_widget_animate"),
        )
        assertFalse(
            source(
                "main/kotlin/com/foxhole/guard/ui/cli/settings/CliWidgetsSubScreen.kt",
            ).contains("fox_status_widget_animate"),
        )
        assertTrue(widget.contains("R.drawable.fox_brand"))
        assertTrue(widget.contains("FoxStatusWidget().updateAll(context)"))
        assertFalse(widget.contains("while ("))
        assertFalse(widget.contains("delay("))
        assertFalse(widget.contains("animatedWidgetIds(context)"))
        assertTrue(widget.contains("FOX_STATUS_FRAME_DURATION_MS = 320L"))
        assertTrue(manifest.contains(".widget.FoxStatusWidgetReceiver"))
        assertTrue(manifest.contains("@xml/widget_fox_status_info"))
        assertFalse(widget.contains("StyledWidgetText("))
        assertFalse(widget.contains("LocalWidgetPixelArtEnabled"))
    }

    @Test
    fun `text widgets follow the shared app pixel art setting without changing their surfaces`() {
        val status = source("main/kotlin/com/foxhole/guard/widget/StatusWidget.kt")
        val webApps = source("main/kotlin/com/foxhole/guard/widget/WebAppsWidget.kt")
        val chrome = source("main/kotlin/com/foxhole/guard/widget/WidgetChrome.kt")
        val typography = source("main/kotlin/com/foxhole/guard/widget/WidgetTypography.kt")

        assertTrue(status.contains("LocalWidgetPixelArtEnabled provides settings.ui.pixelArtEnabled"))
        assertTrue(webApps.contains("LocalWidgetPixelArtEnabled provides settings.ui.pixelArtEnabled"))
        assertTrue(status.contains("StyledWidgetText("))
        assertTrue(webApps.contains("StyledWidgetText("))
        assertTrue(chrome.contains("StyledWidgetText("))
        assertTrue(typography.contains("staticCompositionLocalOf { true }"))
        assertTrue(typography.contains("if (pixelArtEnabled) pixelPaint else monoPaint"))
        assertTrue(typography.contains("val measuredWidth = max(pixelPaint.measureText(fittedText)"))
        assertTrue(chrome.contains("modifier: GlanceModifier = GlanceModifier.fillMaxSize()"))
        assertTrue(webApps.contains("WidgetFrame(background = background, outlined = outlined)"))
    }

    @Test
    fun `image status widget ships six bounded png frames and no gif`() {
        (1..6).forEach { frame ->
            val image = ImageIO.read(file("main/res/drawable-nodpi/fhg_status_frame_$frame.png"))
            assertEquals(627, image.width)
            assertEquals(627, image.height)
        }
        val drawableDirectory = file("main/res/drawable-nodpi")
        assertFalse(drawableDirectory.listFiles().orEmpty().any { it.extension.equals("gif", ignoreCase = true) })
    }

    @Test
    fun `quick settings silhouette fills canonical optical bounds without clipping`() {
        val image = ImageIO.read(file("main/res/drawable-nodpi/ic_qs_tile.png"))
        assertEquals(120, image.width)
        assertEquals(120, image.height)

        var minX = image.width
        var minY = image.height
        var maxX = -1
        var maxY = -1
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if ((image.getRGB(x, y) ushr 24) != 0) {
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                }
            }
        }
        val fillWidth = (maxX - minX + 1).toFloat() / image.width
        val fillHeight = (maxY - minY + 1).toFloat() / image.height
        assertTrue(fillWidth in 0.72f..0.90f)
        assertTrue(fillHeight in 0.72f..0.90f)
        assertTrue(minX >= 8 && minY >= 8)
        assertTrue(maxX <= image.width - 9 && maxY <= image.height - 9)
    }

    private fun kindPanel(screen: String): String =
        slice(screen, "private fun CliWidgetKindPanel(", "private fun CliFoxWidgetPanel(")

    private fun foxPanel(screen: String): String =
        slice(screen, "private fun CliFoxWidgetPanel(", "private fun CliStatusWidgetPreview(")

    private fun slice(source: String, from: String, until: String): String {
        val start = source.indexOf(from)
        assertTrue(start >= 0)
        val end = source.indexOf(until, startIndex = start)
        assertTrue(end > start)
        return source.substring(start, end)
    }

    private fun source(relative: String): String = file(relative).readText()

    private fun file(relative: String): File =
        sequenceOf(
            File("src/$relative"),
            File("app/src/$relative"),
            File("../app/src/$relative"),
        ).first(File::exists)
}
