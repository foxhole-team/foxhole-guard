package com.foxhole.guard.ui.about

import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.foxhole.guard.R
import com.foxhole.guard.ui.launcher.LocalFoxCoat
import com.foxhole.guard.ui.launcher.setNightFur

@Composable
internal fun nightFoxGesture(modifier: Modifier, enabled: Boolean): Modifier {
    val coat = LocalFoxCoat.current
    if (!enabled || !coat.night) return modifier
    val context = LocalContext.current
    val label = stringResource(R.string.fox_night_monochrome)
    return modifier.toggleable(value = coat.monoFur, role = Role.Switch) { setNightFur(context, it) }
        .semantics { contentDescription = label }
}
