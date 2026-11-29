package com.foxhole.guard.router

internal class RouterWizardPairingRecords(
    private val storage: RouterPairingStore,
    private val transport: RouterWizardTransport,
    private val deviceName: String,
    private val beforeRouterSelection: (suspend () -> Unit)?,
    private val addingNew: () -> Boolean,
    private val pairingRetry: () -> Boolean,
    private val ensureOwner: suspend () -> Unit,
    private val fail: (RouterWizardError) -> Nothing,
) {
    suspend fun verifyLegacyIdentity(resetFoxHole: Boolean, pinned: RouterTlsIdentity) {
        if (resetFoxHole) fail(RouterWizardError.UNSUPPORTED)
        val observed = transport.inspectIdentity(pinned.endpoint)
        ensureOwner()
        if (observed != pinned) fail(RouterWizardError.IDENTITY)
        val saved = storage.readAll()
        try {
            if (saved.any { it.identity.endpoint == pinned.endpoint && it.identity != pinned }) {
                fail(
                    RouterWizardError.IDENTITY
                )
            }
        } finally { saved.forEach(RouterPairing::clear) }
    }

    suspend fun rejectChangedIdentity(candidate: RouterTlsIdentity) {
        val saved = storage.readAll()
        try {
            ensureOwner()
            val known = saved.singleOrNull { it.identity.certificateSha256 == candidate.certificateSha256 }
            if (known != null) {
                updateSavedIdentity(known, candidate)
            } else if (!addingNew() && saved.isNotEmpty()) fail(RouterWizardError.IDENTITY)
        } finally { saved.forEach(RouterPairing::clear) }
    }

    private suspend fun updateSavedIdentity(known: RouterPairing, candidate: RouterTlsIdentity) {
        val current = storage.listSaved().selectedId
        if (current != known.id) {
            beforeRouterSelection?.invoke()
            ensureOwner()
            storage.selectSaved(known.id)
            ensureOwner()
        }
        if (known.identity != candidate) {
            val moved = known.atVerifiedIdentity(candidate)
            try {
                storage.save(moved)
                ensureOwner()
            } finally { moved.clear() }
        }
    }

    suspend fun requireAdditionCapacity() {
        if (addingNew() && storage.listSaved().routers.size >= MAX_SAVED_ROUTERS) fail(RouterWizardError.LIMIT)
        ensureOwner()
    }

    suspend fun pairingForIdentity(saved: RouterPairing?, actualIdentity: RouterTlsIdentity): RouterPairing =
        if (saved != null && saved.identity == actualIdentity) {
            saved
        } else if (pairingRetry() && saved != null && saved.identity.certificateSha256 == actualIdentity.certificateSha256) {
            // PIN-authenticated retry keeps the old record until pair authentication succeeds below.
            saved.atVerifiedIdentity(actualIdentity).also { saved.clear() }
        } else {
            saved?.clear()
            if (storage.listSaved().routers.size >= MAX_SAVED_ROUTERS) fail(RouterWizardError.LIMIT)
            beforeRouterSelection?.invoke()
            ensureOwner()
            RouterPairing.create(actualIdentity, deviceName.take(128)).also {
                ensureOwner()
                storage.save(it)
                ensureOwner()
            }
        }

    suspend fun conflictsWithSavedIdentity(
        saved: List<RouterPairing>,
        candidate: RouterTlsIdentity,
    ): Boolean =
        try {
            ensureOwner()
            !addingNew() && saved.isNotEmpty() &&
                saved.none { it.identity.certificateSha256 == candidate.certificateSha256 }
        } finally { saved.forEach(RouterPairing::clear) }
}
