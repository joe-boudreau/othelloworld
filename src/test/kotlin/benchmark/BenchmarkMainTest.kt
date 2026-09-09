package com.othelloworld.benchmark

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus.BLACK_TO_MOVE
import kotlin.test.Test
import kotlin.test.assertEquals

class BenchmarkMainTest {

    @Test
    fun `creates one game per colour for every seed position`() {
        val seedPositions = List(3) { index ->
            SeedPosition(
                board = BoardState(
                    whitePositions = 1L shl index,
                    blackPositions = 1L shl (index + 8),
                ),
                gameStatus = BLACK_TO_MOVE,
                stage = BenchmarkStage.EARLY,
                strength = StrengthCategory.EVEN,
                referenceScore = 0.0,
            )
        }

        val games = createBenchmarkGames(seedPositions)

        assertEquals(6, games.size)
        seedPositions.forEachIndexed { index, seedPosition ->
            assertEquals(seedPosition, games[index * 2].seedPosition)
            assertEquals(true, games[index * 2].p1IsBlack)
            assertEquals(seedPosition, games[index * 2 + 1].seedPosition)
            assertEquals(false, games[index * 2 + 1].p1IsBlack)
        }
    }
}
