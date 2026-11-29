package com.foxhole.guard.router

internal fun invalidRouterResponse(): Nothing = throw RouterApiFailure(RouterApiError.INVALID_RESPONSE)
internal fun unsupportedRouterAction(): Nothing = throw RouterApiFailure(RouterApiError.UNSUPPORTED)
internal fun conflictingRouterState(): Nothing = throw RouterApiFailure(RouterApiError.CONFLICT)
