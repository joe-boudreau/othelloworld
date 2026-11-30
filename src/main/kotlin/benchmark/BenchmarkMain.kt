package com.othelloworld.benchmark

import com.othelloworld.engine.EngineFactory
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.evaluation.blackPieceRatio
import com.othelloworld.engine.evaluation.pieceDiffScore
import com.othelloworld.engine.evaluation.whitePieceRatio
import java.io.File
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

fun main(args: Array<String>) {
    require(args.size in 4..9) {
        "Expected: " +
            "<p1 evaluator version> " +
            "<p2 evaluator version> " +
            "<player 1 weights path> " +
            "<player 2 weights path> " +
            "[p1 search depth] [p2 search depth] [p1 algorithm] [p2 algorithm] [max move time in ms]"
    }

    val p1EvaluatorVersion = args[0]
    val p2EvaluatorVersion = args[1]
    val p1WeightsPath = args[2]
    val p2WeightsPath = args[3]
    val maxMoveTimeMillis = args.getOrNull(8)?.toLong()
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
    val seedPositions = SeedPositionsRepository().read()
    val benchmarkGames = createBenchmarkGames(seedPositions)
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
    println("  seed positions: ${seedPositions.size}")
    println("  total games: ${benchmarkGames.size}")

    val player1Engine = EngineFactory.create(p1Algorithm, p1SearchDepth, p1EvaluatorVersion, p1WeightsPath)
    val player2Engine = EngineFactory.create(p2Algorithm, p2SearchDepth, p2EvaluatorVersion, p2WeightsPath)
    val gameResults = mutableListOf<BenchmarkGameResult>()
    var totalGameDuration = Duration.ZERO
    benchmarkGames.forEach { benchmarkGame ->
        val seedPosition = benchmarkGame.seedPosition
        val p1IsBlack = benchmarkGame.p1IsBlack

        fun getMovingEngine(gameStatus : GameStatus) = if (gameStatus.blackToMove() && p1IsBlack || gameStatus.whiteToMove() && !p1IsBlack) player1Engine else player2Engine

        var boardState = seedPosition.board
        var gameStatus = seedPosition.gameStatus

        val gameStartedAt = TimeSource.Monotonic.markNow()
        while (!gameStatus.isTerminal()) {
            val result = getMovingEngine(gameStatus).makeEngineMove(boardState, gameStatus, timeBudget)
            boardState = result.first
            gameStatus = result.second
        }
        totalGameDuration += gameStartedAt.elapsedNow()

        val outcome = boardState.pieceDiffScore()  // normalized to [-1, 1]
        val blackPieceRatio = boardState.blackPieceRatio()
        val whitePieceRatio = boardState.whitePieceRatio()
        val numberOfMoves = boardState.turnNumber // max is 60

        val blackWins = outcome > 0
        val draw = outcome == 0.0
        val p1Wins = !draw && (blackWins && p1IsBlack || !blackWins && !p1IsBlack)
        val winner = when {
            draw -> BenchmarkWinner.DRAW
            p1Wins -> BenchmarkWinner.P1
            else -> BenchmarkWinner.P2
        }

        gameResults.add(
            BenchmarkGameResult(
                seedPosition = seedPosition,
                p1IsBlack = p1IsBlack,
                winner = winner,
                p1PieceRatioPercent =
                    (if (p1IsBlack) blackPieceRatio else whitePieceRatio) * 100,
                p2PieceRatioPercent =
                    (if (p1IsBlack) whitePieceRatio else blackPieceRatio) * 100,
                totalMoves = numberOfMoves,
            )
        )
    }

    val report = buildBenchmarkReport(
        parameters = BenchmarkRunParameters(
            player1 = BenchmarkPlayerConfiguration(
                evaluatorVersion = p1EvaluatorVersion,
                weightsPath = p1WeightsPath,
                searchDepth = p1SearchDepth,
                moveSelectionAlgorithm = player1Engine.algorithmName,
            ),
            player2 = BenchmarkPlayerConfiguration(
                evaluatorVersion = p2EvaluatorVersion,
                weightsPath = p2WeightsPath,
                searchDepth = p2SearchDepth,
                moveSelectionAlgorithm = player2Engine.algorithmName,
            ),
            seedPositionsPath = File(DEFAULT_SEED_POSITIONS_PATH).absolutePath,
            seedPositionCount = seedPositions.size,
            gamesPerSeedPosition = 2,
            maxMoveTimeMillis = maxMoveTimeMillis,
        ),
        gameResults = gameResults,
        startedAt = startedAt,
        completedAt = Instant.now(),
    )
    val artifacts = BenchmarkReportWriter().write(report)

    println("Benchmark complete:")
    println("  P1 win percentage: ${report.p1Stats.averageWinPercent}%")
    println("  P2 win percentage: ${report.p2Stats.averageWinPercent}%")
    val averageGameDuration = totalGameDuration / gameResults.size
    println("  Average game duration: ${averageGameDuration.toString(DurationUnit.MILLISECONDS, 2)}")
    println("  HTML report: ${artifacts.htmlFile.absolutePath}")
    println("  JSON report: ${artifacts.jsonFile.absolutePath}")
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
