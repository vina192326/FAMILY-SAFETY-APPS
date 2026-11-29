package com.familysafety.backend

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.routing.routing
import io.ktor.server.routing.get
import io.ktor.server.response.respond
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, host = "0.0.0.0", port = port, module = Application::module).start(wait = true)
}

private val historyPurgeScheduler = Executors.newSingleThreadScheduledExecutor { task ->
    Thread(task, "family-history-retention").apply { isDaemon = true }
}

private fun migrateFamilyDatabase() {
    val jdbcUrl = System.getenv("DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/familysafety"
    val username = System.getenv("DATABASE_USER") ?: "familysafety"
    val password = System.getenv("DATABASE_PASSWORD") ?: "CHANGE_ME"
    require(jdbcUrl.startsWith("jdbc:postgresql://")) { "DATABASE_URL must be a PostgreSQL JDBC URL" }
    require(password.isNotBlank() && password != "CHANGE_ME") {
        "Set DATABASE_PASSWORD in the deployment secret manager before starting the backend"
    }
    Flyway.configure()
        .dataSource(jdbcUrl, username, password)
        .locations("classpath:db/migration")
        .validateMigrationNaming(true)
        .load()
        .migrate()
}

fun Application.module() {
    migrateFamilyDatabase()
    historyPurgeScheduler.scheduleWithFixedDelay(
        { runCatching { purgeExpiredHistoryRecords() } },
        60, 60, TimeUnit.SECONDS
    )
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true })
    }
    initializeOwnerAuthentication()
    routing {
        familyApiRoutes()
        multiDeviceRoutes()
        razorpayWebhookRoutes()
        historyApiRoutes()
        liveTelemetryRoutes()
        kidsAccessRoutes()
        kidsSafetyEventRoutes()
        ownerAuthenticationRoutes()
        ownerParentAccessRoutes()
        subscriptionAndLifetimeRoutes()
        ownerControlledPaymentRoutes()
        publicSupportRoutes()
        get("/health") {
            call.respond(mapOf("status" to "ok"))
        }
    }
}
