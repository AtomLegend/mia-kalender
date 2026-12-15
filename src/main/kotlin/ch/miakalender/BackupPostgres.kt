package ch.miakalender

import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Component
internal class BackupPostgres(
    private val jdbc: JdbcClient,
    @Value("\${spring.datasource.url}") private val databaseUrl: String,
    @Value("\${spring.datasource.username}") private val databaseUser: String,
    @Value("\${spring.datasource.password}") private val databasePassword: String,
) {
    fun schemaVersion(): Int =
        jdbc.sql("SELECT max(CAST(version AS integer)) FROM flyway_schema_history WHERE success AND version IS NOT NULL")
            .query(Int::class.java).single()

    fun dump(destination: Path) = postgres(
        listOf("pg_dump", "--format=custom", "--no-password", "--file=$destination"),
        databaseUrl, databaseUser, databasePassword, "dump_failed",
    )

    fun postgres(
        args: List<String>, url: String, user: String, password: String, failure: String, input: ByteArray? = null,
    ) {
        val builder = ProcessBuilder(args + listOf("--dbname=${url.removePrefix("jdbc:")}", "--username=$user"))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        val environment = builder.environment()
        val executablePath = environment.getValue("PATH")
        environment.clear()
        environment["PATH"] = executablePath
        environment["LANG"] = "C.UTF-8"
        environment["PGPASSWORD"] = password
        environment["PGCONNECT_TIMEOUT"] = "10"
        val process = try {
            builder.start()
        } catch (_: java.io.IOException) {
            throw BackupFailure(failure)
        }
        try {
            Executors.newVirtualThreadPerTaskExecutor().use { writer ->
                val write = writer.submit { process.outputStream.use { if (input != null) it.write(input) } }
                try {
                    if (!process.waitFor(90, TimeUnit.SECONDS) || process.exitValue() != 0) {
                        throw BackupFailure(failure)
                    }
                    write.get(5, TimeUnit.SECONDS)
                } finally {
                    // Stop the child before waiting for its stdin writer to close.
                    process.destroyForcibly()
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw BackupFailure(failure)
        } catch (_: java.util.concurrent.ExecutionException) {
            throw BackupFailure(failure)
        } catch (_: java.util.concurrent.TimeoutException) {
            throw BackupFailure(failure)
        } finally {
            process.destroyForcibly()
        }
    }
}
