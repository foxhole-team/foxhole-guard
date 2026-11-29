package com.foxhole.guard.router

internal val RouterWizardState.awaitingWebPin: Boolean
    get() = stage == RouterWizardStage.PIN_SETUP_REQUIRED && path == RouterWizardPath.PAIR

internal val RouterWizardState.editingInstallOptions: Boolean
    get() = path == RouterWizardPath.SETUP && (stage == RouterWizardStage.PROTOCOLS || stage == RouterWizardStage.INSTALL)

internal val RouterWizardState.editingPinLicense: Boolean
    get() = stage == RouterWizardStage.NEW_PIN && (licenseRequired || installedInThisWizard)

internal fun RouterWizardState.acceptsOptions(input: RouterWizardOptions, currentGeneration: () -> Long): Boolean =
    !busy && acceptsLicenseGeneration(input, currentGeneration)

internal fun RouterWizardState.acceptsLicenseGeneration(input: RouterWizardOptions, currentGeneration: () -> Long): Boolean =
    input.licenseGeneration == options.licenseGeneration && options.licenseGeneration == currentGeneration()

internal fun RouterWizardState.withInstallOptions(input: RouterWizardOptions, hasProposal: Boolean): RouterWizardState =
    copy(
        options = options.copy(
            autoUpdateEnabled = if (stage == RouterWizardStage.PROTOCOLS) input.autoUpdateEnabled else options.autoUpdateEnabled,
            licenseAccepted = if (stage == RouterWizardStage.INSTALL && hasProposal) input.licenseAccepted else options.licenseAccepted
        ),
        error = null
    )
