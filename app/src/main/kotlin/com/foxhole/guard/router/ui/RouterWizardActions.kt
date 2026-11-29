package com.foxhole.guard.router.ui

import com.foxhole.guard.router.RouterInstallProtocol
import com.foxhole.guard.router.RouterWizardOptions

internal data class RouterWizardActions(
    val inspect: (String) -> Unit,
    val trust: () -> Unit,
    val installProtocols: (Set<RouterInstallProtocol>) -> Unit,
    val confirmInstallProtocols: () -> Unit,
    val login: suspend (CharArray) -> Unit,
    val newPin: (CharArray) -> Unit,
    val install: () -> Unit,
    val options: (RouterWizardOptions) -> Unit,
    val finish: (CharArray?) -> Unit,
    val failure: () -> Unit,
    val openRouterSetup: (() -> Unit)? = null,
    val installCompactSelection: ((Set<RouterInstallProtocol>, Boolean) -> Unit)? = null,
    val loginKey: (suspend (ByteArray, CharArray) -> Unit)? = null,
    val setupAddress: ((String) -> Unit)? = null,
    val confirmCompatibility: (() -> Unit)? = null,
    val foreground: (suspend () -> Unit)? = null,
    val background: (() -> Unit)? = null,
)
