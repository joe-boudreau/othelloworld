package com.othelloworld.benchmark

import com.othelloworld.engine.Engine
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.evaluation.v3.V3BoardEvaluator
import com.othelloworld.engine.evaluation.v3.playGame
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val GAMES_PER_SEED = 8
private const val SEARCH_DEPTH = 5
private const val TEMPERATURE = 0.25
private const val RANDOM_SEED = 38_320_261_201L
private const val WEIGHTS_PATH = "benchmark/reference/v1/weights.json"
private const val CALIBRATION_PATH = "benchmark/reference/v1/calibration.json"
private val calibrationJson = Json { prettyPrint = true }

@Serializable
internal data class BenchmarkCalibration(
    val version: Int,
    val evaluator: String,
    val weightsPath: String,
    val weightsSha256: String,
    val seedPositionsPath: String,
    val seedPositionsSha256: String,
    val searchDepth: Int,
    val temperature: Double,
    val randomSeed: Long,
    val gamesPerSeed: Int,
    val totalGames: Int,
    val categories: List<CategoryCalibration>,
)

@Serializable
internal data class CategoryCalibration(
    val stage: String,
    val strength: String,
    val seedCount: Int,
    val blackWins: Int,
    val whiteWins: Int,
    val draws: Int,
    val blackExpectedScore: Double,
    val weight: Double,
)

private enum class SelfPlayOutcome { BLACK_WIN, WHITE_WIN, DRAW }

private data class SeedCalibration(val seed: SeedPosition, val outcomes: List<SelfPlayOutcome>)

fun main() = runBlocking {
    val seedFile = File(DEFAULT_SEED_POSITIONS_PATH)
    val weightsFile = File(WEIGHTS_PATH)
    val seeds = SeedPositionsRepository(seedFile).read()
    require(seeds.isNotEmpty() && seeds.none { it.gameStatus.isTerminal() }) {
        "Calibration requires non-terminal seed positions"
    }
    val weightsHash = sha256(weightsFile)
    val seedHash = sha256(seedFile)
    val evaluator = V3BoardEvaluator(WEIGHTS_PATH)
    val totalGames = seeds.size * GAMES_PER_SEED
    val workers = minOf(8, Runtime.getRuntime().availableProcessors())
    val dispatcher = Dispatchers.Default.limitedParallelism(workers)
    val completed = AtomicInteger()
    println("Calibrating ${seeds.size} seeds × $GAMES_PER_SEED games at depth $SEARCH_DEPTH, temperature $TEMPERATURE ($workers workers)")

    val results = coroutineScope {
        seeds.mapIndexed { seedIndex, seed ->
            async(dispatcher) {
                val outcomes = List(GAMES_PER_SEED) { rollout ->
                    val gameIndex = seedIndex.toLong() * GAMES_PER_SEED + rollout
                    val blackSeed = RANDOM_SEED + 2 * gameIndex
                    val finalBoard = playGame(
                        seed.board,
                        seed.gameStatus,
                        referenceEngine(evaluator, blackSeed),
                        referenceEngine(evaluator, blackSeed + 1),
                    )
                    val count = completed.incrementAndGet()
                    if (count % 500 == 0 || count == totalGames) println("Completed $count / $totalGames games")
                    when {
                        finalBoard.blackPieceCount > finalBoard.whitePieceCount -> SelfPlayOutcome.BLACK_WIN
                        finalBoard.blackPieceCount < finalBoard.whitePieceCount -> SelfPlayOutcome.WHITE_WIN
                        else -> SelfPlayOutcome.DRAW
                    }
                }
                SeedCalibration(seed, outcomes)
            }
        }.awaitAll()
    }

    val byCategory = results.groupBy { it.seed.stage to it.seed.strength }
    val categories = BenchmarkStage.entries.flatMap { stage ->
        StrengthCategory.entries.map { strength ->
            val category = byCategory.getValue(stage to strength)
            val outcomes = category.flatMap { it.outcomes }
            categoryCalibration(
                stage,
                strength,
                category.size,
                outcomes.count { it == SelfPlayOutcome.BLACK_WIN },
                outcomes.count { it == SelfPlayOutcome.WHITE_WIN },
                outcomes.count { it == SelfPlayOutcome.DRAW },
            )
        }
    }
    categories.forEach { category ->
        println(
            "%s/%s: B %d W %d D %d, Black expected score %.1f%%, weight %.3f".format(
                Locale.ROOT,
                category.stage, category.strength, category.blackWins, category.whiteWins, category.draws,
                category.blackExpectedScore * 100, category.weight,
            )
        )
    }

    val calibration = BenchmarkCalibration(
        version = 1,
        evaluator = "v3",
        weightsPath = WEIGHTS_PATH,
        weightsSha256 = weightsHash,
        seedPositionsPath = DEFAULT_SEED_POSITIONS_PATH,
        seedPositionsSha256 = seedHash,
        searchDepth = SEARCH_DEPTH,
        temperature = TEMPERATURE,
        randomSeed = RANDOM_SEED,
        gamesPerSeed = GAMES_PER_SEED,
        totalGames = totalGames,
        categories = categories,
    )
    val output = File(CALIBRATION_PATH)
    val json = calibrationJson.encodeToString(calibration) + "\n"
    output.writeText(json)
    println("Wrote calibration to ${output.absolutePath}")
}

internal fun categoryCalibration(
    stage: BenchmarkStage,
    strength: StrengthCategory,
    seedCount: Int,
    blackWins: Int,
    whiteWins: Int,
    draws: Int,
): CategoryCalibration {
    val games = blackWins + whiteWins + draws
    require(games > 0) { "Calibration category has no games" }
    val expectedScore = (blackWins + 0.5 * draws) / games
    return CategoryCalibration(
        stage.csvValue, strength.csvValue, seedCount, blackWins, whiteWins, draws,
        expectedScore, 4 * expectedScore * (1 - expectedScore),
    )
}

private fun referenceEngine(evaluator: V3BoardEvaluator, randomSeed: Long): Engine =
    Engine(
        NegamaxWithAlphaBetaSearch(
            searchDepth = SEARCH_DEPTH,
            boardEvaluator = evaluator,
            temperature = TEMPERATURE,
            randomSeed = randomSeed,
        )
    )
