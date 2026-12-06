package com.foxhole.guard.ui.cli.palette

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Small, process-wide UI sidecar. It never calls settings/runtime/VPN repositories. */
internal class GuardPaletteStore private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "guard_color_palettes_v1",
        Context.MODE_PRIVATE,
    )
    private val mutex = Mutex()
    private val mutableSelection = MutableStateFlow(readSelection())
    private var previousCommitFailed = false
    val selection: StateFlow<GuardPaletteSelection> = mutableSelection.asStateFlow()

    suspend fun selectOutlineMode(enabled: Boolean): Boolean = update { it.copy(outlineMode = enabled) }

    suspend fun selectPalette(id: String): Boolean {
        require(id == EXISTING_FOXHOLE_PALETTE || GuardPaletteCatalog.find(id) != null)
        return update { it.copy(paletteId = id) }
    }

    suspend fun selectAccent(paletteId: String, accentId: String): Boolean {
        require(GuardPaletteCatalog.find(paletteId) != null)
        require(accentId in GUARD_PALETTE_ACCENT_IDS)
        return update { selection ->
            val values = selection.accentOverrides.toMutableMap()
            if (accentId == DEFAULT_PALETTE_ACCENT) {
                values.remove(paletteId)
            } else {
                values[paletteId] = accentId
            }
            selection.copy(accentOverrides = values.toMap())
        }
    }

    private fun readSelection(): GuardPaletteSelection {
        val all = preferences.all
        return GuardPaletteSelection(
            outlineMode = all[OUTLINE_KEY] == true,
            paletteId = all[PALETTE_KEY] as? String ?: EXISTING_FOXHOLE_PALETTE,
            accentOverrides = all.entries.mapNotNull { (key, value) ->
                if (key.startsWith(ACCENT_PREFIX) && value is String) {
                    key.removePrefix(ACCENT_PREFIX) to value
                } else {
                    null
                }
            }.toMap(),
        )
    }

    private suspend fun update(
        transform: (GuardPaletteSelection) -> GuardPaletteSelection,
    ): Boolean = mutex.withLock {
        val next = transform(mutableSelection.value)
        if (next == mutableSelection.value && !previousCommitFailed) return@withLock true
        // A navigation/configuration change cannot separate disk commit from StateFlow publish.
        // Cancellation while waiting for the mutex still writes nothing.
        withContext(NonCancellable + Dispatchers.IO) {
            val saved = try {
                val editor = preferences.edit()
                // commit(false) can still update SharedPreferences' in-memory map.
                // Write the full controlled snapshot so a later success cannot persist a
                // previously rejected partial choice. Preserve unrelated/non-string keys.
                preferences.all.forEach { (key, value) ->
                    if (key.startsWith(ACCENT_PREFIX) && value is String) editor.remove(key)
                }
                editor.putBoolean(OUTLINE_KEY, next.outlineMode)
                editor.putString(PALETTE_KEY, next.paletteId)
                next.accentOverrides.forEach { (paletteId, accentId) ->
                    editor.putString(ACCENT_PREFIX + paletteId, accentId)
                }
                editor.commit()
            } catch (_: RuntimeException) {
                false
            }
            previousCommitFailed = !saved
            if (saved) mutableSelection.value = next
            saved
        }
    }

    companion object {
        private const val OUTLINE_KEY = "outline_view"
        private const val PALETTE_KEY = "palette_id"
        private const val ACCENT_PREFIX = "accent_override."

        @Volatile private var instance: GuardPaletteStore? = null

        fun get(context: Context): GuardPaletteStore = instance ?: synchronized(this) {
            instance ?: GuardPaletteStore(context.applicationContext).also { instance = it }
        }
    }
}
