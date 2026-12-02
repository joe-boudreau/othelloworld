package com.othelloworld.benchmark

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus.BLACK_TO_MOVE
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

        assertEquals(PlayerStats(50.0, 50.0, 50.0, rating = 50.0), report.p1Stats)
        assertEquals(PlayerStats(50.0, 50.0, 56.0, rating = 50.0), report.p2Stats)
    }

    @Test
    fun `writes matching timestamped HTML and JSON reports`() {
        val report = sampleReport()
        val outputDirectory = createTempDirectory().toFile()

        val artifacts = BenchmarkReportWriter(outputDirectory).write(report)

        assertEquals("benchmark-report-20260909T123456789Z.html", artifacts.htmlFile.name)
        assertEquals("benchmark-report-20260909T123456789Z.json", artifacts.jsonFile.name)
        assertEquals(report, Json.decodeFromString<BenchmarkReport>(artifacts.jsonFile.readText()))

        val html = artifacts.htmlFile.readText()
        val details = html.substringAfter("<dl class=\"run-details\">").substringBefore("</dl>")
        val configuration = html.substringAfter("Engine Configuration</h2>").substringBefore("</section>")
        assertEquals(
            listOf("Started", "Completed", "Duration", "Total games", "Seed file"),
            Regex("<dt>(.*?)</dt>").findAll(details).map { it.groupValues[1] }.toList(),
        )
        assertTrue(details.contains("2026-09-09 12:34:56 UTC"))
        assertEquals(
            listOf("CPU", "Memory", "Java heap limit", "Max time per move", "Max search depth",
                "Algorithm", "Evaluator version", "Weights file"),
            Regex("<th scope=\"row\">(.*?)</th>").findAll(configuration).map { it.groupValues[1] }.toList(),
        )
        assertTrue(configuration.contains("<td>512 MiB</td><td>512 MiB</td>"))
        assertTrue(configuration.contains("<td>100 ms</td><td>100 ms</td>"))
        assertTrue(configuration.contains("<td>7</td><td>6</td>"))
        assertTrue(configuration.contains("<td>weights&lt;&amp;one.json</td><td>weights-two.json</td>"))
        assertFalse(html.contains("sha256:test-image"))
        assertFalse(html.contains("Run metadata"))
        assertTrue(html.contains("P1 win % as Black"))
        assertTrue(html.contains("<th scope=\"row\">Total</th><td>15</td><td>15</td><td>0</td>"))
        assertTrue(html.contains("<dt>Average moves in wins</dt><dd>56.00</dd>"))
    }

    @Test
    fun `draws count toward the total and a player with no wins has no move average`() {
        val report = sampleReport(secondGameWinner = BenchmarkWinner.DRAW)
        val artifacts = BenchmarkReportWriter(createTempDirectory().toFile()).write(report)
        val html = artifacts.htmlFile.readText()

        assertEquals(50.0, report.p1Stats.averageTotalMoves)
        assertEquals(null, report.p2Stats.averageTotalMoves)
        assertEquals(75.0, report.p1Stats.rating)
        assertEquals(25.0, report.p2Stats.rating)
        assertEquals(report, Json.decodeFromString<BenchmarkReport>(artifacts.jsonFile.readText()))
        assertTrue(html.contains("<th scope=\"row\">Total</th><td>15</td><td>0</td><td>15</td>"))
        assertTrue(html.contains("<dt>Average moves in wins</dt><dd>N/A</dd>"))
        assertTrue(html.contains("<dt>Rating out of 100</dt><dd>75.00</dd>"))
    }

    private fun sampleReport(secondGameWinner: BenchmarkWinner = BenchmarkWinner.P2): BenchmarkReport {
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
                    winner = secondGameWinner,
                    p1PieceRatioPercent = 40.0,
                    p2PieceRatioPercent = 60.0,
                    totalMoves = 56,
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
                maxMoveTimeMillis = 100,
                workerResources = BenchmarkWorkerResources(
                    image = "othelloworld:benchmark",
                    imageId = "sha256:test-image",
                    cpu = 0,
                    cpuLimit = 1,
                    memoryMiB = 512,
                    javaHeapMiB = 256,
                    warmupRequestsPerWorker = 15,
                    responseGraceMillis = 250,
                    untimedResponseTimeoutMillis = 300_000,
                ),
            ),
            gameResults = gameResults,
            startedAt = Instant.parse("2026-09-09T12:34:56.789Z"),
            completedAt = Instant.parse("2026-09-09T12:35:06.789Z"),
        )
    }
}
