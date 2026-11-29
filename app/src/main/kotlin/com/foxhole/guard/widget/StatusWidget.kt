package com.foxhole.guard.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.unit.ColorProvider
import com.foxhole.core.model.IpInfo
import com.foxhole.core.model.ThemeMode
import com.foxhole.core.model.networkUp
import com.foxhole.guard.FoxholeApplication
import com.foxhole.guard.R
import com.foxhole.guard.flags.countryFlagBitmap
import com.foxhole.guard.flags.countryFlagCode
import com.foxhole.guard.ui.cli.CliLightColors
import com.foxhole.guard.ui.cli.CliMainActivity
import java.util.Locale

class StatusWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = (context.applicationContext as FoxholeApplication).appGraph
        val connection = graph.connectionController
        provideContent {
            val prefs = currentState<Preferences>()
            val snapshot by connection.snapshot.collectAsState()
            val settings by graph.settingsRepository.settings.collectAsState()
            val defaults =
                settings.widgets.statusAppearanceForWidget(
                    context = context,
                    themeMode = settings.ui.themeMode,
                )
            val night = settings.ui.themeMode == ThemeMode.OLED
            val background = widgetBackground(prefs, defaults, night)
            val outlined = widgetOutlineEnabled(prefs, defaults)
            val layoutMode =
                initialStatusWidgetLayoutMode(
                    preferences = prefs,
                    durableDefault = settings.widgets.statusLayoutMode,
                )
            val vpnIpInfo by connection.ipInfo.collectAsState()
            val torIpInfo by connection.torRouteIpInfo.collectAsState()
            val deviceIpInfo by connection.deviceIpInfo.collectAsState()
            val i2pPhase by connection.i2pPhase.collectAsState()
            val refreshPhase by StatusWidgetRefreshState.phase.collectAsState()
            val refreshFrame by StatusWidgetRefreshState.frame.collectAsState()
            CompositionLocalProvider(
                LocalWidgetNight provides night,
                LocalWidgetPixelArtEnabled provides settings.ui.pixelArtEnabled
            ) {
                StatusWidgetContent(
                    context = context,
                    presentation =
                    statusWidgetPresentation(
                        snapshot = snapshot,
                        settings = settings,
                        vpnIpInfo = vpnIpInfo,
                        torIpInfo = torIpInfo,
                        i2pConnected = i2pPhase.phase.networkUp,
                        deviceIpInfo = deviceIpInfo,
                    ),
                    background = background,
                    outlined = outlined,
                    layoutMode = layoutMode,
                    expanded = LocalSize.current.height >= STATUS_WIDGET_EXPANDED_HEIGHT,
                    refreshPhase = refreshPhase,
                    refreshFrame = refreshFrame,
                )
            }
        }
    }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()
}

@Composable
internal fun StatusWidgetContent(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
    outlined: Boolean,
    layoutMode: StatusWidgetLayoutMode,
    expanded: Boolean,
    refreshPhase: StatusWidgetRefreshPhase,
    refreshFrame: Int,
) {
    if (layoutMode == StatusWidgetLayoutMode.SIMPLE) {
        StatusWidgetSimpleContent(
            context = context,
            presentation = presentation,
            background = background,
            outlined = outlined,
        )
    } else {
        StatusWidgetExpandedContent(
            context = context,
            presentation = presentation,
            background = background,
            outlined = outlined,
            expanded = expanded,
            refreshPhase = refreshPhase,
            refreshFrame = refreshFrame,
        )
    }
}

@Composable
private fun StatusWidgetExpandedContent(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
    outlined: Boolean,
    expanded: Boolean,
    refreshPhase: StatusWidgetRefreshPhase,
    refreshFrame: Int,
) {
    WidgetFrame(background = background, outlined = outlined) {
        Column(
            modifier =
            GlanceModifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .cornerRadius(WIDGET_SURFACE_CORNER_RADIUS),
        ) {
            StatusWidgetHeader(context, presentation, background, refreshPhase, refreshFrame)
            Spacer(modifier = GlanceModifier.height(2.dp))
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                contentAlignment = Alignment.TopStart,
            ) {
                if (expanded) {
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        StatusWidgetFacts(context, presentation, background)
                    }
                } else {
                    StatusWidgetSummary(context, presentation, background)
                }
            }
            StatusWidgetControls(context, presentation)
        }
    }
}

@Composable
private fun StatusWidgetSimpleContent(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
    outlined: Boolean,
) {
    val status = presentation.simpleStatus()
    val identities = if (presentation.connection in setOf(
            StatusWidgetConnection.CONNECTING,
            StatusWidgetConnection.RECONNECTING, StatusWidgetConnection.DISCONNECTING
        )
    ) {
        emptyList()
    } else {
        presentation.simpleIdentityTokens()
    }
    val size = LocalSize.current
    val metrics = statusWidgetSimpleMetrics(size.width, size.height)
    val contentWidth = statusWidgetSimpleContentWidth(size.width)
    val availableWidth = contentWidth - metrics.horizontalPadding * 2
    val logoSize = 38.dp
    val logoTouchSize = STATUS_WIDGET_SIMPLE_TOUCH_SIZE
    WidgetFrame(background = background, outlined = outlined) {
        Box(modifier = GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = GlanceModifier
                    .width(contentWidth)
                    .padding(horizontal = metrics.horizontalPadding, vertical = 4.dp)
                    .cornerRadius(WIDGET_SURFACE_CORNER_RADIUS),
                horizontalAlignment = Alignment.Start,
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusWidgetSimpleLogo(context = context, logoSize = logoSize, touchSize = logoTouchSize)
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    StatusWidgetSimpleStatusBlock(
                        context = context,
                        text = presentation.widgetConnectionLabel(context),
                        color = status.color,
                        identities = identities,
                        background = background,
                        metrics = metrics,
                        availableWidth = (availableWidth - logoTouchSize - STATUS_WIDGET_SIMPLE_TOUCH_SIZE - 16.dp).coerceAtLeast(
                            0.dp
                        ),
                    )
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    StatusWidgetPowerButton(context, presentation, background)
                }
            }
        }
    }
}

internal fun statusWidgetSimpleContentWidth(width: Dp): Dp = width.coerceIn(0.dp, 300.dp)

internal fun statusWidgetSimpleActionWidth(available: Dp, requested: Dp = available): Dp =
    requested.coerceAtLeast(48.dp).coerceAtMost(available.coerceAtLeast(0.dp))

@Composable
private fun StatusWidgetSimpleLogo(
    context: Context,
    logoSize: Dp,
    touchSize: Dp,
) {
    Box(
        modifier = GlanceModifier
            .size(touchSize)
            .clickable(actionStartActivity<CliMainActivity>()),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = widgetLogoImage(context, LocalWidgetNight.current, R.drawable.fox_brand),
            contentDescription = context.getString(R.string.widget_status_open_app),
            modifier = GlanceModifier.size(logoSize),
        )
    }
}

@Composable
private fun StatusWidgetSimpleStatusBlock(
    context: Context,
    text: String,
    color: Color,
    identities: List<StatusWidgetSimpleIdentityToken>,
    background: WidgetBackground,
    metrics: StatusWidgetSimpleMetrics,
    availableWidth: Dp,
) {
    if (availableWidth <= 0.dp) return
    Column(
        horizontalAlignment = Alignment.Start,
    ) {
        StatusWidgetSimpleStatusText(
            context = context,
            text = text,
            color = color,
            fontSize = metrics.statusFontSize,
            iconColor = background.secondaryText,
            iconSize = metrics.statusIconSize,
            maxWidth = availableWidth,
        )
        Spacer(modifier = GlanceModifier.height(1.dp))
        StatusWidgetSimpleIdentityRow(
            context = context,
            tokens = identities,
            background = background,
            metrics = metrics,
            maxWidth = availableWidth,
        )
    }
}

@Composable
private fun StatusWidgetSimpleStatusText(
    context: Context,
    text: String,
    color: Color,
    fontSize: Int,
    iconColor: Color,
    iconSize: Dp,
    maxWidth: Dp,
) {
    val gap = 3.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusWidgetStatusGlobe(iconColor, iconSize)
        Spacer(modifier = GlanceModifier.width(gap))
        StyledWidgetText(
            context = context,
            text = text,
            color = color,
            fontSize = fontSize,
            uppercase = false,
            maxWidth = (maxWidth - iconSize - gap).coerceAtLeast(0.dp),
        )
    }
}

@Composable
private fun StatusWidgetStatusGlobe(color: Color, size: Dp) {
    Image(
        provider = ImageProvider(R.drawable.lin_globe),
        contentDescription = null,
        colorFilter = ColorFilter.tint(ColorProvider(widgetInk(color, LocalWidgetNight.current))),
        modifier = GlanceModifier.size(size),
    )
}

@Composable
private fun StatusWidgetSimpleIdentityRow(
    context: Context,
    tokens: List<StatusWidgetSimpleIdentityToken>,
    background: WidgetBackground,
    metrics: StatusWidgetSimpleMetrics,
    maxWidth: Dp,
) {
    val contentWidth = maxWidth.coerceAtLeast(0.dp)
    if (contentWidth <= 0.dp) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (tokens.isEmpty()) {
            StyledWidgetText(
                context = context,
                text = WIDGET_DASH,
                color = background.secondaryText,
                fontSize = metrics.locationFontSize,
                maxWidth = contentWidth
            )
        }
        val tokenCount = tokens.size.coerceAtLeast(1)
        val separatorWidth = if (tokenCount > 1) {
            measureStyledWidgetTextWidth(context, " · ", metrics.locationFontSize)
                .coerceAtMost(contentWidth / tokenCount)
        } else {
            0.dp
        }
        val tokenWidth = (
            (contentWidth - separatorWidth * (tokenCount - 1)) / tokenCount
            ).coerceAtLeast(0.dp)
        tokens.forEachIndexed { index, token ->
            if (index > 0 && separatorWidth > 0.dp) {
                StyledWidgetText(
                    context = context,
                    text = " · ",
                    color = background.secondaryText,
                    fontSize = metrics.locationFontSize,
                    maxWidth = separatorWidth,
                )
            }
            StatusWidgetSimpleLocation(
                context = context,
                identity = token.identity,
                background = background,
                metrics = metrics,
                maxWidth = tokenWidth,
            )
        }
    }
}

@Composable
private fun StatusWidgetSimpleLocation(
    context: Context,
    identity: IpInfo?,
    background: WidgetBackground,
    metrics: StatusWidgetSimpleMetrics,
    maxWidth: Dp,
) {
    val code = statusWidgetCountryFlagCode(identity?.countryCode)?.uppercase(Locale.US)
    val countryFlag = statusWidgetCountryFlag(context, code)
    val flagSize = countryFlag?.let {
        styledWidgetFlagSize(context, it.bitmap, metrics.locationFontSize, LocalWidgetPixelArtEnabled.current)
    } ?: DpSize.Zero
    val showFlag = countryFlag != null && flagSize.height > 0.dp && maxWidth > flagSize.width + 3.dp
    val textWidth = (maxWidth - if (showFlag) flagSize.width + 3.dp else 0.dp).coerceAtLeast(0.dp)
    if (textWidth <= 0.dp) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showFlag && countryFlag != null) {
            Image(
                provider = ImageProvider(countryFlag.bitmap),
                contentDescription = countryFlag.countryCode,
                modifier = GlanceModifier.width(flagSize.width).height(flagSize.height),
            )
            Spacer(modifier = GlanceModifier.width(3.dp))
        }
        StyledWidgetText(
            context = context,
            text = identity?.city?.trim()?.takeIf(String::isNotBlank) ?: code ?: WIDGET_DASH,
            color = background.text,
            fontSize = metrics.locationFontSize,
            maxWidth = textWidth,
        )
    }
}

internal fun statusWidgetSimpleActionEnabled(connection: StatusWidgetConnection): Boolean =
    connection != StatusWidgetConnection.DISCONNECTING

@Composable
private fun StatusWidgetPowerButton(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground
) {
    val action = presentation.simplePowerAction()
    val stop = action == StatusWidgetSimplePowerAction.STOP
    val enabled = statusWidgetSimpleActionEnabled(presentation.connection)
    val light = background.text == Color.Black
    val ink = when {
        LocalWidgetNight.current -> Color.White
        stop -> if (light) CliLightColors.err else WIDGET_ERROR
        else -> if (light) CliLightColors.ok else WIDGET_OK
    }
    val description = if (enabled) {
        context.getString(
            if (stop) R.string.widget_status_disconnect_action else R.string.widget_status_connect_action,
        )
    } else {
        presentation.connection.text(context)
    }
    val touch = GlanceModifier.size(STATUS_WIDGET_SIMPLE_TOUCH_SIZE).cornerRadius(WIDGET_ACTION_CORNER_RADIUS)
    Box(
        modifier = if (enabled) {
            touch.clickable(
                actionSendBroadcast(
                    Intent(context, StatusWidgetCommandReceiver::class.java).setAction(
                        if (stop) StatusWidgetCommandReceiver.ACTION_STOP else StatusWidgetCommandReceiver.ACTION_START,
                    ),
                )
            )
        } else {
            touch
        },
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(R.drawable.widget_power_outline),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(ink)),
            modifier = GlanceModifier.size(38.dp)
        )
        Image(
            provider = ImageProvider(if (stop) R.drawable.lin_player_stop else R.drawable.lin_power),
            contentDescription = description,
            colorFilter = ColorFilter.tint(ColorProvider(ink)),
            modifier = GlanceModifier.size(19.dp)
        )
    }
}

internal fun statusWidgetSimpleMetrics(
    width: Dp,
    height: Dp,
): StatusWidgetSimpleMetrics {
    val compact =
        width < STATUS_WIDGET_SIMPLE_WIDE_WIDTH || height < STATUS_WIDGET_SIMPLE_TALL_HEIGHT
    return if (compact) {
        StatusWidgetSimpleMetrics(
            circleSize = 30.dp,
            powerSize = 18.dp,
            statusIconSize = 12.dp,
            statusFontSize = 11,
            locationFontSize = 10,
            horizontalPadding = 5.dp,
        )
    } else {
        StatusWidgetSimpleMetrics(
            circleSize = 36.dp,
            powerSize = 20.dp,
            statusIconSize = 15.dp,
            statusFontSize = 14,
            locationFontSize = 13,
            horizontalPadding = 10.dp,
        )
    }
}

internal data class StatusWidgetSimpleMetrics(
    val circleSize: Dp,
    val powerSize: Dp,
    val statusIconSize: Dp,
    val statusFontSize: Int,
    val locationFontSize: Int,
    val horizontalPadding: Dp,
)

@Composable
private fun StatusWidgetHeader(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
    refreshPhase: StatusWidgetRefreshPhase,
    refreshFrame: Int,
) {
    WidgetBrandHeader(
        context = context,
        background = background,
        connectionLogo = true,
        afterTitle = { StatusWidgetPowerButton(context, presentation, background) },
        trailing = {
            Box(
                modifier =
                GlanceModifier
                    .size(22.dp)
                    .cornerRadius(WIDGET_CIRCLE_CORNER_RADIUS)
                    .clickable(
                        actionSendBroadcast(
                            Intent(context, StatusWidgetCommandReceiver::class.java)
                                .setAction(StatusWidgetCommandReceiver.ACTION_REFRESH),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider =
                    ImageProvider(
                        if (refreshPhase == StatusWidgetRefreshPhase.LOADING) {
                            statusWidgetRefreshSpinnerFrame(refreshFrame)
                        } else {
                            R.drawable.lin_update
                        },
                    ),
                    contentDescription = context.getString(R.string.widget_status_refresh),
                    colorFilter = ColorFilter.tint(ColorProvider(background.icon)),
                    modifier = GlanceModifier.size(16.dp),
                )
            }
        },
    )
}

@Composable
private fun StatusWidgetSummary(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
) {
    val summary = presentation.expandedIdentity().widgetIdentityText()
    val status = presentation.simpleStatus()
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusWidgetStatusGlobe(background.secondaryText, 10.dp)
        Spacer(modifier = GlanceModifier.width(3.dp))
        StyledWidgetText(
            context = context,
            text = presentation.widgetConnectionLabel(context),
            color = status.color,
            fontSize = 9,
            uppercase = false,
        )
        Spacer(modifier = GlanceModifier.width(6.dp))
        Box(
            modifier = GlanceModifier.defaultWeight(),
            contentAlignment = Alignment.CenterStart,
        ) {
            StyledWidgetText(
                context = context,
                text = summary,
                color = background.text,
                fontSize = 9,
                maxWidth = statusWidgetSummaryMaxWidth(LocalSize.current.width),
            )
        }
    }
}

@Composable
private fun StatusWidgetFacts(
    context: Context,
    presentation: StatusWidgetPresentation,
    background: WidgetBackground,
) {
    val status = presentation.simpleStatus()
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_globe,
        label = context.getString(R.string.widget_status_state),
        value = presentation.widgetConnectionLabel(context),
        valueColor = status.color,
        background = background,
    )
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_profiles,
        label = context.getString(R.string.widget_status_vpn_profile),
        value = presentation.vpnProfile.orDash(),
        background = background,
    )
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_shield,
        label = context.getString(R.string.widget_status_vpn_protocol),
        value = presentation.vpnProtocol.orDash(),
        background = background,
    )
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_dns,
        label = context.getString(R.string.widget_status_dns),
        value = presentation.dnsServer,
        background = background,
    )
    StatusComponentsRow(context, presentation.components, background)
    val identityInfo = presentation.expandedIdentity()
    val identity = identityInfo.widgetIdentityText()
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_map,
        label = context.getString(R.string.widget_status_ip_geo),
        value = identity,
        countryFlag = statusWidgetCountryFlag(
            context = context,
            countryCode = identityInfo?.countryCode,
        ),
        background = background,
    )
    StatusFactRow(
        context = context,
        icon = R.drawable.lin_clock,
        label = context.getString(R.string.widget_status_latency),
        value = presentation.vpnLatencyMs.widgetLatencyText(context),
        background = background,
    )
    if (presentation.mode == StatusWidgetMode.TOR || presentation.mode == StatusWidgetMode.VPN_TOR) {
        StatusFactRow(
            context = context,
            icon = R.drawable.lin_tor,
            label = context.getString(R.string.widget_status_tor_ip_geo),
            value = presentation.torIdentity.widgetIdentityText(),
            background = background,
        )
    }
}

@Composable
private fun StatusFactRow(
    context: Context,
    icon: Int,
    label: String,
    value: String,
    background: WidgetBackground,
    valueColor: Color = background.text,
    countryFlag: StatusWidgetCountryFlag? = null,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(background.secondaryText)),
            modifier = GlanceModifier.size(10.dp),
        )
        Spacer(modifier = GlanceModifier.width(3.dp))
        StyledWidgetText(
            context = context,
            text = label,
            color = background.secondaryText,
            fontSize = 8,
            maxWidth = STATUS_WIDGET_FACT_LABEL_MAX_WIDTH,
        )
        Spacer(modifier = GlanceModifier.defaultWeight())
        StyledWidgetText(
            context = context,
            text = value,
            color = valueColor,
            fontSize = 8,
            maxWidth = statusWidgetFactValueMaxWidth(LocalSize.current.width),
        )
        countryFlag?.let { flag ->
            val flagSize = styledWidgetFlagSize(context, flag.bitmap, 8, LocalWidgetPixelArtEnabled.current)
            if (flagSize.height > 0.dp) {
                Spacer(modifier = GlanceModifier.width(3.dp))
                Image(
                    provider = ImageProvider(flag.bitmap),
                    contentDescription = flag.countryCode,
                    modifier = GlanceModifier.width(flagSize.width).height(flagSize.height),
                )
            }
        }
    }
}

@Composable
private fun StatusComponentsRow(
    context: Context,
    components: List<StatusWidgetComponent>,
    background: WidgetBackground,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(R.drawable.lin_settings),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(background.secondaryText)),
            modifier = GlanceModifier.size(10.dp),
        )
        Spacer(modifier = GlanceModifier.width(3.dp))
        StyledWidgetText(
            context = context,
            text = context.getString(R.string.widget_status_components),
            color = background.secondaryText,
            fontSize = 8,
            maxWidth = STATUS_WIDGET_FACT_LABEL_MAX_WIDTH,
        )
        Spacer(modifier = GlanceModifier.defaultWeight())
        if (components.isEmpty()) {
            StyledWidgetText(context, WIDGET_DASH, background.text, 8)
        } else {
            components.forEachIndexed { index, component ->
                if (index > 0) Spacer(modifier = GlanceModifier.width(3.dp))
                Image(
                    provider = ImageProvider(component.icon),
                    contentDescription = component.text(context),
                    colorFilter = ColorFilter.tint(ColorProvider(widgetInk(component.color, LocalWidgetNight.current))),
                    modifier = GlanceModifier.size(9.dp),
                )
                Spacer(modifier = GlanceModifier.width(1.dp))
                StyledWidgetText(context, component.text(context), component.color, 7)
            }
        }
    }
}

@Composable
private fun StatusWidgetControls(
    context: Context,
    presentation: StatusWidgetPresentation,
) {
    if (StatusWidgetControlAction.RESTART in statusWidgetControlActions(presentation.connection, presentation.primaryActive)) {
        StatusWidgetControlButton(context, StatusWidgetControlAction.RESTART, STATUS_WIDGET_CONTROL_HEIGHT)
    }
}

@Composable
private fun StatusWidgetControlButton(
    context: Context,
    action: StatusWidgetControlAction,
    height: Dp,
    modifier: GlanceModifier = GlanceModifier.fillMaxWidth(),
) {
    val label =
        when (action) {
            StatusWidgetControlAction.START -> R.string.widget_status_start
            StatusWidgetControlAction.STOP -> R.string.widget_status_stop
            StatusWidgetControlAction.RESTART -> R.string.widget_status_restart
        }
    val background =
        when (action) {
            StatusWidgetControlAction.START -> R.drawable.widget_start_button
            StatusWidgetControlAction.STOP -> R.drawable.widget_stop_button
            StatusWidgetControlAction.RESTART -> R.drawable.widget_restart_button
        }
    val color =
        when (action) {
            StatusWidgetControlAction.START -> WIDGET_OK
            StatusWidgetControlAction.STOP -> WIDGET_ERROR
            StatusWidgetControlAction.RESTART -> WIDGET_ACCENT
        }
    val command =
        when (action) {
            StatusWidgetControlAction.START -> StatusWidgetCommandReceiver.ACTION_START
            StatusWidgetControlAction.STOP -> StatusWidgetCommandReceiver.ACTION_STOP
            StatusWidgetControlAction.RESTART -> StatusWidgetCommandReceiver.ACTION_RESTART
        }
    StatusOutlinedButton(
        context = context,
        label = context.getString(label),
        backgroundRes = background,
        color = color,
        action = command,
        height = height,
        modifier = modifier,
    )
}

@Composable
private fun StatusOutlinedButton(
    context: Context,
    label: String,
    backgroundRes: Int,
    color: Color,
    action: String?,
    height: Dp,
    modifier: GlanceModifier = GlanceModifier.fillMaxWidth(),
) {
    Box(
        modifier =
        modifier
            .height(height)
            .cornerRadius(WIDGET_ACTION_CORNER_RADIUS)
            .background(ImageProvider(if (LocalWidgetNight.current) R.drawable.widget_night_button else backgroundRes))
            .let { base ->
                if (action == null) {
                    base
                } else {
                    base.clickable(
                        actionSendBroadcast(
                            Intent(context, StatusWidgetCommandReceiver::class.java).setAction(action),
                        ),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        StyledWidgetText(
            context = context,
            text = label,
            color = color,
            fontSize = 10,
            uppercase = true,
        )
    }
}

private fun StatusWidgetConnection.text(context: Context): String =
    context.getString(
        when (this) {
            StatusWidgetConnection.CONNECTED -> R.string.widget_status_connected
            StatusWidgetConnection.CONNECTING -> R.string.widget_status_connecting
            StatusWidgetConnection.RECONNECTING -> R.string.widget_status_reconnecting
            StatusWidgetConnection.DISCONNECTING -> R.string.widget_status_disconnecting
            StatusWidgetConnection.DISCONNECTED -> R.string.widget_status_disconnected
            StatusWidgetConnection.ERROR -> R.string.widget_status_error
        },
    )

private val WIDGET_ACTION_CORNER_RADIUS = 6.dp
private val WIDGET_CIRCLE_CORNER_RADIUS = 100.dp

private val StatusWidgetSimpleStatus.color: Color
    get() =
        when (this) {
            StatusWidgetSimpleStatus.VPN,
            StatusWidgetSimpleStatus.VPN_TOR,
            -> WIDGET_OK
            StatusWidgetSimpleStatus.TOR -> WIDGET_TOR
            StatusWidgetSimpleStatus.I2P,
            StatusWidgetSimpleStatus.FIREWALL,
            StatusWidgetSimpleStatus.CONNECTING,
            StatusWidgetSimpleStatus.RECONNECTING,
            StatusWidgetSimpleStatus.DISCONNECTING,
            -> WIDGET_INFO
            StatusWidgetSimpleStatus.OFF,
            StatusWidgetSimpleStatus.ERROR,
            -> WIDGET_ERROR
        }

private val StatusWidgetComponent.icon: Int
    get() =
        when (this) {
            StatusWidgetComponent.FIREWALL -> R.drawable.lin_fire
            StatusWidgetComponent.TOR -> R.drawable.lin_tor
            StatusWidgetComponent.I2P -> R.drawable.lin_incognito
            StatusWidgetComponent.SENTINEL -> R.drawable.lin_shield
        }

private val StatusWidgetComponent.color: Color
    get() = if (this == StatusWidgetComponent.FIREWALL) WIDGET_INFO else WIDGET_TOR

private fun StatusWidgetComponent.text(context: Context): String =
    context.getString(
        when (this) {
            StatusWidgetComponent.FIREWALL -> R.string.widget_component_firewall
            StatusWidgetComponent.TOR -> R.string.widget_component_tor
            StatusWidgetComponent.I2P -> R.string.widget_component_i2p
            StatusWidgetComponent.SENTINEL -> R.string.widget_component_sentinel
        },
    )

private fun IpInfo?.widgetIdentityText(): String {
    if (this == null) return WIDGET_DASH
    val address = ip.takeIf(String::isNotBlank) ?: ipv4?.takeIf(String::isNotBlank)
    val country = countryCode?.trim()?.uppercase()?.takeIf(String::isNotBlank)
        ?: countryName?.trim()?.takeIf(String::isNotBlank)
    return listOfNotNull(
        country,
        city?.trim()?.takeIf(String::isNotBlank),
        address,
    ).joinToString(" · ").ifBlank { WIDGET_DASH }
}

internal data class StatusWidgetCountryFlag(
    val bitmap: Bitmap,
    val countryCode: String,
)

internal fun statusWidgetCountryFlag(
    context: Context,
    countryCode: String?,
): StatusWidgetCountryFlag? {
    val code = statusWidgetCountryFlagCode(countryCode) ?: return null
    val bitmap = countryFlagBitmap(context, code) ?: return null
    return StatusWidgetCountryFlag(bitmap, code.uppercase(Locale.ROOT))
}

internal fun statusWidgetCountryFlagCode(countryCode: String?): String? = countryFlagCode(countryCode)

private fun Long?.widgetLatencyText(context: Context): String =
    this?.takeIf { it > 0L }?.let { context.getString(R.string.widget_status_latency_value, it) }
        ?: WIDGET_DASH

private fun String?.orDash(): String = this?.takeIf(String::isNotBlank) ?: WIDGET_DASH

internal val STATUS_WIDGET_EXPANDED_HEIGHT = 162.dp
private val STATUS_WIDGET_SIMPLE_WIDE_WIDTH = 240.dp
private val STATUS_WIDGET_SIMPLE_TALL_HEIGHT = 180.dp
private val STATUS_WIDGET_SIMPLE_TOUCH_SIZE = 48.dp
private val STATUS_WIDGET_CONTROL_HEIGHT = 32.dp
private val STATUS_WIDGET_FACT_LABEL_MAX_WIDTH = 88.dp
private val STATUS_WIDGET_FACT_RESERVED_WIDTH = 150.dp
private val STATUS_WIDGET_FACT_VALUE_MIN_WIDTH = 72.dp
private val STATUS_WIDGET_SUMMARY_RESERVED_WIDTH = 105.dp
private val STATUS_WIDGET_SUMMARY_MIN_WIDTH = 72.dp
private const val WIDGET_DASH = "—"

private fun statusWidgetFactValueMaxWidth(widgetWidth: Dp): Dp =
    (widgetWidth - STATUS_WIDGET_FACT_RESERVED_WIDTH).coerceAtLeast(STATUS_WIDGET_FACT_VALUE_MIN_WIDTH)

private fun statusWidgetSummaryMaxWidth(widgetWidth: Dp): Dp =
    (widgetWidth - STATUS_WIDGET_SUMMARY_RESERVED_WIDTH).coerceAtLeast(STATUS_WIDGET_SUMMARY_MIN_WIDTH)

internal fun statusWidgetRefreshSpinnerFrame(frame: Int): Int =
    when (frame.mod(STATUS_WIDGET_REFRESH_FRAME_COUNT)) {
        1 -> R.drawable.widget_refresh_spinner_90
        2 -> R.drawable.widget_refresh_spinner_180
        3 -> R.drawable.widget_refresh_spinner_270
        else -> R.drawable.lin_update
    }
