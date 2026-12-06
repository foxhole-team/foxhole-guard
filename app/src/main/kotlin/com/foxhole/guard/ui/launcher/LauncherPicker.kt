package com.foxhole.guard.ui.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliRadius
import com.foxhole.guard.ui.cli.components.cliPanelRowPressable
import com.foxhole.guard.ui.cli.palette.GuardPaletteCatalog

private const val ORIGINAL = "foxhole.existing"
private val icons = mapOf(
    "foxhole.existing" to (R.mipmap.ic_foxhole_existing to R.mipmap.ic_foxhole_existing_space),
    "foxhole.mint-arcade-night" to (R.mipmap.ic_foxhole_mint_arcade_night to R.mipmap.ic_foxhole_mint_arcade_night_space),
    "foxhole.mint-arcade-day" to (R.mipmap.ic_foxhole_mint_arcade_day to R.mipmap.ic_foxhole_mint_arcade_day_space),
    "omarchy.catppuccin-mocha" to (R.mipmap.ic_omarchy_catppuccin_mocha to R.mipmap.ic_omarchy_catppuccin_mocha_space),
    "omarchy.everforest" to (R.mipmap.ic_omarchy_everforest to R.mipmap.ic_omarchy_everforest_space),
    "omarchy.white" to (R.mipmap.ic_omarchy_white to R.mipmap.ic_omarchy_white_space),
    "omarchy.flexoki-light" to (R.mipmap.ic_omarchy_flexoki_light to R.mipmap.ic_omarchy_flexoki_light_space),
    "omarchy.catppuccin-latte" to (R.mipmap.ic_omarchy_catppuccin_latte to R.mipmap.ic_omarchy_catppuccin_latte_space),
    "omarchy.rose-pine-dawn" to (R.mipmap.ic_omarchy_rose_pine_dawn to R.mipmap.ic_omarchy_rose_pine_dawn_space),
    "omarchy.tokyo-night" to (R.mipmap.ic_omarchy_tokyo_night to R.mipmap.ic_omarchy_tokyo_night_space),
    "omarchy.nord" to (R.mipmap.ic_omarchy_nord to R.mipmap.ic_omarchy_nord_space),
    "omarchy.gruvbox" to (R.mipmap.ic_omarchy_gruvbox to R.mipmap.ic_omarchy_gruvbox_space),
)
private data class Choice(
    val palette: String,
    val auto: Boolean,
    val space: Boolean,
    val nightMono: Boolean?,
    val manualChoice: Boolean,
) {
    val followsNight: Boolean get() = nightMono != null || auto || !manualChoice
    fun effective(theme: String) = (if (auto) theme else palette).takeIf(icons::containsKey) ?: ORIGINAL
}

private fun prefs(c: Context) = c.getSharedPreferences("launcher_icon", Context.MODE_PRIVATE)
private fun read(c: Context): Choice = prefs(c).run {
    val night = if (contains("night_mono_fur")) getBoolean("night_mono_fur", true) else null
    if (contains("palette")) {
        Choice(
            getString("palette", ORIGINAL) ?: ORIGINAL,
            getBoolean("auto", false),
            getBoolean("space", false),
            night,
            true
        )
    } else {
        val active = enabledLaunchers(c).singleOrNull()
        val preserved = icons.keys.firstNotNullOfOrNull { key ->
            when (active) {
                componentFor(c, key, true) -> key to true
                componentFor(c, key, false) -> key to false
                else -> null
            }
        }
        Choice(
            preserved?.first ?: ORIGINAL,
            false,
            preserved?.second ?: false,
            night,
            preserved != null && preserved != (ORIGINAL to false)
        )
    }
}

private fun resolvedKey(choice: Choice, style: FoxCoatStyle, palette: String = choice.effective(style.theme)): String {
    if (style.night && choice.followsNight) {
        return if (choice.nightMono == false) "night/natural" else "night/mono"
    }
    if (palette != style.theme) return palette
    val accent = when {
        palette != ORIGINAL -> style.accentId
        style.light && style.accentId == "default" -> "original_light"
        style.light -> "light_" + style.accentId
        else -> style.accentId
    }
    val key = "$palette/$accent"
    return if (key in launcherCoatVariants) key else palette
}

private fun componentFor(context: Context, key: String, space: Boolean): ComponentName {
    val name = when {
        key == ORIGINAL && !space -> "com.foxhole.guard.ui.cli.ColorLauncher"
        else -> {
            val suffix = if (key.startsWith("night/")) key.replace("night/", "fox_night_") else key
            val stem = suffix.replace('.', '_').replace('-', '_').replace('/', '_')
            "com.foxhole.guard.launcher." + stem + if (space) "_space" else ""
        }
    }
    return ComponentName(context, name)
}

private fun enabledLaunchers(context: Context): List<ComponentName> {
    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
    return context.packageManager.queryIntentActivities(intent, 0).mapNotNull {
        val name = it.activityInfo.name
        if (name.startsWith("com.foxhole.guard.launcher.") || name == "com.foxhole.guard.ui.cli.MonochromeLauncher" || name == "com.foxhole.guard.ui.cli.ColorLauncher") {
            ComponentName(
                context,
                name
            )
        } else {
            null
        }
    }
}

private fun applyIcon(c: Context, selected: String, space: Boolean) {
    val manager = c.packageManager
    val target = componentFor(c, selected, space)
    val active = enabledLaunchers(c)
    if (active.size == 1 && active[0] == target) return
    val changes = buildList {
        if (target !in active) add(target to true)
        active.filter { it != target }.forEach { add(it to false) }
    }
    if (changes.isEmpty()) return
    if (Build.VERSION.SDK_INT >= 33) {
        manager.setComponentEnabledSettings(
            changes.map { (component, enabled) ->
                val setting = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                PackageManager.ComponentEnabledSetting(component, setting, PackageManager.DONT_KILL_APP)
            }
        )
    } else {
        changes.forEach { (component, enabled) ->
            val setting = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            manager.setComponentEnabledSetting(
                component,
                setting,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}

internal data class FoxCoatStyle(
    val theme: String = ORIGINAL,
    val accentId: String = "default",
    val tone: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(0xFFF07A14),
    val night: Boolean = false,
    val light: Boolean = false,
    val monoFur: Boolean = true,
)
internal val LocalFoxCoat = androidx.compose.runtime.staticCompositionLocalOf { FoxCoatStyle() }

@Composable
private fun rememberChoice(): Choice {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { prefs(context) }
    var choice by remember(preferences) { mutableStateOf(read(context)) }
    androidx.compose.runtime.DisposableEffect(preferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            choice = read(context)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        choice = read(context)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return choice
}

@Composable
internal fun FoxCoatTheme(
    theme: String,
    accentId: String,
    tone: androidx.compose.ui.graphics.Color,
    night: Boolean,
    light: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val choice = rememberChoice()
    val style = FoxCoatStyle(theme, accentId, tone, night, light, choice.nightMono ?: true)
    val launcher = resolvedKey(choice, style)
    androidx.compose.runtime.LaunchedEffect(context, launcher, choice.space) {
        applyIcon(context, launcher, choice.space)
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalFoxCoat provides style, content = content)
}

internal fun setNightFur(context: Context, monochrome: Boolean) {
    prefs(context).edit().putBoolean("night_mono_fur", monochrome).apply()
}

@Composable
internal fun CurrentLauncherIcon(modifier: Modifier = Modifier) {
    val choice = rememberChoice()
    IconPreview(resolvedKey(choice, LocalFoxCoat.current), choice.space, modifier)
}

@Composable
private fun IconPreview(key: String, stars: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val variants = launcherCoatVariants[key] ?: icons.getValue(key)
    val id = if (stars) variants.second else variants.first
    val bitmap = remember(id, resources, context.theme) {
        requireNotNull(resources.getDrawable(id, context.theme)).toBitmap(96, 96).asImageBitmap()
    }
    Image(bitmap, null, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherPicker(theme: String) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val choice = rememberChoice()
    val style = LocalFoxCoat.current
    val effective = choice.effective(theme)
    val names = GuardPaletteCatalog.all.associate {
        it.id to it.label
    } + (ORIGINAL to stringResource(R.string.launcher_original))
    fun select(next: Choice) {
        applyIcon(context, resolvedKey(next.copy(manualChoice = true), style), next.space)
        prefs(
            context
        ).edit().putString(
            "palette",
            next.palette
        ).putBoolean("auto", next.auto).putBoolean("space", next.space).apply()
    }
    val colors = com.foxhole.guard.ui.cli.LocalCliColors.current
    Row(
        Modifier.cliPanelRowPressable(role = androidx.compose.ui.semantics.Role.DropdownList) { open = true },
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.foxhole.guard.ui.cli.components.CliRowLeadingIcon(R.drawable.lin_apps, colors.accent)
        androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
        Text(
            stringResource(R.string.launcher_icon_label),
            Modifier.weight(1f),
            color = colors.fg,
            style = com.foxhole.guard.ui.cli.cliRowTextStyle()
        )
        Row(
            Modifier.widthIn(max = 176.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val valueStyle = com.foxhole.guard.ui.cli.cliRowTextStyle()
            val cap = com.foxhole.guard.ui.cli.components.cliGlyphInkBounds("H", valueStyle).height()
            CurrentLauncherIcon(Modifier.size(with(androidx.compose.ui.platform.LocalDensity.current) { cap.toDp() }))
            Text(
                names[effective].orEmpty(),
                color = colors.fg,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
                style = com.foxhole.guard.ui.cli.cliRowTextStyle()
            )
            com.foxhole.guard.ui.cli.components.CliDisclosureGlyph(
                expanded = open,
                color = colors.accent,
            )
        }
    }
    com.foxhole.guard.ui.cli.components.CliRowDivider()
    if (open) {
        com.foxhole.guard.ui.cli.components.CliBottomSheet(
            onDismiss = { open = false },
            title = stringResource(R.string.launcher_icon_label),
            icon = R.drawable.lin_apps
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shape = CliRadius.shape
                val list = androidx.compose.foundation.lazy.rememberLazyListState(
                    initialFirstVisibleItemIndex = icons.keys.indexOf(effective).coerceAtLeast(0),
                )
                LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(icons.keys.toList(), key = { it }) { key ->
                        val outline = if (key == effective) {
                            Modifier.border(
                                1.dp,
                                MaterialTheme.colorScheme.primary,
                                shape
                            )
                        } else {
                            Modifier
                        }
                        Column(
                            Modifier.width(
                                96.dp
                            ).clip(
                                shape
                            ).then(outline).selectable(selected = key == effective, role = Role.RadioButton) {
                                select(choice.copy(palette = key, auto = false))
                            }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            IconPreview(resolvedKey(choice, style, key), choice.space, Modifier.size(48.dp))
                            Text(
                                names.getValue(key),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                IconGalleryScrollIndicator(list)
                com.foxhole.guard.ui.cli.components.CliRowDivider()
                com.foxhole.guard.ui.cli.components.CliToggleRow(
                    label = stringResource(R.string.launcher_auto),
                    checked = choice.auto,
                    onToggle = { select(choice.copy(palette = effective, auto = it)) }
                )
                com.foxhole.guard.ui.cli.components.CliRowDivider()
                com.foxhole.guard.ui.cli.components.CliToggleRow(
                    label = stringResource(R.string.launcher_space),
                    checked = choice.space,
                    onToggle = { select(choice.copy(space = it)) }
                )
            }
        }
    }
}

@Composable
private fun IconGalleryScrollIndicator(state: androidx.compose.foundation.lazy.LazyListState) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val thumb = MaterialTheme.colorScheme.primary.copy(alpha = .72f)
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp).height(3.dp),
    ) {
        val indicator = state.scrollIndicatorState ?: return@Canvas
        val viewport = indicator.viewportSize
        val content = indicator.contentSize
        if (viewport <= 0 || content <= viewport || content == Int.MAX_VALUE) return@Canvas
        val width = (size.width * viewport / content).coerceIn(24.dp.toPx().coerceAtMost(size.width), size.width)
        val travel = size.width - width
        val progress = (indicator.scrollOffset.toFloat() / (content - viewport)).coerceIn(0f, 1f)
        val left = travel * if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 1f - progress else progress
        val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        drawRoundRect(
            thumb,
            androidx.compose.ui.geometry.Offset(left, 0f),
            androidx.compose.ui.geometry.Size(width, size.height),
            radius
        )
    }
}
