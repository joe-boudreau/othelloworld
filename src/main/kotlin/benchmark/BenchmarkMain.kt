package com.othelloworld.benchmark

import com.othelloworld.engine.evaluation.v2.V2BoardEvaluator

import com.othelloworld.engine.Engine
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.evaluation.blackPieceRatio
import com.othelloworld.engine.evaluation.pieceDiffScore
import com.othelloworld.engine.evaluation.v1.V1BoardEvaluator
import com.othelloworld.engine.evaluation.v3.V3BoardEvaluator
import com.othelloworld.engine.evaluation.whitePieceRatio
import java.io.File
import java.time.Instant

fun main(args: Array<String>) {
    require(args.size in 4..6) {
        "Expected: " +
            "<p1 evaluator version> " +
            "<p2 evaluator version> " +
            "<player 1 weights path> " +
            "<player 2 weights path> " +
            "[optional] <p1 search depth> default: 7" +
            "[optional] <p2 search depth> default: 7"
    }

    val p1EvaluatorVersion = args[0]
    val p2EvaluatorVersion = args[1]
    val p1WeightsPath = args[2]
    val p2WeightsPath = args[3]
    val p1SearchDepth = args.getOrNull(4)?.toInt() ?: 7
    val p2SearchDepth = args.getOrNull(5)?.toInt() ?: 7
    val seedPositions = SeedPositionsRepository().read()
    val benchmarkGames = createBenchmarkGames(seedPositions)
    val startedAt = Instant.now()

    println("Benchmark configuration:")
    println("  player 1 evaluator version: $p1EvaluatorVersion")
    println("  player 2 evaluator version: $p2EvaluatorVersion")
    println("  player 1 weights: $p1WeightsPath")
    println("  player 2 weights: $p2WeightsPath")
    println("  player 1 search depth: $p1SearchDepth")
    println("  player 2 search depth: $p2SearchDepth")
    println("  seed positions: ${seedPositions.size}")
    println("  total games: ${benchmarkGames.size}")

    val p1Evaluator = when (p1EvaluatorVersion) {
        "v1" -> V1BoardEvaluator()
        "v2" -> V2BoardEvaluator(p1WeightsPath)
        "v3" -> V3BoardEvaluator(p1WeightsPath)
        else -> throw IllegalArgumentException("Unknown evaluator version: $p1EvaluatorVersion")
    }

    val p2Evaluator = when (p2EvaluatorVersion) {
        "v1" -> V1BoardEvaluator()
        "v2" -> V2BoardEvaluator(p2WeightsPath)
        "v3" -> V3BoardEvaluator(p2WeightsPath)
        else -> throw IllegalArgumentException("Unknown evaluator version: $p2EvaluatorVersion")
    }

    val gameResults = mutableListOf<BenchmarkGameResult>()
    benchmarkGames.forEach { benchmarkGame ->
        val seedPosition = benchmarkGame.seedPosition
        val p1IsBlack = benchmarkGame.p1IsBlack

        val player1Engine = Engine(NegamaxWithAlphaBetaSearch(p1SearchDepth,p1Evaluator))

        val player2Engine = Engine(NegamaxWithAlphaBetaSearch(p2SearchDepth,p2Evaluator))

        fun getMovingEngine(gameStatus : GameStatus) = if (gameStatus.blackToMove() && p1IsBlack || gameStatus.whiteToMove() && !p1IsBlack) player1Engine else player2Engine

        var boardState = seedPosition.board
        var gameStatus = seedPosition.gameStatus

        while (!gameStatus.isTerminal()) {
            val result = getMovingEngine(gameStatus).makeEngineMove(boardState, gameStatus)
            boardState = result.first
            gameStatus = result.second
        }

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
                moveSelectionAlgorithm = NegamaxWithAlphaBetaSearch.NAME,
            ),
            player2 = BenchmarkPlayerConfiguration(
                evaluatorVersion = p2EvaluatorVersion,
                weightsPath = p2WeightsPath,
                searchDepth = p2SearchDepth,
                moveSelectionAlgorithm = NegamaxWithAlphaBetaSearch.NAME,
            ),
            seedPositionsPath = File(DEFAULT_SEED_POSITIONS_PATH).absolutePath,
            seedPositionCount = seedPositions.size,
            gamesPerSeedPosition = 2,
        ),
        gameResults = gameResults,
        startedAt = startedAt,
        completedAt = Instant.now(),
    )
    val artifacts = BenchmarkReportWriter().write(report)

    println("Benchmark complete:")
    println("  P1 win percentage: ${report.p1Stats.averageWinPercent}%")
    println("  P2 win percentage: ${report.p2Stats.averageWinPercent}%")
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
