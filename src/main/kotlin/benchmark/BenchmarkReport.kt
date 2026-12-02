package com.othelloworld.benchmark

import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class BenchmarkReport(
    val metadata: BenchmarkRunMetadata,
    val winPercentages: PlayerColourWinPercentages,
    val overallResults: PhaseOverallResults,
    val p1Stats: PlayerStats,
    val p2Stats: PlayerStats,
)

@Serializable
data class BenchmarkRunMetadata(
    val startedAt: String,
    val completedAt: String,
    val durationMillis: Long,
    val player1: BenchmarkPlayerConfiguration,
    val player2: BenchmarkPlayerConfiguration,
    val seedPositionsPath: String,
    val seedPositionCount: Int,
    val gamesPerSeedPosition: Int,
    val totalGames: Int,
    val maxMoveTimeMillis: Long? = null,
    val workerResources: BenchmarkWorkerResources? = null,
)

@Serializable
data class BenchmarkWorkerResources(
    val image: String? = null,
    val imageId: String? = null,
    val cpu: Int,
    val cpuLimit: Int,
    val memoryMiB: Int,
    val javaHeapMiB: Int,
    val warmupRequestsPerWorker: Int,
    val responseGraceMillis: Long,
    val untimedResponseTimeoutMillis: Long,
) {
    internal val cpuSet: String
        get() = if (cpuLimit == 1) cpu.toString() else "$cpu-${cpu.toLong() + cpuLimit - 1}"

    internal val cpuDescription: String
        get() = if (cpuLimit == 1) "1 CPU (logical CPU $cpu)" else "$cpuLimit CPUs (logical CPUs $cpuSet)"
}

@Serializable
data class BenchmarkPlayerConfiguration(
    val evaluatorVersion: String,
    val weightsPath: String?,
    val searchDepth: Int?,
    val moveSelectionAlgorithm: String,
    val workerImage: BenchmarkWorkerImage? = null,
)

@Serializable
data class BenchmarkWorkerImage(val reference: String, val id: String)

@Serializable
data class PlayerColourWinPercentages(
    val p1AsBlack: PhaseStrengthWinPercentages,
    val p1AsWhite: PhaseStrengthWinPercentages,
    val p2AsBlack: PhaseStrengthWinPercentages,
    val p2AsWhite: PhaseStrengthWinPercentages,
)

@Serializable
data class PhaseStrengthWinPercentages(
    val early: StrengthWinPercentages,
    val mid: StrengthWinPercentages,
    val late: StrengthWinPercentages,
) {
    fun forStage(stage: BenchmarkStage): StrengthWinPercentages = when (stage) {
        BenchmarkStage.EARLY -> early
        BenchmarkStage.MID -> mid
        BenchmarkStage.LATE -> late
    }
}

@Serializable
data class StrengthWinPercentages(
    val even: Double,
    val blackAdvantage: Double,
    val whiteAdvantage: Double,
    val strongBlackAdvantage: Double,
    val strongWhiteAdvantage: Double,
) {
    fun forStrength(strength: StrengthCategory): Double = when (strength) {
        StrengthCategory.EVEN -> even
        StrengthCategory.BLACK -> blackAdvantage
        StrengthCategory.WHITE -> whiteAdvantage
        StrengthCategory.STRONG_BLACK -> strongBlackAdvantage
        StrengthCategory.STRONG_WHITE -> strongWhiteAdvantage
    }
}

@Serializable
data class PhaseOverallResults(
    val early: OutcomeCounts,
    val mid: OutcomeCounts,
    val late: OutcomeCounts,
) {
    fun forStage(stage: BenchmarkStage): OutcomeCounts = when (stage) {
        BenchmarkStage.EARLY -> early
        BenchmarkStage.MID -> mid
        BenchmarkStage.LATE -> late
    }
}

@Serializable
data class OutcomeCounts(
    val p1Wins: Int,
    val p2Wins: Int,
    val draws: Int,
)

@Serializable
data class PlayerStats(
    val averageWinPercent: Double,
    val averagePieceRatioPercent: Double,
    val averageTotalMoves: Double?,
    val rating: Double? = null,
)

internal enum class BenchmarkWinner {
    P1,
    P2,
    DRAW,
}

internal data class BenchmarkGameResult(
    val seedPosition: SeedPosition,
    val p1IsBlack: Boolean,
    val winner: BenchmarkWinner,
    val p1PieceRatioPercent: Double,
    val p2PieceRatioPercent: Double,
    val totalMoves: Int,
)

internal data class BenchmarkRunParameters(
    val player1: BenchmarkPlayerConfiguration,
    val player2: BenchmarkPlayerConfiguration,
    val seedPositionsPath: String,
    val seedPositionCount: Int,
    val gamesPerSeedPosition: Int,
    val maxMoveTimeMillis: Long? = null,
    val workerResources: BenchmarkWorkerResources? = null,
)

internal fun buildBenchmarkReport(
    parameters: BenchmarkRunParameters,
    gameResults: List<BenchmarkGameResult>,
    startedAt: Instant,
    completedAt: Instant,
): BenchmarkReport {
    require(gameResults.isNotEmpty()) { "Cannot report an empty benchmark run" }

    return BenchmarkReport(
        metadata = BenchmarkRunMetadata(
            startedAt = startedAt.toString(),
            completedAt = completedAt.toString(),
            durationMillis = Duration.between(startedAt, completedAt).toMillis(),
            player1 = parameters.player1,
            player2 = parameters.player2,
            seedPositionsPath = parameters.seedPositionsPath,
            seedPositionCount = parameters.seedPositionCount,
            gamesPerSeedPosition = parameters.gamesPerSeedPosition,
            totalGames = gameResults.size,
            maxMoveTimeMillis = parameters.maxMoveTimeMillis,
            workerResources = parameters.workerResources,
        ),
        winPercentages = PlayerColourWinPercentages(
            p1AsBlack = winPercentageTable(gameResults, BenchmarkWinner.P1, playerIsBlack = true),
            p1AsWhite = winPercentageTable(gameResults, BenchmarkWinner.P1, playerIsBlack = false),
            p2AsBlack = winPercentageTable(gameResults, BenchmarkWinner.P2, playerIsBlack = true),
            p2AsWhite = winPercentageTable(gameResults, BenchmarkWinner.P2, playerIsBlack = false),
        ),
        overallResults = PhaseOverallResults(
            early = outcomeCounts(gameResults, BenchmarkStage.EARLY),
            mid = outcomeCounts(gameResults, BenchmarkStage.MID),
            late = outcomeCounts(gameResults, BenchmarkStage.LATE),
        ),
        p1Stats = playerStats(gameResults, BenchmarkWinner.P1),
        p2Stats = playerStats(gameResults, BenchmarkWinner.P2),
    )
}

private fun winPercentageTable(
    gameResults: List<BenchmarkGameResult>,
    winner: BenchmarkWinner,
    playerIsBlack: Boolean,
): PhaseStrengthWinPercentages {
    fun row(stage: BenchmarkStage): StrengthWinPercentages {
        fun percentage(strength: StrengthCategory): Double {
            val matchingGames = gameResults.filter { result ->
                val requestedPlayerIsBlack = when (winner) {
                    BenchmarkWinner.P1 -> result.p1IsBlack
                    BenchmarkWinner.P2 -> !result.p1IsBlack
                    BenchmarkWinner.DRAW -> error("Draw is not a player")
                }
                result.seedPosition.stage == stage &&
                    result.seedPosition.strength == strength &&
                    requestedPlayerIsBlack == playerIsBlack
            }
            require(matchingGames.isNotEmpty()) {
                "No games for ${winner.name}, ${if (playerIsBlack) "Black" else "White"}, " +
                    "${stage.csvValue}/${strength.csvValue}"
            }
            return matchingGames.count { it.winner == winner } * 100.0 / matchingGames.size
        }

        return StrengthWinPercentages(
            even = percentage(StrengthCategory.EVEN),
            blackAdvantage = percentage(StrengthCategory.BLACK),
            whiteAdvantage = percentage(StrengthCategory.WHITE),
            strongBlackAdvantage = percentage(StrengthCategory.STRONG_BLACK),
            strongWhiteAdvantage = percentage(StrengthCategory.STRONG_WHITE),
        )
    }

    return PhaseStrengthWinPercentages(
        early = row(BenchmarkStage.EARLY),
        mid = row(BenchmarkStage.MID),
        late = row(BenchmarkStage.LATE),
    )
}

private fun outcomeCounts(
    gameResults: List<BenchmarkGameResult>,
    stage: BenchmarkStage,
): OutcomeCounts {
    val stageResults = gameResults.filter { it.seedPosition.stage == stage }
    return OutcomeCounts(
        p1Wins = stageResults.count { it.winner == BenchmarkWinner.P1 },
        p2Wins = stageResults.count { it.winner == BenchmarkWinner.P2 },
        draws = stageResults.count { it.winner == BenchmarkWinner.DRAW },
    )
}

private fun playerStats(
    gameResults: List<BenchmarkGameResult>,
    winner: BenchmarkWinner,
): PlayerStats {
    val wins = gameResults.filter { it.winner == winner }
    val draws = gameResults.count { it.winner == BenchmarkWinner.DRAW }
    return PlayerStats(
        averageWinPercent = wins.size * 100.0 / gameResults.size,
        averagePieceRatioPercent = gameResults.map {
            if (winner == BenchmarkWinner.P1) it.p1PieceRatioPercent else it.p2PieceRatioPercent
        }.average(),
        averageTotalMoves = if (wins.isEmpty()) null else wins.sumOf { it.totalMoves }.toDouble() / wins.size,
        rating = (wins.size + 0.5 * draws) * 100.0 / gameResults.size,
    )
}

data class BenchmarkReportArtifacts(
    val htmlFile: File,
    val jsonFile: File,
)

class BenchmarkReportWriter(
    private val resultsDirectory: File = File("benchmark/results"),
) {
    private val json = Json {
        prettyPrint = true
        explicitNulls = true
    }

    fun write(report: BenchmarkReport): BenchmarkReportArtifacts {
        resultsDirectory.mkdirs()
        val timestamp = FILE_TIMESTAMP_FORMATTER.format(Instant.parse(report.metadata.startedAt))
        val baseName = "benchmark-report-$timestamp"
        val jsonFile = File(resultsDirectory, "$baseName.json")
        val htmlFile = File(resultsDirectory, "$baseName.html")

        jsonFile.writeText(json.encodeToString(report) + "\n")
        htmlFile.writeText(renderHtml(report))
        return BenchmarkReportArtifacts(htmlFile = htmlFile, jsonFile = jsonFile)
    }

    private fun renderHtml(report: BenchmarkReport): String = buildString {
        appendLine("<!doctype html>")
        appendLine("<html lang=\"en\">")
        appendLine("<head>")
        appendLine("<meta charset=\"utf-8\">")
        appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        appendLine("<title>Othello benchmark report</title>")
        appendLine("<style>")
        appendLine(REPORT_CSS)
        appendLine("</style>")
        appendLine("</head>")
        appendLine("<body>")
        appendLine("<main>")
        appendLine("<header class=\"masthead\">")
        appendLine("<div class=\"mark\"><span></span><span></span></div>")
        appendLine("<h1>Othello benchmark report</h1>")
        appendLine("</header>")
        appendLine(metadataHtml(report.metadata))
        appendLine(engineConfigurationHtml(report.metadata))
        appendLine("<section><h2>Win rates by starting position</h2>")
        appendLine("<p class=\"section-note\">Each value is the share of games won by that player while playing the stated colour.</p>")
        appendLine("<div class=\"table-grid\">")
        appendLine(winPercentageTableHtml("P1 win % as Black", report.winPercentages.p1AsBlack))
        appendLine(winPercentageTableHtml("P1 win % as White", report.winPercentages.p1AsWhite))
        appendLine(winPercentageTableHtml("P2 win % as Black", report.winPercentages.p2AsBlack))
        appendLine(winPercentageTableHtml("P2 win % as White", report.winPercentages.p2AsWhite))
        appendLine("</div></section>")
        appendLine(overallResultsHtml(report.overallResults))
        appendLine(playerStatsHtml(report.p1Stats, report.p2Stats))
        appendLine("</main>")
        appendLine("</body>")
        appendLine("</html>")
    }

    private fun metadataHtml(metadata: BenchmarkRunMetadata): String = """
        <dl class="run-details">
          <div><dt>Started</dt><dd>${formatTimestamp(metadata.startedAt)}</dd></div>
          <div><dt>Completed</dt><dd>${formatTimestamp(metadata.completedAt)}</dd></div>
          <div><dt>Duration</dt><dd>${formatDuration(metadata.durationMillis)}</dd></div>
          <div><dt>Total games</dt><dd>${metadata.totalGames}</dd></div>
          <div><dt>Seed file</dt><dd>${escapeHtml(metadata.seedPositionsPath)}</dd></div>
        </dl>
    """.trimIndent()

    private fun engineConfigurationHtml(metadata: BenchmarkRunMetadata): String = buildString {
        val p1 = metadata.player1
        val p2 = metadata.player2
        val resources = metadata.workerResources
        val cpu = resources?.cpuDescription ?: "Unspecified"
        val memory = resources?.let { "${it.memoryMiB} MiB" } ?: "Unspecified"
        val heap = resources?.let { "${it.javaHeapMiB} MiB" } ?: "Unspecified"
        val moveTime = metadata.maxMoveTimeMillis?.let { "$it ms" } ?: "Unlimited"

        fun row(label: String, player1Value: String, player2Value: String = player1Value) {
            appendLine(
                "<tr><th scope=\"row\">$label</th><td>${escapeHtml(player1Value)}</td>" +
                    "<td>${escapeHtml(player2Value)}</td></tr>"
            )
        }

        appendLine("<section class=\"engine-configuration\" aria-labelledby=\"engine-configuration-title\">")
        appendLine("<h2 id=\"engine-configuration-title\">Engine Configuration</h2>")
        appendLine("<div class=\"table-scroll\"><table aria-labelledby=\"engine-configuration-title\">")
        appendLine("<thead><tr><th scope=\"col\">Setting</th><th scope=\"col\">Player 1</th><th scope=\"col\">Player 2</th></tr></thead>")
        appendLine("<tbody>")
        row("CPU", cpu)
        row("Memory", memory)
        row("Java heap limit", heap)
        row("Max time per move", moveTime)
        row("Max search depth", p1.searchDepth?.toString() ?: "Unlimited", p2.searchDepth?.toString() ?: "Unlimited")
        row("Algorithm", p1.moveSelectionAlgorithm, p2.moveSelectionAlgorithm)
        row("Evaluator version", p1.evaluatorVersion, p2.evaluatorVersion)
        row("Weights file", (p1.weightsPath ?: "").ifBlank{ "None" }, (p2.weightsPath ?: "").ifBlank{ "None" })
        appendLine("</tbody></table></div></section>")
    }

    private fun winPercentageTableHtml(
        title: String,
        table: PhaseStrengthWinPercentages,
    ): String = buildString {
        appendLine("<article class=\"report-table\"><h3>$title</h3><div class=\"table-scroll\">")
        appendLine("<table><thead><tr><th>Phase / type</th>")
        STRENGTH_LABELS.forEach { (_, label) -> append("<th>$label</th>") }
        appendLine("</tr></thead><tbody>")
        BenchmarkStage.entries.forEach { stage ->
            val row = table.forStage(stage)
            append("<tr><th>${stage.csvValue.replaceFirstChar(Char::uppercase)}</th>")
            STRENGTH_LABELS.forEach { (strength, _) ->
                val percentage = row.forStrength(strength)
                append("<td class=\"${winRateClass(percentage)}\">${formatPercent(percentage)}</td>")
            }
            appendLine("</tr>")
        }
        appendLine("</tbody></table></div></article>")
    }

    private fun overallResultsHtml(results: PhaseOverallResults): String = buildString {
        appendLine("<section><h2>Overall results</h2><div class=\"table-scroll compact\">")
        appendLine("<table><thead><tr><th>Phase</th><th>P1 wins</th><th>P2 wins</th><th>Draws</th></tr></thead><tbody>")
        BenchmarkStage.entries.forEach { stage ->
            val row = results.forStage(stage)
            appendLine(
                "<tr><th>${stage.csvValue.replaceFirstChar(Char::uppercase)}</th>" +
                    "<td>${row.p1Wins}</td><td>${row.p2Wins}</td><td>${row.draws}</td></tr>"
            )
        }
        val phases = listOf(results.early, results.mid, results.late)
        appendLine("</tbody><tfoot>")
        appendLine(
            "<tr><th scope=\"row\">Total</th>" +
                "<td>${phases.sumOf { it.p1Wins }}</td><td>${phases.sumOf { it.p2Wins }}</td>" +
                "<td>${phases.sumOf { it.draws }}</td></tr>"
        )
        appendLine("</tfoot></table></div></section>")
    }

    private fun playerStatsHtml(p1Stats: PlayerStats, p2Stats: PlayerStats): String = """
        <section><h2>Player stats</h2>
          <div class="stats-grid">
            ${playerStatsCardHtml("P1 stats", p1Stats)}
            ${playerStatsCardHtml("P2 stats", p2Stats)}
          </div>
        </section>
    """.trimIndent()

    private fun playerStatsCardHtml(title: String, stats: PlayerStats): String = """
        <article class="stats">
          <h3>$title</h3>
          <dl>
            <div class="rating"><dt>Rating out of 100</dt><dd>${stats.rating?.let(::formatNumber) ?: "N/A"}</dd></div>
            <div><dt>Average win %</dt><dd>${formatPercent(stats.averageWinPercent)}</dd></div>
            <div><dt>Average piece ratio</dt><dd>${formatPercent(stats.averagePieceRatioPercent)}</dd></div>
            <div><dt>Average moves in wins</dt><dd>${stats.averageTotalMoves?.let(::formatNumber) ?: "N/A"}</dd></div>
          </dl>
        </article>
    """.trimIndent()

    companion object {
        private val FILE_TIMESTAMP_FORMATTER = DateTimeFormatter
            .ofPattern("yyyyMMdd'T'HHmmssSSS'Z'")
            .withZone(ZoneOffset.UTC)

        private val REPORT_TIMESTAMP_FORMATTER = DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

        private fun formatTimestamp(value: String): String =
            REPORT_TIMESTAMP_FORMATTER.format(Instant.parse(value))

        private val STRENGTH_LABELS = listOf(
            StrengthCategory.STRONG_BLACK to "Strong Black advantage",
            StrengthCategory.BLACK to "Black advantage",
            StrengthCategory.EVEN to "Even",
            StrengthCategory.WHITE to "White advantage",
            StrengthCategory.STRONG_WHITE to "Strong White advantage",
        )

        private fun formatPercent(value: Double): String =
            String.format(Locale.US, "%.2f%%", value)

        private fun formatNumber(value: Double): String =
            String.format(Locale.US, "%.2f", value)

        private fun formatDuration(durationMillis: Long): String =
            String.format(Locale.US, "%.2f seconds", durationMillis / 1_000.0)

        private fun winRateClass(percentage: Double): String = when {
            percentage >= 60.0 -> "win-high"
            percentage <= 40.0 -> "win-low"
            else -> "win-even"
        }

        private fun escapeHtml(value: String): String = buildString(value.length) {
            value.forEach { character ->
                append(
                    when (character) {
                        '&' -> "&amp;"
                        '<' -> "&lt;"
                        '>' -> "&gt;"
                        '"' -> "&quot;"
                        '\'' -> "&#39;"
                        else -> character
                    }
                )
            }
        }

        private val REPORT_CSS = """
            :root {
              color-scheme: light;
              --paper: #f4f2e9;
              --ink: #182019;
              --muted: #647067;
              --board: #174f38;
              --board-deep: #0d3525;
              --line: #c9cec5;
              --high: #d8ebdf;
              --low: #efe0d8;
              --even: #ece9dc;
            }
            * { box-sizing: border-box; }
            body {
              margin: 0;
              background: var(--paper);
              color: var(--ink);
              font-family: "Avenir Next", Avenir, "Segoe UI", sans-serif;
              line-height: 1.45;
            }
            main { width: min(1500px, calc(100% - 48px)); margin: 0 auto; padding: 48px 0 72px; }
            .masthead { display: flex; align-items: center; gap: 22px; border-bottom: 5px solid var(--board); padding-bottom: 24px; }
            .masthead h1 { margin: 0; font-family: Charter, "Bitstream Charter", "Sitka Text", Georgia, serif; font-size: clamp(2rem, 5vw, 4.25rem); line-height: 1; letter-spacing: -0.04em; }
            .mark { display: grid; grid-template-columns: repeat(2, 35px); padding: 9px; background: var(--board); border: 3px solid var(--board-deep); }
            .mark span { width: 35px; aspect-ratio: 1; border-radius: 50%; background: #fdfcf7; border: 2px solid #0b110d; }
            .mark span:last-child { background: #101411; }
            section { margin-top: 42px; }
            h2 { margin: 0 0 14px; font-family: Charter, "Bitstream Charter", "Sitka Text", Georgia, serif; font-size: 1.65rem; }
            h3 { margin: 0 0 12px; font-size: 1rem; }
            .section-note { margin: -6px 0 20px; color: var(--muted); }
            dl { margin: 0; }
            .run-details { margin-top: 24px; display: grid; gap: 8px; }
            .run-details > div { display: grid; grid-template-columns: 6.5rem minmax(0, 1fr); gap: 12px; align-items: baseline; }
            .run-details dt { font-size: .85rem; }
            .run-details dd { margin: 0; }
            dl div { min-width: 0; }
            dt { color: var(--muted); font-size: .78rem; font-weight: 650; }
            dd { margin: 3px 0 0; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
            .table-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 26px; }
            .report-table { min-width: 0; }
            .table-scroll { overflow-x: auto; border-top: 3px solid var(--board); }
            table { width: 100%; border-collapse: collapse; background: rgba(255,255,255,.35); font-size: .87rem; }
            th, td { border-bottom: 1px solid var(--line); padding: 10px 9px; text-align: right; font-variant-numeric: tabular-nums; }
            thead th { background: var(--board); color: white; font-size: .72rem; line-height: 1.2; vertical-align: bottom; }
            th:first-child { text-align: left; white-space: nowrap; }
            tbody th { font-weight: 650; }
            tfoot th, tfoot td { border-top: 2px solid var(--board); font-weight: 650; }
            .engine-configuration { max-width: 960px; margin-top: 32px; }
            .engine-configuration table { table-layout: fixed; }
            .engine-configuration th, .engine-configuration td {
              text-align: left;
              vertical-align: top;
              white-space: normal;
              overflow-wrap: anywhere;
            }
            .engine-configuration thead th:first-child { width: 26%; }
            .engine-configuration tbody td + td { border-left: 1px solid var(--line); }
            td.win-high { background: var(--high); }
            td.win-low { background: var(--low); }
            td.win-even { background: var(--even); }
            .compact { max-width: 720px; }
            .stats-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 24px; }
            .stats { background: var(--board); color: white; padding: 22px 24px; }
            .stats dl { display: grid; grid-template-columns: repeat(3, 1fr); gap: 20px; }
            .stats .rating { grid-column: 1 / -1; }
            .stats dt { color: #c6d9cf; }
            .stats dd { font-family: Charter, "Bitstream Charter", "Sitka Text", Georgia, serif; font-size: 1.45rem; }
            @media (max-width: 980px) {
              .table-grid, .stats-grid { grid-template-columns: 1fr; }
            }
            @media (max-width: 620px) {
              main { width: min(100% - 24px, 1500px); padding-top: 24px; }
              .masthead { align-items: flex-start; }
              .mark { grid-template-columns: repeat(2, 24px); }
              .mark span { width: 24px; }
              .stats dl { grid-template-columns: 1fr; }
            }
        """.trimIndent()
    }
}
