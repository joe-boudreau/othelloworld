package com.othelloworld.benchmark

import com.othelloworld.engine.Engine
import com.othelloworld.engine.algorithms.Greedy
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.exceptions.InvalidMoveException
import com.othelloworld.engine.evaluation.blackPieceRatio
import com.othelloworld.engine.evaluation.pieceDiffScore
import com.othelloworld.engine.evaluation.whitePieceRatio
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

fun main(args: Array<String>) {
    require(args.size in 4..14) {
        "Expected: " +
            "<p1 evaluator version> " +
            "<p2 evaluator version> " +
            "<player 1 weights path> " +
            "<player 2 weights path> " +
            "[p1 search depth] [p2 search depth] [p1 algorithm] [p2 algorithm] [max move time in ms] " +
            "[first worker CPU] [worker memory in MiB] [p1 worker image] [p2 worker image] [worker CPU count]"
    }

    val p1EvaluatorVersion = args[0]
    val p2EvaluatorVersion = args[1]
    val p1WeightsPath = args[2]
    val p2WeightsPath = args[3]
    val maxMoveTimeMillis = args.getOrNull(8)?.takeIf(String::isNotEmpty)?.toLong()
    val timeBudget = maxMoveTimeMillis?.milliseconds
    require(timeBudget == null || (maxMoveTimeMillis > 0 && timeBudget.isFinite())) {
        "Max move time must be a positive, finite number of milliseconds"
    }
    val defaultDepth = if (timeBudget == null) 7 else null
    val p1SearchDepth = args.getOrNull(4)?.takeIf { it.isNotEmpty() }?.toInt() ?: defaultDepth
    val p2SearchDepth = args.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toInt() ?: defaultDepth
    val p1Algorithm = args.getOrNull(6) ?: NegamaxWithAlphaBetaSearch.NAME
    val p2Algorithm = args.getOrNull(7) ?: NegamaxWithAlphaBetaSearch.NAME
    require(timeBudget == null ||
        (p1Algorithm == NegamaxWithAlphaBetaSearch.NAME && p2Algorithm == NegamaxWithAlphaBetaSearch.NAME)) {
        "A max move time currently requires negamax-alpha-beta for both players"
    }
    val cpu = args.getOrNull(9)?.toInt() ?: DEFAULT_WORKER_CPU
    val memoryMiB = args.getOrNull(10)?.toInt() ?: DEFAULT_WORKER_MEMORY_MIB
    val p1ImageReference = args.getOrNull(11) ?: DEFAULT_WORKER_IMAGE
    val p2ImageReference = args.getOrNull(12) ?: DEFAULT_WORKER_IMAGE
    val cpuLimit = args.getOrNull(13)?.toInt() ?: DEFAULT_WORKER_CPUS
    require(p1ImageReference.isNotBlank() && p2ImageReference.isNotBlank()) {
        "Worker images must be local Docker image references"
    }
    require(cpu >= 0) { "Worker CPU must be non-negative" }
    require(cpuLimit > 0) { "Worker CPU count must be positive" }
    require(memoryMiB >= 128) { "Worker memory must be at least 128 MiB" }

    val p1Image = BenchmarkWorkerImage(p1ImageReference, resolveWorkerImage(p1ImageReference))
    val p2Image = if (p1ImageReference == p2ImageReference) p1Image
        else BenchmarkWorkerImage(p2ImageReference, resolveWorkerImage(p2ImageReference))
    val player1 = BenchmarkPlayerConfiguration(p1EvaluatorVersion, p1WeightsPath, p1SearchDepth, p1Algorithm, p1Image)
    val player2 = BenchmarkPlayerConfiguration(p2EvaluatorVersion, p2WeightsPath, p2SearchDepth, p2Algorithm, p2Image)
    val seedPositions = SeedPositionsRepository().read()
    val benchmarkGames = createBenchmarkGames(seedPositions)
    val warmupPositions = seedPositions.distinctBy { it.stage to it.strength }
    val workerResources = BenchmarkWorkerResources(
        cpu = cpu,
        cpuLimit = cpuLimit,
        memoryMiB = memoryMiB,
        javaHeapMiB = memoryMiB / 2,
        warmupRequestsPerWorker = warmupPositions.size,
        responseGraceMillis = WORKER_RESPONSE_GRACE_MILLIS,
        untimedResponseTimeoutMillis = UNTIMED_WORKER_TIMEOUT_MILLIS,
    )
    val startedAt = Instant.now()

    println("Benchmark configuration:")
    println("  player 1 evaluator version: $p1EvaluatorVersion")
    println("  player 2 evaluator version: $p2EvaluatorVersion")
    println("  player 1 weights: $p1WeightsPath")
    println("  player 2 weights: $p2WeightsPath")
    println("  player 1 search depth: ${p1SearchDepth ?: "unlimited"}")
    println("  player 2 search depth: ${p2SearchDepth ?: "unlimited"}")
    println("  max move time: ${maxMoveTimeMillis?.let { "$it ms" } ?: "none"}")
    println("  player 1 algorithm: $p1Algorithm")
    println("  player 2 algorithm: $p2Algorithm")
    println("  player 1 worker image: ${p1Image.reference} (${p1Image.id})")
    println("  player 2 worker image: ${p2Image.reference} (${p2Image.id})")
    println("  worker CPU: ${workerResources.cpuDescription} per worker")
    println("  worker memory: $memoryMiB MiB per worker, swap disabled")
    println("  seed positions: ${seedPositions.size}")
    println("  total games: ${benchmarkGames.size}")

    val referee = Engine(Greedy()) // algo doesn't matter, it's just validating moves
    var totalGameDuration = Duration.ZERO
    val gameResults = DockerBenchmarkWorker("P1", workerResources, player1).use { p1 ->
        p1.awaitReady()
        DockerBenchmarkWorker("P2", workerResources, player2).use { p2 ->
            p2.awaitReady()
            warmupPositions.forEach { seed ->
                for (worker in listOf(p1, p2)) {
                    val square = worker.selectMove(seed.board, seed.gameStatus, maxMoveTimeMillis)
                    referee.makePlayerMove(seed.board, seed.gameStatus, square)
                }
            }
            benchmarkGames.mapIndexed { index, game ->
                val gameStartedAt = TimeSource.Monotonic.markNow()
                val result = playBenchmarkGame(game, p1, p2, referee, maxMoveTimeMillis, gameNumber = index + 1)
                totalGameDuration += gameStartedAt.elapsedNow()
                result
            }
        }
    }

    val report = buildBenchmarkReport(
        parameters = BenchmarkRunParameters(
            player1 = player1,
            player2 = player2,
            seedPositionsPath = File(DEFAULT_SEED_POSITIONS_PATH).absolutePath,
            seedPositionCount = seedPositions.size,
            gamesPerSeedPosition = 2,
            maxMoveTimeMillis = maxMoveTimeMillis,
            workerResources = workerResources,
        ),
        gameResults = gameResults,
        startedAt = startedAt,
        completedAt = Instant.now(),
    )
    val artifacts = BenchmarkReportWriter().write(report)

    println("Benchmark complete:")
    println("  Ratings out of 100: P1 %.2f, P2 %.2f".format(Locale.ROOT, report.p1Stats.rating, report.p2Stats.rating))
    println("  P1 win percentage: ${report.p1Stats.averageWinPercent}%")
    println("  P2 win percentage: ${report.p2Stats.averageWinPercent}%")
    val averageGameDuration = totalGameDuration / gameResults.size
    println("  Average game duration: ${averageGameDuration.toString(DurationUnit.MILLISECONDS, 2)}")
    println("  HTML report: ${artifacts.htmlFile.absolutePath}")
    println("  JSON report: ${artifacts.jsonFile.absolutePath}")
}

private fun playBenchmarkGame(
    game: BenchmarkGame,
    p1: DockerBenchmarkWorker,
    p2: DockerBenchmarkWorker,
    referee: Engine,
    maxMoveTimeMillis: Long?,
    gameNumber: Int,
): BenchmarkGameResult {
    var board = game.seedPosition.board
    var status = game.seedPosition.gameStatus
    while (!status.isTerminal()) {
        val p1ToMove = status.blackToMove() == game.p1IsBlack
        val worker = if (p1ToMove) p1 else p2
        try {
            val square = worker.selectMove(board, status, maxMoveTimeMillis)
            val (updatedBoard, updatedStatus) = referee.makePlayerMove(board, status, square)
            board = updatedBoard
            status = updatedStatus
        } catch (error: IllegalStateException) {
            throw IllegalStateException("Game $gameNumber, turn ${board.turnNumber}: ${error.message}", error)
        } catch (error: InvalidMoveException) {
            val player = if (p1ToMove) "P1" else "P2"
            throw IllegalStateException("Game $gameNumber, turn ${board.turnNumber}: $player returned an illegal move", error)
        }
    }

    val outcome = board.pieceDiffScore()
    val winner = when {
        outcome == 0.0 -> BenchmarkWinner.DRAW
        (outcome > 0) == game.p1IsBlack -> BenchmarkWinner.P1
        else -> BenchmarkWinner.P2
    }
    return BenchmarkGameResult(
        seedPosition = game.seedPosition,
        p1IsBlack = game.p1IsBlack,
        winner = winner,
        p1PieceRatioPercent = (if (game.p1IsBlack) board.blackPieceRatio() else board.whitePieceRatio()) * 100,
        p2PieceRatioPercent = (if (game.p1IsBlack) board.whitePieceRatio() else board.blackPieceRatio()) * 100,
        totalMoves = board.turnNumber,
    )
}

internal data class BenchmarkGame(
    val seedPosition: SeedPosition,
    val p1IsBlack: Boolean,
)

internal fun createBenchmarkGames(seedPositions: List<SeedPosition>): List<BenchmarkGame> =
    seedPositions.flatMap { seedPosition ->
        listOf(
            BenchmarkGame(seedPosition, p1IsBlack = true),
            BenchmarkGame(seedPosition, p1IsBlack = false),
        )
    }
