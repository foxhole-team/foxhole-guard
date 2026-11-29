package com.foxhole.guard.router.ui

import androidx.compose.runtime.Composable
import com.foxhole.guard.R

@Composable
internal fun RouterUnpairedMobileContent() {
    GuardRouterSheetContent(
        R.string.guard_router_router_review_management,
        R.drawable.lin_router,
        scrollable = true,
    ) {
        RouterCompactNotice(paired = false, message = R.string.router_unpaired_mobile)
    }
}
