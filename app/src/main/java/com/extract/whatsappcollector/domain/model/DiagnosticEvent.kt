package com.extract.whatsappcollector.domain.model

data class DiagnosticEvent(
    val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val eventType: String,
    val sourcePackage: String,
    val groupOrSender: String,
    val details: String,
    val isAlert: Boolean = false
)
