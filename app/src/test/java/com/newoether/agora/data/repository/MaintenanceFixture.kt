package com.newoether.agora.data.repository

/** Read-only and DAO-only fixtures should fail if a path unexpectedly enqueues platform work. */
internal val failOnMaintenance: () -> Unit = { error("Unexpected maintenance request") }
