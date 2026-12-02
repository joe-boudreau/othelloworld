package com.othelloworld.benchmark

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import java.io.File
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

internal const val DEFAULT_WORKER_IMAGE = "othelloworld:benchmark"
internal const val DEFAULT_WORKER_MEMORY_MIB = 512
internal const val DEFAULT_WORKER_CPU = 0
internal const val DEFAULT_WORKER_CPUS = 1
internal const val WORKER_RESPONSE_GRACE_MILLIS = 250L
internal const val UNTIMED_WORKER_TIMEOUT_MILLIS = 300_000L

internal fun resolveWorkerImage(image: String): String {
    val process = ProcessBuilder("docker", "image", "inspect", "--format", "{{.Id}}", image)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
    try {
        check(process.waitFor(10, SECONDS) && process.exitValue() == 0) {
            "Cannot inspect Docker image '$image'. Start Docker and build the image with docker build -t $image ."
        }
        return process.inputStream.bufferedReader().use { it.readText().trim() }.also {
            check(it.matches(Regex("sha256:[a-f0-9]{64}"))) { "Unexpected Docker image ID: $it" }
        }
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}

internal class DockerBenchmarkWorker(
    private val label: String,
    resources: BenchmarkWorkerResources,
    player: BenchmarkPlayerConfiguration,
) : AutoCloseable {
    private val container = "othello-benchmark-${UUID.randomUUID()}"
    private val process = ProcessBuilder(workerCommand(container, resources, player))
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
    private val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val output = process.inputStream.bufferedReader(Charsets.UTF_8)
    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "$label benchmark worker I/O").apply { isDaemon = true }
    }
    private var requestId = 0L
    private val shutdownHook = Thread(::stopWorker, "$label benchmark worker cleanup")

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
    }

    fun awaitReady() {
        val response = exchange("startup", 1.minutes)
        check(response == WORKER_READY) { "$label returned an incompatible worker handshake: $response" }
    }

    fun selectMove(board: BoardState, status: GameStatus, timeBudgetMillis: Long?): Int {
        val request = MoveRequest(++requestId, board.blackPositions, board.whitePositions, status.name, timeBudgetMillis)
        val responseTimeout = resourcesTimeout(timeBudgetMillis)
        val reply = exchange("move request ${request.id}", responseTimeout, Json.encodeToString(request))
        val response = try {
            Json.decodeFromString<MoveResponse>(reply)
        } catch (error: IllegalArgumentException) {
            throw IllegalStateException("$label returned an invalid response for request ${request.id}", error)
        }
        check(response.id == request.id) {
            "$label returned request ID ${response.id}, expected ${request.id}"
        }
        check(response.square in 0..63) { "$label returned an invalid square: ${response.square}" }
        return response.square
    }

    private fun exchange(operation: String, timeout: Duration, request: String? = null): String {
        val response = io.submit<String> {
            if (request != null) {
                input.write(request)
                input.newLine()
                input.flush()
            }
            checkNotNull(output.readLine()) { "Worker closed stdout" }
        }
        try {
            return response.get(timeout.inWholeMilliseconds, MILLISECONDS)
        } catch (error: TimeoutException) {
            response.cancel(true)
            throw IllegalStateException("$label timed out after $timeout during $operation", error)
        } catch (error: ExecutionException) {
            throw IllegalStateException("$label failed during $operation: ${error.cause?.message}", error.cause)
        }
    }

    override fun close() {
        try {
            stopWorker()
        } finally {
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    @Synchronized
    private fun stopWorker() {
        try {
            // Close the raw stream so shutdown doesn't wait for a blocked buffered write.
            runCatching { process.outputStream.close() }
            if (!process.waitFor(2, SECONDS)) {
                val remove = ProcessBuilder("docker", "rm", "-f", container)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start()
                if (!remove.waitFor(5, SECONDS)) remove.destroyForcibly()
            }
        } finally {
            if (process.isAlive) process.destroyForcibly()
            io.shutdownNow()
        }
    }
}

private fun resourcesTimeout(timeBudgetMillis: Long?): Duration =
    if (timeBudgetMillis == null) UNTIMED_WORKER_TIMEOUT_MILLIS.milliseconds
    else timeBudgetMillis.milliseconds + WORKER_RESPONSE_GRACE_MILLIS.milliseconds

private fun workerCommand(
    container: String,
    resources: BenchmarkWorkerResources,
    player: BenchmarkPlayerConfiguration,
): List<String> = buildList {
    addAll(listOf(
        "docker", "run", "--rm", "--interactive", "--name", container,
        "--pull=never", "--network=none", "--cpus=${resources.cpuLimit}", "--cpuset-cpus=${resources.cpuSet}",
        "--memory=${resources.memoryMiB}m", "--memory-swap=${resources.memoryMiB}m",
        "--entrypoint", "java",
    ))

    val weightsPath = if (player.weightsPath?.isNotBlank() ?: false) {
        val weights = File(player.weightsPath).canonicalFile
        require(weights.isFile) { "Weights file does not exist: $weights" }
        val source = "source=${weights.path}".replace("\"", "\"\"")
        val target = "/benchmark-weights.json"
        addAll(listOf("--mount", "type=bind,\"$source\",target=$target,readonly"))
        target
    } else { "" }

    addAll(listOf(
        requireNotNull(player.workerImage) { "Worker image must be resolved before launch" }.id,
        "-Xmx${resources.javaHeapMiB}m", "-XX:ActiveProcessorCount=${resources.cpuLimit}",
        "-cp", "/app/othelloworld.jar", "com.othelloworld.benchmark.BenchmarkWorkerMainKt",
        player.moveSelectionAlgorithm, player.evaluatorVersion, player.searchDepth?.toString().orEmpty(), weightsPath,
    ))
}
