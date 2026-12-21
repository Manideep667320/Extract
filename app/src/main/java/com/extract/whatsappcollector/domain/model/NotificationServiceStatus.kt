package com.extract.whatsappcollector.domain.model

data class NotificationServiceStatus(
    val isPermissionGranted: Boolean = false,
    val isServiceConnected: Boolean = false,
    val lastConnectedTime: Long = 0L,
    val capturedCount: Int = 0,
    val duplicateDroppedCount: Int = 0,
    val unselectedRejectedCount: Int = 0
)
