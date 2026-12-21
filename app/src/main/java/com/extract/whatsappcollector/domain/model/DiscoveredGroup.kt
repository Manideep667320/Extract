package com.extract.whatsappcollector.domain.model

data class DiscoveredGroup(
    val groupName: String,
    val sourcePackage: String,
    val lastSeenTimestamp: Long
)
