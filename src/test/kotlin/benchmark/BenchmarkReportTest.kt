package com.othelloworld.benchmark

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus.BLACK_TO_MOVE
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class BenchmarkReportTest {

    @Test
    fun `aggregates results by player colour stage and strength`() {
        val report = sampleReport()

        BenchmarkStage.entries.forEach { stage ->
            StrengthCategory.entries.forEach { strength ->
                assertEquals(
                    100.0,
                    report.winPercentages.p1AsBlack.forStage(stage).forStrength(strength),
                )
                assertEquals(
                    0.0,
                    report.winPercentages.p1AsWhite.forStage(stage).forStrength(strength),
                )
                assertEquals(
                    100.0,
                    report.winPercentages.p2AsBlack.forStage(stage).forStrength(strength),
                )
                assertEquals(
                    0.0,
                    report.winPercentages.p2AsWhite.forStage(stage).forStrength(strength),
                )
            }
            assertEquals(OutcomeCounts(p1Wins = 5, p2Wins = 5, draws = 0), report.overallResults.forStage(stage))
        }

        assertEquals(PlayerStats(50.0, 50.0, 50.0), report.p1Stats)
        assertEquals(PlayerStats(50.0, 50.0, 50.0), report.p2Stats)
    }

    @Test
    fun `writes matching timestamped HTML and JSON reports`() {
        val report = sampleReport()
        val outputDirectory = createTempDirectory().toFile()

        val artifacts = BenchmarkReportWriter(outputDirectory).write(report)

        assertEquals("benchmark-report-20260909T123456789Z.html", artifacts.htmlFile.name)
        assertEquals("benchmark-report-20260909T123456789Z.json", artifacts.jsonFile.name)
        assertEquals(report, Json.decodeFromString<BenchmarkReport>(artifacts.jsonFile.readText()))
        assertTrue(artifacts.htmlFile.readText().contains("P1 win % as Black"))
        assertTrue(artifacts.htmlFile.readText().contains("weights&lt;&amp;one.json"))
    }

    private fun sampleReport(): BenchmarkReport {
        val seedPositions = BenchmarkStage.entries.flatMapIndexed { stageIndex, stage ->
            StrengthCategory.entries.mapIndexed { strengthIndex, strength ->
                SeedPosition(
                    board = BoardState(
                        whitePositions = 1L shl (stageIndex * 8 + strengthIndex),
                        blackPositions = 1L shl (32 + stageIndex * 8 + strengthIndex),
                    ),
                    gameStatus = BLACK_TO_MOVE,
                    stage = stage,
                    strength = strength,
                    referenceScore = 0.0,
                )
            }
        }
        val gameResults = seedPositions.flatMap { seedPosition ->
            listOf(
                BenchmarkGameResult(
                    seedPosition = seedPosition,
                    p1IsBlack = true,
                    winner = BenchmarkWinner.P1,
                    p1PieceRatioPercent = 60.0,
                    p2PieceRatioPercent = 40.0,
                    totalMoves = 50,
                ),
                BenchmarkGameResult(
                    seedPosition = seedPosition,
                    p1IsBlack = false,
                    winner = BenchmarkWinner.P2,
                    p1PieceRatioPercent = 40.0,
                    p2PieceRatioPercent = 60.0,
                    totalMoves = 50,
                ),
            )
        }

        return buildBenchmarkReport(
            parameters = BenchmarkRunParameters(
                player1 = BenchmarkPlayerConfiguration(
                    evaluatorVersion = "v3",
                    weightsPath = "weights<&one.json",
                    searchDepth = 7,
                    moveSelectionAlgorithm = "negamax-alpha-beta",
                ),
                player2 = BenchmarkPlayerConfiguration(
                    evaluatorVersion = "v3",
                    weightsPath = "weights-two.json",
                    searchDepth = 6,
                    moveSelectionAlgorithm = "negamax-alpha-beta",
                ),
                seedPositionsPath = "benchmark/seed-positions.csv",
                seedPositionCount = seedPositions.size,
                gamesPerSeedPosition = 2,
            ),
            gameResults = gameResults,
            startedAt = Instant.parse("2026-09-09T12:34:56.789Z"),
            completedAt = Instant.parse("2026-09-09T12:35:06.789Z"),
        )
    }
}
